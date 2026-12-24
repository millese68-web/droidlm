package ai.droidlm.voice

import ai.droidlm.diagnostics.SpeechDiagnosticsLogger
import ai.droidlm.logs.ActionLogRepository
import ai.droidlm.logs.ActionLogType
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale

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
    val providerLabel: String = "Local speech recognizer"
) {
    val isActive: Boolean
        get() = isStarting || isListening || isStopping
}

class SpeechRecognitionController(
    private val context: Context,
    private val logs: ActionLogRepository,
    private val diagnostics: SpeechDiagnosticsLogger,
    private val offlineRecognizer: OfflineSpeechRecognizer
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(SpeechRecognitionUiState())
    val state: StateFlow<SpeechRecognitionUiState> = _state.asStateFlow()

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
            recognizerStartFields(maxDurationMs, languageTag) + mapOf(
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
            languageTag = languageTag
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
        languageTag: String
    ): String {
        if (!offlineRecognizer.supportsLanguage(languageTag)) {
            throw IllegalStateException("The bundled local speech model does not support this language.")
        }
        logs.log(ActionLogType.TRANSCRIPTION_REQUEST, "Using bundled local speech recognition")
        diagnostics.record(
            sessionId,
            "offline_recognition_started",
            mapOf("language" to languageTag, "systemSpeechRecognizerAllowed" to false)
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
                            _state.value = _state.value.copy(
                                partialTranscript = partial,
                                errorMessage = null,
                                providerLabel = offlineRecognizer.providerLabel
                            )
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
                logs.log(ActionLogType.TRANSCRIPTION_RESULT, "Local speech transcription completed", "transcriptLength=" + transcript.length)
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
                logs.log(
                    if (cancelled) ActionLogType.CANCELLED else ActionLogType.ERROR,
                    message,
                    if (cancelled) "OFFLINE_RECOGNITION_CANCELLED" else "OFFLINE_RECOGNITION_FAILED"
                )
                throw IllegalStateException(message, error)
            }
        } finally {
            if (activeDiagnosticSessionId == sessionId) activeDiagnosticSessionId = null
        }
    }

    fun stopCurrent(): Boolean {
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
            logs.log(ActionLogType.RECORDING_STOPPED, "Local speech stop requested")
        }
        return stopped
    }

    fun cancelCurrent() {
        mainHandler.post {
            val sessionId = activeDiagnosticSessionId
            diagnostics.record(sessionId, "cancel_current_requested")
            offlineRecognizer.cancelCurrent()
            activeDiagnosticSessionId = null
            diagnostics.endSession(sessionId, "cancelled_by_user")
            _state.value = _state.value.copy(
                isStarting = false,
                isListening = false,
                isStopping = false,
                errorMessage = "Local speech recognition cancelled"
            )
            logs.log(ActionLogType.CANCELLED, "Local speech recognition cancelled")
        }
    }

    fun clear() {
        _state.value = SpeechRecognitionUiState()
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
            recognizerService = null
        )
    }

    private fun appendTranscript(current: String, transcript: String): String = when {
        current.isBlank() -> transcript
        transcript.isBlank() -> current
        else -> "$current\n$transcript"
    }

    private fun transcriptFields(transcript: String, resultCount: Int): Map<String, Any?> = mapOf(
        "resultCount" to resultCount,
        "transcriptLength" to transcript.length,
        "transcript" to transcript.take(MAX_TRANSCRIPT_DIAGNOSTIC_CHARS)
    )

    private fun recognizerStartFields(maxDurationMs: Long, languageTag: String): Map<String, Any?> = mapOf(
        "language" to languageTag,
        "defaultLocale" to Locale.getDefault().toLanguageTag(),
        "maxDurationMs" to maxDurationMs,
        "systemSpeechRecognizerAllowed" to false
    )

    private fun languageDisplayName(languageTag: String): String {
        val locale = Locale.forLanguageTag(languageTag)
        return locale.getDisplayName(locale).takeIf { it.isNotBlank() } ?: languageTag
    }

    private companion object {
        const val MAX_TRANSCRIPT_DIAGNOSTIC_CHARS = 160
    }
}
