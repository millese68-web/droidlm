package ai.droidlm.portal

import ai.droidlm.intent.ScrollDirection
import ai.droidlm.textedit.EditableTarget

/**
 * Read-only bridge to the Android accessibility service.
 *
 * Deliberately excludes click, typing, focus, menu, toggle, gesture,
 * notification-shade and other state-mutating operations.
 */
interface AccessibilityGateway {
    fun captureState(includeAllWindows: Boolean): PortalState
    suspend fun scroll(direction: ScrollDirection, targetNodeId: String?, untilText: String?): ActionResult
    suspend fun waitForUi(text: String?, packageName: String?, nodeId: String?, timeoutMs: Int): ActionResult
    suspend fun findTextOnScreen(text: String): ActionResult
    fun performGlobalBack(): ActionResult
    fun performGlobalHome(): ActionResult
    suspend fun takeScreenshotBitmap(): ScreenshotResult
    fun findFocusedEditableTarget(): EditableTarget?
    fun findEditableTargets(): List<EditableTarget>
    fun getNodeText(nodeId: String): String?
    fun getNodeSelection(nodeId: String): Pair<Int, Int>?
}
