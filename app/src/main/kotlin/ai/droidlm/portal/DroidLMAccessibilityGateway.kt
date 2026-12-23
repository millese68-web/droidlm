package ai.droidlm.portal

import ai.droidlm.intent.ScrollDirection
import ai.droidlm.textedit.EditableTarget

internal class DroidLMAccessibilityGateway(
    private val service: DroidLMAccessibilityService
) : AccessibilityGateway {
    override fun captureState(includeAllWindows: Boolean): PortalState =
        service.captureState(includeAllWindows)

    override suspend fun scroll(
        direction: ScrollDirection,
        targetNodeId: String?,
        untilText: String?
    ): ActionResult = service.scroll(direction, targetNodeId, untilText)

    override suspend fun waitForUi(
        text: String?,
        packageName: String?,
        nodeId: String?,
        timeoutMs: Int
    ): ActionResult = service.waitForUi(text, packageName, nodeId, timeoutMs)

    override suspend fun findTextOnScreen(text: String): ActionResult =
        service.findTextOnScreen(text, tapOnMatch = false)

    override fun performGlobalBack(): ActionResult = service.performGlobalBack()

    override fun performGlobalHome(): ActionResult = service.performGlobalHome()

    override suspend fun takeScreenshotBitmap(): ScreenshotResult =
        service.takeScreenshotBitmap()

    override fun findFocusedEditableTarget(): EditableTarget? =
        service.findFocusedEditableTarget()

    override fun findEditableTargets(): List<EditableTarget> =
        service.findEditableTargets()

    override fun getNodeText(nodeId: String): String? = service.getNodeText(nodeId)

    override fun getNodeSelection(nodeId: String): Pair<Int, Int>? =
        service.getNodeSelection(nodeId)
}
