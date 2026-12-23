package ai.droidlm.fileops

import ai.droidlm.intent.DroidLmAction
import ai.droidlm.logs.ActionLogRepository
import ai.droidlm.portal.ActionResult
import ai.droidlm.textedit.TextEditingController
import android.content.Context

/**
 * Workspace mutation entry points are intentionally disabled in the local-only
 * read-only build. The execution policy is the primary guard; this controller
 * provides a second guard for direct callers that bypass the action runner.
 */
class WorkspaceFileOperationController(
    @Suppress("UNUSED_PARAMETER") context: Context,
    @Suppress("UNUSED_PARAMETER") textEditingController: TextEditingController,
    @Suppress("UNUSED_PARAMETER") logs: ActionLogRepository
) {
    suspend fun formatCurrentLineAsBullet(
        @Suppress("UNUSED_PARAMETER") transcript: String,
        @Suppress("UNUSED_PARAMETER") action: DroidLmAction.FormatCurrentLineAsBullet
    ): ActionResult = blocked()

    suspend fun replaceDocumentText(
        @Suppress("UNUSED_PARAMETER") transcript: String,
        @Suppress("UNUSED_PARAMETER") action: DroidLmAction.ReplaceDocumentText
    ): ActionResult = blocked()

    suspend fun appendDocumentNote(
        @Suppress("UNUSED_PARAMETER") transcript: String,
        @Suppress("UNUSED_PARAMETER") action: DroidLmAction.AppendDocumentNote
    ): ActionResult = blocked()

    suspend fun setCurrentSheetCell(
        @Suppress("UNUSED_PARAMETER") transcript: String,
        @Suppress("UNUSED_PARAMETER") action: DroidLmAction.SetCurrentSheetCell
    ): ActionResult = blocked()

    suspend fun addSpreadsheetRow(
        @Suppress("UNUSED_PARAMETER") transcript: String,
        @Suppress("UNUSED_PARAMETER") action: DroidLmAction.AddSpreadsheetRow
    ): ActionResult = blocked()

    private fun blocked(): ActionResult = ActionResult.fail(
        "Workspace file changes are disabled in the local-only read-only build.",
        "READ_ONLY_CONTROLLER_BLOCKED"
    )
}
