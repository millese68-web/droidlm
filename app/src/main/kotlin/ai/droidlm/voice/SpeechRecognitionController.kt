package ai.droidlm.voice

import ai.droidlm.diagnostics.SpeechDiagnosticsLogger
import ai.droidlm.logs.ActionLogRepository
import ai.droidlm.logs.ActionLogType
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class SpeechRecognitionUiState(
    val isStarting: Boolean = false,
    val isListening: Boolean = false,
    val isStopping: Boolean = false,
    val partialTranscript: String = "",
    val finalTranscript: String = "",
    val errorMessage: String? = null,
    val missingLanguageTag: String? = null,
    val missingLanguageMessage: String? = null,
    val recognizerService: String? = null,
    val speechSetupChecking: Boolean = false,
    val speechSetupChecked: Boolean = false,
    val speechSetupAvailable: Boolean? = null,
    val speechSetupMessage: String? = null,
    val providerLabel: String = "Android SpeechRecognizer"
) {
    val isActive: Boolean
        get() = isStarting || isListening || isStopping
}

private class AndroidSpeechRecognitionException(
    val errorCode: Int,
    message: String
) : IllegalStateException(message)

class SpeechRecognitionController(
    private val context: Context,
    private val logs: ActionLogRepository,
    private val diagnostics: SpeechDiagnosticsLogger,
    private val offlineRecognizer: OfflineSpeechRecognizer
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(SpeechRecognitionUiState())
    val state: StateFlow<SpeechRecognitionUiState> = _state.asStateFlow()

    @Volatile private var activeRecognizer: SpeechRecognizer? = null
    @Volatile private var activeDiagnosticSessionId: String? = null

    suspend fun recognizeCommand(
        preferOffline: Boolean,
        maxDurationMs: Long = 20_000L,
        languageTag: String = Locale.getDefault().toLanguageTag(),
        diagnosticSessionId: String? = null
    ): String = withContext(Dispatchers.Main.immediate) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val message = "Microphone permission is required for local speech recognition."
            diagnostics.record(diagnosticSessionId, "permission_missing", mapOf("permission" to Manifest.permission.RECORD_AUDIO))
            _state.value = _state.value.copy(
                isStarting = false,
                isListening = false,
                isStopping = false,
                errorMessage = message,
                missingLanguageTag = null,
                missingLanguageMessage = null
            )
            throw IllegalStateException(message)
        }

        val sessionId = diagnosticSessionId ?: diagnostics.startSession("local_speech_recognizer")
        val supported = offlineRecognizer.supportsLanguage(languageTag)
        diagnostics.record(
            sessionId,
            "local_recognition_requested",
            recognizerStartFields(preferOffline = true, maxDurationMs = maxDurationMs, languageTag = languageTag) + mapOf(
                "requestedOfflinePreference" to preferOffline,
                "selectedProvider" to if (supported) offlineRecognizer.providerLabel else "unavailable",
                "systemSpeechRecognizerAllowed" to false
            )
        )
        if (!supported) {
            val message = "No bundled local speech model supports ${languageDisplayName(languageTag)}. System or online speech recognition is disabled in this local-only build."
            diagnostics.record(sessionId, "local_recognition_unavailable", mapOf("language" to languageTag))
            _state.value = _state.value.copy(
                isStarting = false,
                isListening = false,
                isStopping = false,
                errorMessage = message,
                missingLanguageTag = languageTag,
                missingLanguageMessage = message,
                providerLabel = "Local speech unavailable"
            )
            throw IllegalStateException(message)
        }

        recognizeOffline(
            sessionId = sessionId,
            maxDurationMs = maxDurationMs,
            languageTag = languageTag,
            localOnlyReason = "Local-only mode never sends microphone audio to Android system speech services."
        )
    }

    fun checkSpeechSetup(
        preferOffline: Boolean,
        languageTag: String = Locale.getDefault().toLanguageTag()
    ) {
        mainHandler.post {
            val available = offlineRecognizer.supportsLanguage(languageTag)
            val message = if (available) {
                "Bundled local speech recognition is available for ${languageDisplayName(languageTag)}. Network speech services are not used."
            } else {
                "No bundled local speech model supports ${languageDisplayName(languageTag)}. Network speech services are disabled."
            }
            diagnostics.record(
                null,
                "local_speech_setup_check",
                mapOf(
                    "language" to languageTag,
                    "available" to available,
                    "selectedProvider" to if (available) offlineRecognizer.providerLabel else "unavailable",
                    "systemSpeechRecognizerAllowed" to false
                )
            )
            updateSpeechSetupResult(languageTag, available, message, preferOffline = true)
            logs.log(if (available) ActionLogType.ACTION_RESULT else ActionLogType.ERROR, message, "LOCAL_SPEECH_SETUP")
        }
    }

    private suspend fun recognizeOffline(
        sessionId: String,
        maxDurationMs: Long,
        languageTag: String,
        localOnlyReason: String
    ): String {
        if (!canUseVoskFallback(languageTag)) {
            throw IllegalStateException("The bundled local speech model does not support this language.")
        }
        logs.log(ActionLogType.TRANSCRIPTION_REQUEST, "Using bundled local speech recognition")
        diagnostics.record(
            sessionId,
            "offline_recognition_started",
            mapOf("language" to languageTag, "localOnlyReason" to localOnlyReason)
        )
        activeDiagnosticSessionId = sessionId
        try {
            return runCatching {
                val transcript = offlineRecognizer.recognizeCommand(
                    languageTag = languageTag,
                    maxDurationMs = maxDurationMs,
                    diagnosticSessionId = sessionId,
                    callbacks = VoskOfflineSpeechRecognizer.Callbacks(
                        onStarting = {
                            _state.value = _state.value.copy(
                                isStarting = true,
                                isListening = false,
                                isStopping = false,
                                partialTranscript = "",
                                errorMessage = null,
                                providerLabel = offlineRecognizer.providerLabel
                            )
                        },
                        onReady = {
                            _state.value = _state.value.copy(
                                isStarting = false,
                                isListening = true,
                                isStopping = false,
                                partialTranscript = "",
                                errorMessage = null,
                                providerLabel = offlineRecognizer.providerLabel
                            )
                        },
                        onStopping = {
                            _state.value = _state.value.copy(
                                isStarting = false,
                                isListening = false,
                                isStopping = true,
                                partialTranscript = "",
                                errorMessage = null,
                                providerLabel = offlineRecognizer.providerLabel
                            )
                        },
                        onPartial = { partial ->
                            _state.value = _state.value.copy(partialTranscript = partial, errorMessage = null, providerLabel = offlineRecognizer.providerLabel)
                        }
                    )
                )
                val finalText = appendTranscript(_state.value.finalTranscript, transcript)
                _state.value = _state.value.copy(
                    isStarting = false,
                    isListening = false,
                    isStopping = false,
                    partialTranscript = "",
                    finalTranscript = finalText,
                    errorMessage = null,
                    missingLanguageTag = null,
                    missingLanguageMessage = null,
                    speechSetupChecked = true,
                    speechSetupAvailable = true,
                    speechSetupMessage = "Using bundled local speech recognition.",
                    providerLabel = offlineRecognizer.providerLabel
                )
                logs.log(ActionLogType.TRANSCRIPTION_RESULT, transcript)
                diagnostics.endSession(sessionId, "offline_results", transcriptFields(transcript, 1))
                transcript
            }.getOrElse { error ->
                val cancelled = error.message?.contains("cancelled", ignoreCase = true) == true
                val message = if (cancelled) {
                    "Local speech recognition cancelled."
                } else {
                    "Local speech recognition failed: ${error.message ?: error::class.java.simpleName}"
                }
                diagnostics.record(
                    sessionId,
                    if (cancelled) "offline_recognition_cancelled" else "offline_recognition_failed",
                    mapOf("message" to message, "errorClass" to error::class.java.name)
                )
                _state.value = _state.value.copy(
                    isStarting = false,
                    isListening = false,
                    isStopping = false,
                    errorMessage = if (cancelled) null else message,
                    providerLabel = offlineRecognizer.providerLabel
                )
                logs.log(if (cancelled) ActionLogType.CANCELLED else ActionLogType.ERROR, message, if (cancelled) "OFFLINE_RECOGNITION_CANCELLED" else "OFFLINE_RECOGNITION_FAILED")
                throw IllegalStateException(message, error)
            }
        } finally {
            if (activeDiagnosticSessionId == sessionId) activeDiagnosticSessionId = null
        }
    }

    private fun canUseVoskFallback(languageTag: String): Boolean = offlineRecognizer.supportsLanguage(languageTag)

    private fun shouldFallbackToVosk(errorCode: Int, languageTag: String): Boolean =
        canUseVoskFallback(languageTag) && (
            errorCode == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                errorCode == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                errorCode == SpeechRecognizer.ERROR_SERVER
            )




    fun stopCurrent(): Boolean {
        val recognizer = activeRecognizer
        if (recognizer == null) {
            val sessionId = activeDiagnosticSessionId
            val stopped = offlineRecognizer.stopCurrent()
            if (stopped) {
                diagnostics.record(sessionId, "stop_current_requested", mapOf("provider" to offlineRecognizer.providerLabel))
                _state.value = _state.value.copy(
                    isStarting = false,
                    isListening = false,
                    isStopping = true,
                    partialTranscript = "",
                    errorMessage = null
                )
                logs.log(ActionLogType.RECORDING_STOPPED, "Built-in offline speech stop requested")
            }
            return stopped
        }
        mainHandler.post {
            diagnostics.record(activeDiagnosticSessionId, "stop_current_requested")
            runCatching { recognizer.stopListening() }
            _state.value = _state.value.copy(
                isStarting = false,
                isListening = false,
                isStopping = true,
                partialTranscript = "",
                errorMessage = null
            )
            logs.log(ActionLogType.RECORDING_STOPPED, "Android speech recognition stop requested")
        }
        return true
    }

    fun cancelCurrent() {
        mainHandler.post {
            val sessionId = activeDiagnosticSessionId
            diagnostics.record(sessionId, "cancel_current_requested")
            offlineRecognizer.cancelCurrent()
            activeRecognizer?.let { recognizer ->
                runCatching { recognizer.cancel() }
                runCatching { recognizer.destroy() }
            }
            activeRecognizer = null
            activeDiagnosticSessionId = null
            diagnostics.endSession(sessionId, "cancelled_by_user")
            _state.value = _state.value.copy(
                isStarting = false,
                isListening = false,
                isStopping = false,
                errorMessage = "Speech recognition cancelled"
            )
            logs.log(ActionLogType.CANCELLED, "Android speech recognition cancelled")
        }
    }

    fun clear() {
        _state.value = SpeechRecognitionUiState()
    }

    private fun cleanupRecognizer(recognizer: SpeechRecognizer) {
        if (activeRecognizer === recognizer) {
            activeRecognizer = null
            activeDiagnosticSessionId = null
        }
        runCatching { recognizer.destroy() }
    }

    private fun appendTranscript(current: String, transcript: String): String = when {
        current.isBlank() -> transcript
        transcript.isBlank() -> current
        else -> "$current\n$transcript"
    }

    private fun bestTranscript(results: Bundle?): String = transcriptCandidates(results).firstOrNull().orEmpty()

    private fun transcriptCandidates(results: Bundle?): List<String> {
        return results
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            .orEmpty()
            .map { it.trim() }
            .filter { it.isNotBlank() }
    }

    private fun confidenceScores(results: Bundle?): List<Float> =
        results
            ?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
            ?.map { rounded(it) }
            .orEmpty()

    private fun transcriptFields(transcript: String, resultCount: Int): Map<String, Any?> = mapOf(
        "resultCount" to resultCount,
        "transcriptLength" to transcript.length,
        "transcript" to transcript.take(MAX_TRANSCRIPT_DIAGNOSTIC_CHARS)
    )

    private fun rounded(value: Float): Float {
        if (!value.isFinite()) return value
        return kotlin.math.round(value * 10f) / 10f
    }

    private fun recognizerStartFields(
        preferOffline: Boolean,
        maxDurationMs: Long,
        languageTag: String
    ): Map<String, Any?> = mapOf(
        "preferOffline" to preferOffline,
        "language" to languageTag,
        "defaultLocale" to Locale.getDefault().toLanguageTag(),
        "maxDurationMs" to maxDurationMs,
        "completeSilenceMs" to COMPLETE_SILENCE_MS,
        "possiblyCompleteSilenceMs" to POSSIBLY_COMPLETE_SILENCE_MS,
        "minimumInputMs" to MINIMUM_INPUT_MS,
        "voiceRecognitionService" to voiceRecognitionService(),
        "voiceRecognitionPackage" to voiceRecognitionPackage()
    )

    private fun voiceRecognitionService(): String? = runCatching {
        android.provider.Settings.Secure.getString(context.contentResolver, "voice_recognition_service")
    }.getOrNull()

    private fun voiceRecognitionPackage(): String? {
        val service = voiceRecognitionService().orEmpty()
        return android.content.ComponentName.unflattenFromString(service)?.packageName
            ?: service.substringBefore('/').takeIf { it.isNotBlank() }
    }

    private fun checkSpeechSetupOnApi33(preferOffline: Boolean, languageTag: String) {
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
        val intent = recognitionIntent(preferOffline, languageTag)
        recognizer.checkRecognitionSupport(
            intent,
            ContextCompat.getMainExecutor(context),
            object : RecognitionSupportCallback {
                override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                    runCatching { recognizer.destroy() }
                    val installed = recognitionSupport.installedOnDeviceLanguages
                    val pending = recognitionSupport.pendingOnDeviceLanguages
                    val supported = recognitionSupport.supportedOnDeviceLanguages
                    val online = recognitionSupport.onlineLanguages
                    val installedMatch = installed.any { languageMatches(languageTag, it) }
                    val pendingMatch = pending.any { languageMatches(languageTag, it) }
                    val supportedMatch = supported.any { languageMatches(languageTag, it) }
                    val onlineMatch = online.any { languageMatches(languageTag, it) }
                    diagnostics.record(
                        null,
                        "speech_setup_check_result",
                        mapOf(
                            "language" to languageTag,
                            "preferOffline" to preferOffline,
                            "installedOnDeviceLanguages" to installed,
                            "pendingOnDeviceLanguages" to pending,
                            "supportedOnDeviceLanguages" to supported,
                            "onlineLanguages" to online,
                            "installedMatch" to installedMatch,
                            "pendingMatch" to pendingMatch,
                            "supportedMatch" to supportedMatch,
                            "onlineMatch" to onlineMatch,
                            "voskFallbackSupported" to canUseVoskFallback(languageTag)
                        )
                    )
                    val languageName = languageDisplayName(languageTag)
                    val androidAvailable = if (preferOffline) installedMatch else installedMatch || onlineMatch
                    val fallbackSupported = canUseVoskFallback(languageTag)
                    val available = androidAvailable || fallbackSupported
                    val message = when {
                        preferOffline && fallbackSupported -> "DroidLM will use built-in offline English speech for $languageName."
                        preferOffline && installedMatch -> "Offline Android speech recognition for $languageName is installed."
                        preferOffline && pendingMatch -> "Offline Android speech recognition for $languageName is pending download. Open Android speech settings to finish installing it."
                        preferOffline && supportedMatch -> "Offline Android speech recognition for $languageName is supported but not installed. Open Android speech settings and download it."
                        preferOffline -> "Offline Android speech recognition for $languageName is not installed or not reported by this device. Open Android speech settings and download it if available."
                        available -> "Android speech recognition for $languageName is available."
                        else -> "Android speech recognition for $languageName is not available on this device. Open Android speech settings or choose another language."
                    }
                    updateSpeechSetupResult(languageTag, available, message, preferOffline)
                    logs.log(
                        if (available) ActionLogType.ACTION_RESULT else ActionLogType.ERROR,
                        message,
                        "SPEECH_SETUP_CHECK"
                    )
                }

                override fun onError(error: Int) {
                    runCatching { recognizer.destroy() }
                    val message = SpeechRecognitionErrorMapper.messageFor(error, preferOffline, languageTag)
                    diagnostics.record(
                        null,
                        "speech_setup_check_error",
                        mapOf("code" to error, "message" to message, "language" to languageTag, "preferOffline" to preferOffline)
                    )
                    val fallbackSupported = canUseVoskFallback(languageTag)
                    val setupMessage = if (fallbackSupported) "$message DroidLM can use built-in offline English speech instead." else message
                    updateSpeechSetupResult(languageTag, fallbackSupported, setupMessage, preferOffline)
                    logs.log(if (fallbackSupported) ActionLogType.ACTION_RESULT else ActionLogType.ERROR, setupMessage, "SPEECH_SETUP_CHECK_$error")
                }
            }
        )
    }

    private fun updateSpeechSetupResult(
        languageTag: String,
        available: Boolean,
        message: String,
        preferOffline: Boolean
    ) {
        val missingLanguageTag = if (preferOffline && !available) languageTag else null
        _state.value = _state.value.copy(
            speechSetupChecking = false,
            speechSetupChecked = true,
            speechSetupAvailable = available,
            speechSetupMessage = message,
            missingLanguageTag = missingLanguageTag,
            missingLanguageMessage = if (missingLanguageTag != null) message else null,
            recognizerService = voiceRecognitionService()
        )
    }

    private fun recognitionIntent(preferOffline: Boolean, languageTag: String): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, COMPLETE_SILENCE_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, POSSIBLY_COMPLETE_SILENCE_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, MINIMUM_INPUT_MS)
        }

    private fun languageMatches(requested: String, candidate: String): Boolean {
        val requestedLocale = Locale.forLanguageTag(requested)
        val candidateLocale = Locale.forLanguageTag(candidate)
        val requestedLanguage = requestedLocale.language.ifBlank { requested.substringBefore('-') }
        val candidateLanguage = candidateLocale.language.ifBlank { candidate.substringBefore('-') }
        if (!requestedLanguage.equals(candidateLanguage, ignoreCase = true)) return false
        val requestedCountry = requestedLocale.country
        val candidateCountry = candidateLocale.country
        return requestedCountry.isBlank() || candidateCountry.isBlank() || requestedCountry.equals(candidateCountry, ignoreCase = true)
    }

    private fun languageDisplayName(languageTag: String): String {
        val locale = Locale.forLanguageTag(languageTag)
        return locale.getDisplayName(locale).takeIf { it.isNotBlank() } ?: languageTag
    }

    private fun isInitialSilenceError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_NO_MATCH ||
            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
            error == SpeechRecognizer.ERROR_CLIENT

    private fun isLanguageSupportError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
            error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE

    private companion object {
        const val COMPLETE_SILENCE_MS = 3_000L
        const val POSSIBLY_COMPLETE_SILENCE_MS = 2_200L
        const val MINIMUM_INPUT_MS = 2_500L
        const val INITIAL_SILENCE_GRACE_MS = 8_000L
        const val INITIAL_SILENCE_RETRY_LIMIT = 2
        const val READY_TIMEOUT_MS = 10_000L
        const val RECOGNIZER_RESTART_DELAY_MS = 250L
        const val RMS_LOG_INTERVAL_MS = 500L
        const val MAX_TRANSCRIPT_ALTERNATIVES = 3
        const val MAX_TRANSCRIPT_DIAGNOSTIC_CHARS = 160
    }
}

