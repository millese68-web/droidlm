package ai.droidlm.cloud

import ai.droidlm.logs.ActionLogRepository
import ai.droidlm.logs.ActionLogType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

data class MobilerunTaskEvent(
    val type: String,
    val message: String,
    val raw: String? = null
)

data class MobilerunTaskResult(
    val success: Boolean,
    val message: String
)

/**
 * Local-only build: remote Mobilerun execution is intentionally unavailable.
 * Keep this adapter so existing callers fail closed instead of making a network request.
 */
class MobilerunCloudClient(
    @Suppress("UNUSED_PARAMETER") settingsRepository: ai.droidlm.settings.SettingsRepository,
    @Suppress("UNUSED_PARAMETER") logs: ActionLogRepository,
    @Suppress("UNUSED_PARAMETER") diagnostics: ai.droidlm.diagnostics.SpeechDiagnosticsLogger? = null,
    @Suppress("UNUSED_PARAMETER") client: okhttp3.OkHttpClient = okhttp3.OkHttpClient()
) {
    fun runTask(@Suppress("UNUSED_PARAMETER") task: String): Flow<MobilerunTaskEvent> = flow {
        emit(
            MobilerunTaskEvent(
                type = "error",
                message = "Mobilerun cloud execution is disabled in the local-only build."
            )
        )
    }

    suspend fun runTaskNonStreaming(task: String): MobilerunTaskResult {
        var message = "Mobilerun cloud execution is disabled in the local-only build."
        runTask(task).collect { event ->
            message = event.message
        }
        return MobilerunTaskResult(false, message)
    }
}
