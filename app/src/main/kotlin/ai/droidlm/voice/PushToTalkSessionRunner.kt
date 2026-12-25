package ai.droidlm.voice

import ai.droidlm.logs.ActionLogType
import ai.droidlm.portal.ActionResult
import ai.droidlm.runtime.OverlayNoticeKind
import kotlinx.coroutines.flow.first

internal class PushToTalkSessionRunner(
    private val deps: WakeWordForegroundServiceDeps,
    private val serviceLifecycleFields: (Map<String, Any?>) -> Map<String, Any?>
) {
    suspend fun run(sessionId: String) {
        runCatching {
            deps.overlayRuntime.clearNotice()
            val settings = deps.settingsRepository.settings.first()
            deps.speechDiagnosticsLogger.record(
                sessionId,
                "push_to_talk_settings_loaded",
                serviceLifecycleFields(mapOf("preferOfflineSpeechRecognition" to settings.preferOfflineSpeechRecognition))
            )
            deps.executor.prepareForNewRecording()
            deps.actionLogRepository.log(ActionLogType.TRANSCRIPTION_REQUEST, "Starting push-to-talk speech recognition")
            val transcript = deps.speechRecognitionController.recognizeCommand(
                preferOffline = settings.preferOfflineSpeechRecognition,
                diagnosticSessionId = sessionId
            )
            deps.speechDiagnosticsLogger.record(
                sessionId,
                "push_to_talk_transcript_ready",
                mapOf("transcriptLength" to transcript.length, "transcript" to transcript.take(160))
            )
            deps.speechDiagnosticsLogger.record(sessionId, "push_to_talk_execution_started")
            val result = deps.executor.executeTranscript(transcript, sessionId)
            if (!result.success) {
                deps.overlayRuntime.showNotice(
                    title = pushToTalkFailureTitle(result),
                    details = result.message,
                    kind = OverlayNoticeKind.ERROR
                )
            }
            deps.speechDiagnosticsLogger.record(
                sessionId,
                if (result.success) "push_to_talk_execution_succeeded" else "push_to_talk_execution_failed",
                serviceLifecycleFields(mapOf("message" to result.message, "errorCode" to result.errorCode))
            )
        }.onFailure { error ->
            val cancelled = error.message?.contains("cancelled", ignoreCase = true) == true
            deps.speechDiagnosticsLogger.record(
                sessionId,
                if (cancelled) "push_to_talk_cancelled" else "push_to_talk_failed",
                mapOf("errorClass" to error::class.java.name, "message" to error.message)
            )
            deps.actionLogRepository.log(
                if (cancelled) ActionLogType.CANCELLED else ActionLogType.ERROR,
                if (cancelled) "Push-to-talk cancelled" else "Push-to-talk failed"
            )
            if (!cancelled) {
                deps.overlayRuntime.showNotice(
                    title = "Command failed",
                    details = pushToTalkFailureDetails(error),
                    kind = OverlayNoticeKind.ERROR
                )
            }
        }
    }

    private fun pushToTalkFailureDetails(error: Throwable): String {
        val causes = generateSequence(error) { it.cause }.toList()
        return when {
            causes.any { it is ChineseSpeechModelDownloadException } -> {
                val specific = causes.firstOrNull { cause ->
                    cause is java.net.UnknownHostException ||
                        cause is java.net.SocketTimeoutException ||
                        cause is java.net.ConnectException ||
                        cause is java.net.NoRouteToHostException ||
                        cause is javax.net.ssl.SSLException ||
                        cause.message?.contains("HTTP ", ignoreCase = true) == true ||
                        cause.message?.contains("checksum", ignoreCase = true) == true ||
                        cause.message?.contains("archive", ignoreCase = true) == true ||
                        cause.message?.contains("install", ignoreCase = true) == true
                }
                when (specific) {
                    is java.net.UnknownHostException ->
                        "Cannot resolve the Chinese speech model download server (DNS). Change network or DNS settings and try again."
                    is java.net.SocketTimeoutException ->
                        "The Chinese speech model download timed out. Check network stability and try Talk again."
                    is javax.net.ssl.SSLException ->
                        "A secure connection to the Chinese speech model server failed (TLS/SSL). Check network filtering or certificates."
                    is java.net.ConnectException ->
                        "Could not connect to the Chinese speech model server: ${specific.message ?: "connection refused"}. Check network access and try again."
                    is java.net.NoRouteToHostException ->
                        "The network has no route to the Chinese speech model server: ${specific.message ?: "no route to host"}."
                    else -> {
                        val rootCause = causes.firstOrNull { it !is ChineseSpeechModelDownloadException }
                        val detail = specific?.message ?: rootCause?.message
                        when {
                            !detail.isNullOrBlank() ->
                                "Chinese speech model download/install error: ${detail.take(240)}"
                            rootCause != null ->
                                "Chinese speech model download/install failed (${rootCause.javaClass.simpleName}). Open diagnostics for the underlying error."
                            else ->
                                "Chinese offline speech model download or installation failed. Check the network and try Talk again."
                        }
                    }
                }
            }
            causes.any { it.message?.contains("Microphone permission", ignoreCase = true) == true } ->
                "Microphone permission is required. Allow DroidLM to use the microphone in Android app settings."
            causes.any { it.message?.contains("could not start microphone recording", ignoreCase = true) == true } ->
                "Android could not start microphone recording. Close other apps using the microphone and try again."
            causes.any { it.message?.contains("unsupported offline speech language", ignoreCase = true) == true } ->
                "This language is not supported by the installed offline speech models."
            else ->
                "Local speech recognition failed (${error.cause?.javaClass?.simpleName ?: error.javaClass.simpleName}). Try Talk again."
        }
    }

    private fun pushToTalkFailureTitle(result: ActionResult): String = when (result.errorCode) {
        "OPENAI_API_KEY_MISSING" -> "Add OpenAI key for plans"
        "ON_DEVICE_MODEL_MISSING" -> "Download local planner"
        "ON_DEVICE_MODEL_UNSUPPORTED" -> "Need a supported flagship"
        "ON_DEVICE_AGENT_UNAVAILABLE" -> "Use local action loop"
        "PRIVACY_MODE_CLOUD_DISABLED" -> "Privacy mode blocks cloud tasks"
        "AMBIGUOUS_OPEN_APP" -> "Need a more specific app"
        else -> "Command failed"
    }
}
