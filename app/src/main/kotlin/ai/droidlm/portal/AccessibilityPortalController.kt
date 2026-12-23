package ai.droidlm.portal

import ai.droidlm.intent.DialogButtonRole
import ai.droidlm.intent.ImeActionType
import ai.droidlm.intent.MenuType
import ai.droidlm.intent.ScrollDirection
import ai.droidlm.logs.ActionLogRepository
import ai.droidlm.logs.ActionLogType
import ai.droidlm.runtime.AccessibilityRuntime
import ai.droidlm.textedit.EditableTarget
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.provider.Settings
import android.view.KeyEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AccessibilityPortalController(
    private val context: Context,
    private val logs: ActionLogRepository,
    private val accessibilityRuntime: AccessibilityRuntime
) : PortalController {
    override suspend fun isAccessibilityEnabled(): Boolean = withContext(Dispatchers.Main) {
        accessibilityRuntime.currentGateway() != null || isServiceEnabledInSettings()
    }

    override suspend fun getState(): PortalState = withContext(Dispatchers.Main) {
        accessibilityRuntime.currentGateway()?.captureState(includeAllWindows = false)
            ?: PortalState(null, null, null, null, emptyList())
    }

    override suspend fun getFullState(): PortalState? = withContext(Dispatchers.Main) {
        accessibilityRuntime.currentGateway()?.captureState(includeAllWindows = true)
    }

    private fun blockedReadonlyControllerAction(name: String): ActionResult =
        ActionResult.fail("$name is disabled in readonly mode", "READ_ONLY_CONTROLLER_BLOCKED")

    @Suppress("DEPRECATION")
    override suspend fun listPackages(): List<AppPackage> = withContext(Dispatchers.Default) {
        queryLauncherPackages()
    }

    override suspend fun openApp(packageName: String): ActionResult = withContext(Dispatchers.Main) {
        val packageManager = context.packageManager
        val info = runCatching { packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
            ?: return@withContext ActionResult.fail("App is not installed: $packageName", "APP_NOT_INSTALLED")
        if (!info.enabled) {
            return@withContext ActionResult.fail("App is disabled: $packageName", "APP_DISABLED")
        }
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: return@withContext ActionResult.fail("App has no launchable activity: $packageName", "APP_NOT_LAUNCHABLE")
        runCatching {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
        }.fold(
            onSuccess = {
                logs.log(ActionLogType.ACTION_RESULT, "Launched $packageName")
                ActionResult.ok("Launched $packageName")
            },
            onFailure = { ActionResult.fail("Failed to launch $packageName: ${it.message}", "LAUNCH_FAILED") }
        )
    }

    override suspend fun openAppStoreListing(packageName: String, appName: String?): ActionResult = blockedReadonlyControllerAction("OPEN_APP_STORE_LISTING")
    override suspend fun openSettings(): ActionResult = blockedReadonlyControllerAction("OPEN_SETTINGS")
    override suspend fun tap(x: Int, y: Int): ActionResult = blockedReadonlyControllerAction("TAP")
    override suspend fun tapNode(nodeId: String): ActionResult = blockedReadonlyControllerAction("TAP_NODE")
    override suspend fun tapText(text: String, role: String?, containerNodeId: String?): ActionResult = blockedReadonlyControllerAction("TAP_TEXT")
    override suspend fun focusNode(nodeId: String): ActionResult = blockedReadonlyControllerAction("FOCUS_NODE")
    override suspend fun longPressNode(nodeId: String?, text: String?, durationMs: Int): ActionResult = blockedReadonlyControllerAction("LONG_PRESS_NODE")
    override suspend fun scroll(direction: ScrollDirection, targetNodeId: String?, untilText: String?): ActionResult = withService {
        it.scroll(direction, targetNodeId, untilText)
    }

    override suspend fun waitForUi(text: String?, packageName: String?, nodeId: String?, timeoutMs: Int): ActionResult = withService {
        it.waitForUi(text, packageName, nodeId, timeoutMs)
    }

    override suspend fun pressImeAction(action: ImeActionType): ActionResult = blockedReadonlyControllerAction("PRESS_IME_ACTION")
    override suspend fun dialogAction(buttonText: String?, role: DialogButtonRole?): ActionResult = blockedReadonlyControllerAction("DIALOG_ACTION")
    override suspend fun openMenu(menu: MenuType): ActionResult = blockedReadonlyControllerAction("OPEN_MENU")
    override suspend fun selectTab(label: String): ActionResult = blockedReadonlyControllerAction("SELECT_TAB")
    override suspend fun setToggle(label: String?, nodeId: String?, value: Boolean): ActionResult = blockedReadonlyControllerAction("SET_TOGGLE")
    override suspend fun expandCollapse(label: String?, nodeId: String?, expanded: Boolean): ActionResult = blockedReadonlyControllerAction("EXPAND_COLLAPSE")
    override suspend fun setSlider(label: String?, nodeId: String?, value: Float?, percent: Int?): ActionResult = blockedReadonlyControllerAction("SET_SLIDER")
    override suspend fun refresh(targetNodeId: String?): ActionResult = blockedReadonlyControllerAction("REFRESH")
    override suspend fun findTextOnScreen(text: String, tapOnMatch: Boolean): ActionResult {
        if (tapOnMatch) return blockedReadonlyControllerAction("FIND_TEXT_AND_TAP")
        return withService { it.findTextOnScreen(text) }
    }


    override suspend fun longPress(x: Int, y: Int, durationMs: Int): ActionResult = blockedReadonlyControllerAction("LONG_PRESS")
    override suspend fun swipe(startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Int): ActionResult = blockedReadonlyControllerAction("SWIPE")
    override suspend fun typeText(text: String, clear: Boolean): ActionResult = blockedReadonlyControllerAction("TYPE_TEXT")
    override suspend fun inputTextAtCurrentCursor(text: String): ActionResult = blockedReadonlyControllerAction("INSERT_TEXT")
    override suspend fun sendKeyCode(keyCode: Int): ActionResult = when (keyCode) {
        KeyEvent.KEYCODE_BACK -> pressBack()
        KeyEvent.KEYCODE_HOME -> pressHome()
        else -> ActionResult.fail("Key code injection is not supported for $keyCode", "UNSUPPORTED_KEYCODE")
    }

    override suspend fun pressBack(): ActionResult = withService { it.performGlobalBack() }
    override suspend fun pressHome(): ActionResult = withService { it.performGlobalHome() }
    override suspend fun openNotifications(): ActionResult = blockedReadonlyControllerAction("OPEN_NOTIFICATIONS")
    override suspend fun openQuickSettings(): ActionResult = blockedReadonlyControllerAction("OPEN_QUICK_SETTINGS")
    override suspend fun openRecents(): ActionResult = blockedReadonlyControllerAction("OPEN_RECENTS")
    override suspend fun openUrl(url: String): ActionResult = blockedReadonlyControllerAction("OPEN_URL")
    override suspend fun openDeepLink(uri: String): ActionResult = blockedReadonlyControllerAction("OPEN_DEEP_LINK")
    override suspend fun takeScreenshot(): ScreenshotResult = withServiceScreenshot { it.takeScreenshotBitmap() }

    override suspend fun findFocusedEditableNode(): EditableTarget? = withContext(Dispatchers.Main) {
        accessibilityRuntime.currentGateway()?.findFocusedEditableTarget()
    }

    override suspend fun findEditableNodes(): List<EditableTarget> = withContext(Dispatchers.Main) {
        accessibilityRuntime.currentGateway()?.findEditableTargets().orEmpty()
    }

    override suspend fun getNodeText(nodeId: String): String? = withContext(Dispatchers.Main) {
        accessibilityRuntime.currentGateway()?.getNodeText(nodeId)
    }

    override suspend fun getNodeSelection(nodeId: String): Pair<Int, Int>? = withContext(Dispatchers.Main) {
        accessibilityRuntime.currentGateway()?.getNodeSelection(nodeId)
    }

    override suspend fun performSetSelection(nodeId: String, start: Int, end: Int): ActionResult = blockedReadonlyControllerAction("SET_SELECTION")
    override suspend fun performSetText(nodeId: String, text: String): ActionResult = blockedReadonlyControllerAction("SET_TEXT")
    @Suppress("DEPRECATION")
    private fun queryLauncherPackages(): List<AppPackage> {
        val packageManager = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcherIntent, 0)
            .asSequence()
            .mapNotNull { resolve ->
                val activityInfo = resolve.activityInfo ?: return@mapNotNull null
                val appInfo = activityInfo.applicationInfo ?: return@mapNotNull null
                val packageName = activityInfo.packageName ?: appInfo.packageName ?: return@mapNotNull null
                val activityName = activityInfo.name ?: return@mapNotNull null
                AppPackage(
                    packageName = packageName,
                    label = runCatching { packageManager.getApplicationLabel(appInfo).toString() }.getOrNull()
                        ?: resolve.loadLabel(packageManager)?.toString(),
                    isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                    enabled = appInfo.enabled && activityInfo.enabled,
                    launchable = true,
                    launchActivity = ComponentName(packageName, activityName).flattenToShortString()
                )
            }
            .distinctBy { it.packageName }
            .sortedWith(compareBy<AppPackage> { it.label?.lowercase().orEmpty() }.thenBy { it.packageName })
            .toList()
    }

    private suspend fun withService(block: suspend (AccessibilityGateway) -> ActionResult): ActionResult =
        withContext(Dispatchers.Main) {
            val service = accessibilityRuntime.currentGateway()
            if (service == null) ActionResult.fail("Accessibility service is not enabled", "ACCESSIBILITY_DISABLED")
            else block(service)
        }

    private suspend fun withServiceScreenshot(block: suspend (AccessibilityGateway) -> ScreenshotResult): ScreenshotResult =
        withContext(Dispatchers.Main) {
            val service = accessibilityRuntime.currentGateway()
            if (service == null) ScreenshotResult(false, message = "Accessibility service is not enabled", errorCode = "ACCESSIBILITY_DISABLED")
            else block(service)
        }

    private fun isServiceEnabledInSettings(): Boolean {
        val expectedSuffix = "${context.packageName}/${DroidLMAccessibilityService::class.java.name}"
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabled.split(':').any { it.equals(expectedSuffix, ignoreCase = true) || it.endsWith(DroidLMAccessibilityService::class.java.name) }
    }
}
