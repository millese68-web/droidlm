package ai.droidlm.textedit

import ai.droidlm.diagnostics.DebugLogStore
import ai.droidlm.intent.AnchorPosition
import ai.droidlm.intent.DocumentEdit
import ai.droidlm.logs.ActionLogRepository
import ai.droidlm.ocr.OcrEngine
import ai.droidlm.ocr.TextCoordinateMapper
import ai.droidlm.portal.ActionResult
import ai.droidlm.portal.PortalController
import ai.droidlm.relay.RelayClient

/**
 * Read-only text inspection adapter.
 *
 * Text mutation APIs remain present for source compatibility, but are blocked here
 * before reaching PortalController, OCR fallbacks, or any editable-node operation.
 */
class TextEditingController(
    private val portalController: PortalController,
    @Suppress("UNUSED_PARAMETER") private val ocrEngine: OcrEngine,
    @Suppress("UNUSED_PARAMETER") private val relayClient: RelayClient,
    @Suppress("UNUSED_PARAMETER") private val actionLogRepository: ActionLogRepository,
    @Suppress("UNUSED_PARAMETER") private val debugLogStore: DebugLogStore? = null,
    @Suppress("UNUSED_PARAMETER") private val coordinateMapper: TextCoordinateMapper = TextCoordinateMapper()
) {
    suspend fun getFocusedEditable(): EditableTarget? = portalController.findFocusedEditableNode()
        ?: portalController.findEditableNodes().firstOrNull()

    suspend fun readEditableText(target: EditableTarget): EditableTextSnapshot {
        val nodeId = target.nodeId
            ?: return EditableTextSnapshot("", null, null, null, TextSnapshotSource.UNKNOWN)
        val selection = portalController.getNodeSelection(nodeId)
        return EditableTextSnapshot(
            text = portalController.getNodeText(nodeId).orEmpty(),
            selectionStart = selection?.first,
            selectionEnd = selection?.second,
            hint = null,
            source = TextSnapshotSource.ACCESSIBILITY
        )
    }

    private fun blocked(): ActionResult = ActionResult.fail(
        "Text editing is disabled in the local-only read-only build.",
        "READ_ONLY_TEXT_EDIT_BLOCKED"
    )

    suspend fun setSelection(target: EditableTarget, start: Int, end: Int): ActionResult = blocked()
    suspend fun insertTextAtSelection(text: String): ActionResult = blocked()
    suspend fun replaceSelection(text: String): ActionResult = blocked()
    suspend fun setFullText(target: EditableTarget, text: String): ActionResult = blocked()
    suspend fun moveCursorBySemanticTarget(targetDescription: String): ActionResult = blocked()
    suspend fun insertTextAtSemanticTarget(targetDescription: String, textToInsert: String): ActionResult = blocked()
    suspend fun replaceTextRangeBySemanticTarget(targetDescription: String, replacementText: String): ActionResult = blocked()

    suspend fun insertTextAtAnchor(
        anchorText: String,
        anchorPosition: AnchorPosition,
        textToInsert: String,
        sectionLabel: String? = null,
        occurrenceIndex: Int? = null
    ): ActionResult = blocked()

    suspend fun replaceText(
        targetText: String,
        replacementText: String,
        sectionLabel: String? = null,
        occurrenceIndex: Int? = null
    ): ActionResult = blocked()

    suspend fun applyDocumentEdits(defaultSectionLabel: String?, edits: List<DocumentEdit>): ActionResult = blocked()
    suspend fun appendText(text: String): ActionResult = blocked()
    suspend fun prependText(text: String): ActionResult = blocked()
}
