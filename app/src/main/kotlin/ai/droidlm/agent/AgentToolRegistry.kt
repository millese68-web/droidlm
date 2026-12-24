package ai.droidlm.agent

import ai.droidlm.intent.DroidLmAction
import ai.droidlm.intent.DroidLmActionContract
import ai.droidlm.portal.AppPackage
import ai.droidlm.portal.PortalState
import ai.droidlm.relay.RelayClient
import org.json.JSONObject

class AgentToolRegistry(
    private val relayClient: RelayClient = RelayClient()
) {
    private val specs: Map<String, AgentToolSpec> = defaultSpecs().associateBy { it.name }

    fun toolSpecs(): List<AgentToolSpec> = specs.values.sortedBy { it.name }

    fun toExecution(
        call: AgentToolCall,
        state: PortalState?,
        packages: List<AppPackage>,
        callsSoFarByTool: Map<String, Int> = emptyMap(),
        allowedPackageNames: Set<String> = emptySet()
    ): Result<AgentToolExecution> {
        val spec = specs[call.name]
            ?: return Result.failure(IllegalArgumentException("Unknown agent tool: ${call.name}"))
        val currentCallsForTool = callsSoFarByTool[call.name] ?: 0
        if (currentCallsForTool >= spec.maxCallsPerRun) {
            return Result.failure(IllegalStateException("Tool ${call.name} exceeded run limit ${spec.maxCallsPerRun}"))
        }
        val action = runCatching { call.toAction() }
            .getOrElse { return Result.failure(it) }
        validateAction(action, state, packages, allowedPackageNames)?.let { return Result.failure(IllegalArgumentException(it)) }
        return Result.success(AgentToolExecution(call, spec, action))
    }

    fun isFreshObservationRequired(action: DroidLmAction, spec: AgentToolSpec): Boolean =
        spec.requiresFreshObservationAfter || action is DroidLmAction.OpenApp || action is DroidLmAction.OpenAppStoreListing ||
            action is DroidLmAction.Tap || action is DroidLmAction.TapNode || action is DroidLmAction.TapText ||
            action is DroidLmAction.Scroll || action is DroidLmAction.Swipe || action is DroidLmAction.PressBack ||
            action is DroidLmAction.OpenSettings || action is DroidLmAction.SwitchApp || action is DroidLmAction.TypeText ||
            action is DroidLmAction.InsertText || action is DroidLmAction.ReplaceSelection || action is DroidLmAction.SetFullText ||
            action is DroidLmAction.AppendText || action is DroidLmAction.PrependText

    private fun AgentToolCall.toAction(): DroidLmAction {
        val obj = JSONObject(args.toString())
        obj.put("action", name)
        if (!obj.has("reason") && reason.isNotBlank()) obj.put("reason", reason)
        return relayClient.parsePlanActionJson(obj.toString())
    }

    private fun validateAction(action: DroidLmAction, state: PortalState?, packages: List<AppPackage>, allowedPackageNames: Set<String>): String? = when (action) {
        is DroidLmAction.OpenApp -> if (action.packageName.trim().lowercase() !in allowedPackageNames) "App package is not in the configured target-app allowlist" else validateLaunchablePackage(action.packageName, packages)
        is DroidLmAction.OpenAppStoreListing -> validatePackageName(action.packageName)
        is DroidLmAction.SwitchApp -> action.packageName?.let { validateLaunchablePackage(it, packages) }
        is DroidLmAction.ShareToApp -> action.packageName?.let { validateLaunchablePackage(it, packages) }
        is DroidLmAction.TapNode -> validateNode(action.nodeId, state, "TAP_NODE")
        is DroidLmAction.FocusNode -> validateNode(action.nodeId, state, "FOCUS_NODE")
        is DroidLmAction.LongPressNode -> action.nodeId?.let { validateNode(it, state, "LONG_PRESS_NODE") }
        is DroidLmAction.SetToggle -> action.nodeId?.let { validateNode(it, state, "SET_TOGGLE") }
        is DroidLmAction.ExpandCollapse -> action.nodeId?.let { validateNode(it, state, "EXPAND_COLLAPSE") }
        is DroidLmAction.SetSlider -> action.nodeId?.let { validateNode(it, state, "SET_SLIDER") }
        is DroidLmAction.Refresh -> action.targetNodeId?.let { validateNode(it, state, "REFRESH") }
        is DroidLmAction.WaitForUi -> null
        is DroidLmAction.Tap -> validateCoordinates(action.x, action.y, state, "TAP")
        is DroidLmAction.LongPress -> validateCoordinates(action.x, action.y, state, "LONG_PRESS")
        is DroidLmAction.Swipe -> validateCoordinates(action.startX, action.startY, state, "SWIPE")
            ?: validateCoordinates(action.endX, action.endY, state, "SWIPE")
        else -> null
    }

    private fun validateLaunchablePackage(packageName: String, packages: List<AppPackage>): String? {
        validatePackageName(packageName)?.let { return it }
        if (packages.isEmpty()) return null
        val pkg = packages.firstOrNull { it.packageName == packageName }
            ?: return "Package is not installed: $packageName"
        if (pkg.enabled == false) return "Package is disabled: $packageName"
        if (pkg.launchable == false) return "Package is not launchable: $packageName"
        return null
    }

    private fun validatePackageName(packageName: String): String? =
        if (packageName.isBlank()) "Package name is required" else null

    private fun validateNode(nodeId: String, state: PortalState?, toolName: String): String? {
        if (nodeId.isBlank()) return "$toolName requires nodeId"
        if (state == null) return null
        return if (state.nodes.any { it.nodeId == nodeId }) null else "$toolName target node is not present: $nodeId"
    }

    private fun validateCoordinates(x: Int, y: Int, state: PortalState?, toolName: String): String? {
        if (x < 0 || y < 0) return "$toolName coordinates must be non-negative"
        val width = state?.screenWidth
        val height = state?.screenHeight
        if (width != null && x > width) return "$toolName x coordinate is outside the screen"
        if (height != null && y > height) return "$toolName y coordinate is outside the screen"
        return null
    }

    companion object {
        fun defaultSpecs(): List<AgentToolSpec> = listOf(
            AgentToolSpec("DONE", ToolRisk.READ_ONLY, mutating = false, requiresFreshObservationAfter = false),
            AgentToolSpec("NO_OP", ToolRisk.READ_ONLY, mutating = false, requiresFreshObservationAfter = false),
            AgentToolSpec("OPEN_APP", ToolRisk.SAFE_NAVIGATION, mutating = true, requiresFreshObservationAfter = true),
            AgentToolSpec("GLOBAL_HOME", ToolRisk.SAFE_NAVIGATION, mutating = true, requiresFreshObservationAfter = true),
            AgentToolSpec("GLOBAL_BACK", ToolRisk.SAFE_NAVIGATION, mutating = true, requiresFreshObservationAfter = true),
            AgentToolSpec("WAIT_FOR_UI", ToolRisk.READ_ONLY, mutating = false, requiresFreshObservationAfter = false),
            AgentToolSpec("FIND_TEXT_ON_SCREEN", ToolRisk.READ_ONLY, mutating = false, requiresFreshObservationAfter = false),
            AgentToolSpec("SEARCH_ACCESSIBILITY_CONTENT", ToolRisk.READ_ONLY, mutating = false, requiresFreshObservationAfter = false),
            AgentToolSpec("OCR_SCREEN", ToolRisk.READ_ONLY, mutating = false, requiresFreshObservationAfter = false, maxCallsPerRun = 2),
            AgentToolSpec("TAKE_SCREENSHOT", ToolRisk.READ_ONLY, mutating = false, requiresFreshObservationAfter = false, maxCallsPerRun = 2),
            AgentToolSpec("SCROLL", ToolRisk.SAFE_NAVIGATION, mutating = true, requiresFreshObservationAfter = true),
            AgentToolSpec("VERIFY_TEXT_CHANGE", ToolRisk.READ_ONLY, mutating = false, requiresFreshObservationAfter = false)
        ).also(::validateContractCoverage)

        private fun validateContractCoverage(specs: List<AgentToolSpec>) {
            val specNames = specs.map { it.name }.toSet()
            val contractNames = DroidLmActionContract.supportedActions.toSet()
            require(specNames.all { it in contractNames }) {
                "Agent tool specs contain actions outside DroidLmActionContract: ${specNames - contractNames}"
            }
        }
    }
}
