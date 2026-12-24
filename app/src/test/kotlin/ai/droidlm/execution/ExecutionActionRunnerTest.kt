package ai.droidlm.execution

import ai.droidlm.appinventory.AppInventoryRepository
import ai.droidlm.context.DeviceContextAggregator
import ai.droidlm.diagnostics.SpeechDiagnosticsLogger
import ai.droidlm.fileops.WorkspaceFileOperationController
import ai.droidlm.intent.DialogButtonRole
import ai.droidlm.intent.DroidLmAction
import ai.droidlm.intent.ImeActionType
import ai.droidlm.intent.MenuType
import ai.droidlm.intent.ScrollDirection
import ai.droidlm.intent.displayName
import ai.droidlm.logs.ActionLogRepository
import ai.droidlm.ocr.OcrEngine
import ai.droidlm.ocr.OcrResult
import ai.droidlm.ocr.OcrSource
import ai.droidlm.portal.ActionResult
import ai.droidlm.portal.AppPackage
import ai.droidlm.portal.PortalController
import ai.droidlm.portal.PortalState
import ai.droidlm.portal.ScreenshotResult
import ai.droidlm.portal.UiNode
import ai.droidlm.relay.DeviceContext
import ai.droidlm.relay.RelayClient
import ai.droidlm.settings.SettingsRepository
import ai.droidlm.textedit.EditableTarget
import ai.droidlm.textedit.TextEditingController
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExecutionActionRunnerTest {
    @Test fun switchAppIsBlockedInReadonlyMode() = runTest {
        val portal = FakePortal()
        val runner = runner(portal)

        val result = runner.execute(
            DroidLmAction.SwitchApp(appName = "Docs", packageName = "com.google.android.apps.docs", reason = "switch"),
            transcript = "switch to docs",
            finishState = false
        )

        assertFalse(result.success)
        assertEquals("READ_ONLY_POLICY_BLOCKED", result.errorCode)
        assertTrue(portal.operations.isEmpty())
    }

    @Test fun openAppFailureDoesNotOfferExternalStoreFallback() = runTest {
        val portal = FakePortal(openAppResult = ActionResult.fail("Missing", "APP_NOT_INSTALLED"))
        val requests = mutableListOf<DroidLmAction>()
        val prompts = mutableListOf<String?>()
        val runner = runner(portal, allowedPackages = "com.example.orders", confirm = { _, action, _, _, promptOverride ->
            requests += action
            prompts += promptOverride
            true
        })

        val result = runner.execute(
            DroidLmAction.OpenApp(appName = "Orders", packageName = "com.example.orders", reason = "open"),
            transcript = "open orders",
            finishState = false,
            diagnosticSessionId = "session"
        )

        assertFalse(result.success)
        assertEquals("APP_NOT_INSTALLED", result.errorCode)
        assertEquals(listOf("openApp:com.example.orders"), portal.operations)
        assertTrue(requests.isEmpty())
        assertTrue(prompts.isEmpty())
    }

    @Test fun navigateToArtifactTargetIsBlockedInReadonlyMode() = runTest {
        val portal = FakePortal(
            state = PortalState(
                packageName = "com.google.android.apps.docs",
                activityName = "DriveActivity",
                screenWidth = 100,
                screenHeight = 100,
                nodes = listOf(
                    UiNode(
                        nodeId = "row-1",
                        text = "Meeting notes",
                        contentDescription = null,
                        className = null,
                        packageName = "com.google.android.apps.docs",
                        bounds = Rect(0, 0, 50, 20),
                        clickable = true,
                        editable = false,
                        focused = false,
                        enabled = true,
                        selected = false
                    )
                )
            )
        )
        val runner = runner(portal)

        val result = runner.execute(
            DroidLmAction.NavigateToArtifactTarget(label = "Meeting notes", nodeId = "row-1", kind = "file", reason = "open the file"),
            transcript = "navigate to meeting notes",
            finishState = false
        )

        assertFalse(result.success)
        assertEquals("READ_ONLY_POLICY_BLOCKED", result.errorCode)
        assertTrue(portal.operations.isEmpty())
    }

    @Test fun mutatingActionsAreRejectedBeforeAnyControllerDispatch() = runTest {
        val portal = FakePortal()
        val runner = runner(portal)
        val blockedActions = listOf(
            DroidLmAction.Tap(10, 10, "tap"),
            DroidLmAction.TapNode("node-1", "tap node"),
            DroidLmAction.LongPress(10, 10, reason = "long press"),
            DroidLmAction.TypeText("do not type", reason = "type"),
            DroidLmAction.SetToggle(label = "accept", value = true, reason = "toggle"),
            DroidLmAction.DialogAction(buttonText = "Confirm", reason = "confirm"),
            DroidLmAction.PermissionDecision(allow = true, reason = "permission"),
            DroidLmAction.OpenUrl("https://example.com", "open link"),
            DroidLmAction.OpenDeepLink("app://unsafe", "open deep link"),
            DroidLmAction.ShareToApp(appName = "Messages", reason = "share"),
            DroidLmAction.PressImeAction(ImeActionType.SEND, reason = "send"),
            DroidLmAction.InsertText("do not insert", reason = "insert")
        )

        blockedActions.forEach { action ->
            val result = runner.execute(action, transcript = "read only test", finishState = false)
            assertFalse("Expected ${action.displayName()} to be rejected", result.success)
            assertEquals("READ_ONLY_POLICY_BLOCKED", result.errorCode)
        }
        assertTrue("No blocked action may reach the portal controller", portal.operations.isEmpty())
    }

    @Test fun searchAccessibilityContentReturnsSectionCandidate() = runTest {
        val portal = FakePortal(
            state = PortalState(
                packageName = "com.google.android.apps.docs",
                activityName = "DriveActivity",
                screenWidth = 100,
                screenHeight = 100,
                nodes = listOf(
                    UiNode(
                        nodeId = "preview",
                        text = null,
                        contentDescription = "- Meetings - Next sync, H&O PAT Weekly, PAT Touchbase",
                        className = null,
                        packageName = "com.google.android.apps.docs",
                        bounds = Rect(0, 0, 100, 50),
                        clickable = false,
                        editable = false,
                        focused = false,
                        enabled = true,
                        selected = false
                    )
                )
            )
        )
        val logs = ActionLogRepository()
        val runner = runner(portal, logs = logs)

        val result = runner.execute(
            DroidLmAction.SearchAccessibilityContent(
                sectionLabel = "Meetings",
                exclude = "Next",
                ordinal = 1,
                maxMatches = 3,
                reason = "find first meeting title without Next"
            ),
            transcript = "select first meeting without Next",
            finishState = false
        )

        assertTrue(result.success)
        assertTrue(result.message.contains("H&O PAT Weekly"))
        assertTrue(logs.logs.value.none { it.message.contains("H&O PAT Weekly") })
        assertTrue(logs.logs.value.any { it.message == "Accessibility content search completed" })
    }

    private suspend fun runner(
        portal: FakePortal,
        allowedPackages: String = "",
        confirm: suspend (String, DroidLmAction, String, String?, String?) -> Boolean = { _, _, _, _, _ -> false },
        logs: ActionLogRepository = ActionLogRepository()
    ): ExecutionActionRunner {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settingsRepository = SettingsRepository(context)
        if (allowedPackages.isNotBlank()) settingsRepository.updatePackageAllowlist(allowedPackages)
        val diagnostics = SpeechDiagnosticsLogger(context, settingsRepository, logs)
        val textEditingController = TextEditingController(
            portal,
            object : OcrEngine {
                override suspend fun recognize(bitmap: Bitmap, deviceContext: DeviceContext?) =
                    OcrResult("", emptyList(), emptyList(), emptyList(), emptyList(), OcrSource.ML_KIT_ON_DEVICE)
            },
            RelayClient(),
            logs
        )
        val appInventoryRepository = AppInventoryRepository(context, packageLoader = { emptyList() })
        return ExecutionActionRunner(
            settingsRepository = settingsRepository,
            portalController = portal,
            textEditingController = textEditingController,
            workspaceFileOperationController = WorkspaceFileOperationController(context, textEditingController, logs),
            ocrEngine = object : OcrEngine {
                override suspend fun recognize(bitmap: Bitmap, deviceContext: DeviceContext?) =
                    OcrResult("", emptyList(), emptyList(), emptyList(), emptyList(), OcrSource.ML_KIT_ON_DEVICE)
            },
            deviceContextAggregator = DeviceContextAggregator(appInventoryRepository, emptyList(), diagnostics),
            logs = logs,
            diagnostics = diagnostics,
            debugLogStore = null,
            cloudScreenshotAnalyzer = null,
            uiState = MutableStateFlow(ExecutionUiState()),
            executionDiagnostics = ExecutionDiagnostics(diagnostics, portal),
            cancellationResult = { null },
            finish = { it },
            requestConfirmation = confirm,
            handlePlanning = { _, _ -> ActionResult.fail("planning not under test", "PLANNING_NOT_TESTED") }
        )
    }

    private class FakePortal(
        private val openAppResult: ActionResult = ActionResult.ok("Opened"),
        private val state: PortalState = PortalState("pkg", null, 100, 100, emptyList())
    ) : PortalController {
        val operations = mutableListOf<String>()
        private val target = EditableTarget("node", "pkg", "EditText", Rect(0, 0, 200, 80), true, true, true, true, true)

        override suspend fun isAccessibilityEnabled() = true
        override suspend fun getState() = state
        override suspend fun getFullState() = getState()
        override suspend fun listPackages(): List<AppPackage> = emptyList()
        override suspend fun openApp(packageName: String): ActionResult {
            operations += "openApp:$packageName"
            return openAppResult
        }
        override suspend fun openAppStoreListing(packageName: String, appName: String?): ActionResult {
            operations += "openStore:$packageName:$appName"
            return ActionResult.ok("store")
        }
        override suspend fun openSettings() = ActionResult.ok()
        override suspend fun tap(x: Int, y: Int): ActionResult { operations += "tap:$x:$y"; return ActionResult.ok() }
        override suspend fun tapNode(nodeId: String): ActionResult {
            operations += "tapNode:$nodeId"
            return ActionResult.ok()
        }
        override suspend fun focusNode(nodeId: String) = ActionResult.ok()
        override suspend fun longPress(x: Int, y: Int, durationMs: Int): ActionResult { operations += "longPress:$x:$y"; return ActionResult.ok() }
        override suspend fun tapText(text: String, role: String?, containerNodeId: String?): ActionResult {
            operations += "tapText:$text"
            return ActionResult.ok()
        }
        override suspend fun longPressNode(nodeId: String?, text: String?, durationMs: Int) = ActionResult.ok()
        override suspend fun scroll(direction: ScrollDirection, targetNodeId: String?, untilText: String?): ActionResult {
            operations += "scroll:${direction.name}:$untilText"
            return ActionResult.ok()
        }
        override suspend fun waitForUi(text: String?, packageName: String?, nodeId: String?, timeoutMs: Int) = ActionResult.ok()
        override suspend fun pressImeAction(action: ImeActionType): ActionResult { operations += "ime:$action"; return ActionResult.ok() }
        override suspend fun dialogAction(buttonText: String?, role: DialogButtonRole?): ActionResult { operations += "dialog:$buttonText:$role"; return ActionResult.ok() }
        override suspend fun openMenu(menu: MenuType) = ActionResult.ok()
        override suspend fun selectTab(label: String): ActionResult {
            operations += "selectTab:$label"
            return ActionResult.ok()
        }
        override suspend fun setToggle(label: String?, nodeId: String?, value: Boolean): ActionResult { operations += "toggle:$label:$nodeId:$value"; return ActionResult.ok() }
        override suspend fun expandCollapse(label: String?, nodeId: String?, expanded: Boolean) = ActionResult.ok()
        override suspend fun setSlider(label: String?, nodeId: String?, value: Float?, percent: Int?) = ActionResult.ok()
        override suspend fun refresh(targetNodeId: String?) = ActionResult.ok()
        override suspend fun findTextOnScreen(text: String, tapOnMatch: Boolean) = ActionResult.ok()
        override suspend fun swipe(startX: Int, startY: Int, endX: Int, endY: Int, durationMs: Int) = ActionResult.ok()
        override suspend fun typeText(text: String, clear: Boolean): ActionResult { operations += "typeText"; return ActionResult.ok() }
        override suspend fun inputTextAtCurrentCursor(text: String) = ActionResult.ok()
        override suspend fun sendKeyCode(keyCode: Int) = ActionResult.ok()
        override suspend fun pressBack() = ActionResult.ok()
        override suspend fun pressHome() = ActionResult.ok()
        override suspend fun openNotifications() = ActionResult.ok()
        override suspend fun openQuickSettings() = ActionResult.ok()
        override suspend fun openRecents() = ActionResult.ok()
        override suspend fun openUrl(url: String): ActionResult { operations += "openUrl:$url"; return ActionResult.ok() }
        override suspend fun openDeepLink(uri: String): ActionResult { operations += "deepLink:$uri"; return ActionResult.ok() }
        override suspend fun takeScreenshot() = ScreenshotResult(false, message = "unused")
        override suspend fun findFocusedEditableNode() = target
        override suspend fun findEditableNodes() = listOf(target)
        override suspend fun getNodeText(nodeId: String) = ""
        override suspend fun getNodeSelection(nodeId: String) = 0 to 0
        override suspend fun performSetSelection(nodeId: String, start: Int, end: Int) = ActionResult.ok()
        override suspend fun performSetText(nodeId: String, text: String) = ActionResult.ok()
    }
}
