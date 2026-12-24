package ai.droidlm.execution

import ai.droidlm.intent.DroidLmAction
import ai.droidlm.intent.ScrollDirection
import ai.droidlm.intent.displayName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReadOnlyExecutionPolicyTest {
    @Test
    fun targetAppAllowlistFailsClosedAndHonorsDenylist() {
        assertEquals(false, TargetAppAllowlist.permits("com.example.app", ""))
        assertEquals(false, TargetAppAllowlist.permits("com.example.app", "com.other.app"))
        assertEquals(true, TargetAppAllowlist.permits("com.example.app", "com.example.app"))
        assertEquals(false, TargetAppAllowlist.permits("com.example.app", "com.example.app", "com.example.app"))
        assertEquals(setOf("com.one", "com.two"), TargetAppAllowlist.parse(" com.one,\ncom.two; "))
    }

    @Test
    fun permitsOnlyReadOnlyNavigationAndObservationActions() {
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.OpenApp("DiDi", "com.sdu.didi.psnger", "open target app")))
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.PressBack))
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.PressHome))
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.Scroll(ScrollDirection.UP, reason = "read next items")))
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.Scroll(ScrollDirection.DOWN, reason = "read next items")))
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.WaitForUi(reason = "wait")))
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.SearchAccessibilityContent(query = "订单", reason = "read")))
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.FindTextOnScreen("订单", tapOnMatch = false, reason = "read")))
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.TakeScreenshot))
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.OcrScreen))
        assertNull(ReadOnlyExecutionPolicy.rejectionReason(DroidLmAction.Done))
    }

    @Test
    fun rejectsMutatingAndExternalActions() {
        val blocked = listOf(
            DroidLmAction.Tap(10, 10, "tap"),
            DroidLmAction.TapNode("node", "tap"),
            DroidLmAction.LongPress(10, 10, reason = "long press"),
            DroidLmAction.TypeText("text", reason = "type"),
            DroidLmAction.DialogAction(buttonText = "确定", reason = "confirm"),
            DroidLmAction.SetToggle(label = "switch", value = true, reason = "toggle"),
            DroidLmAction.OpenUrl("https://example.com", "open link"),
            DroidLmAction.OpenDeepLink("app://external", "open deep link"),
            DroidLmAction.OpenAppStoreListing("Orders", "com.example.orders", "store listing"),
            DroidLmAction.OpenSettings("settings"),
            DroidLmAction.SwitchApp("Settings", "com.android.settings", "switch app"),
            DroidLmAction.OpenNotifications,
            DroidLmAction.OpenQuickSettings,
            DroidLmAction.OpenRecents,
            DroidLmAction.PermissionDecision(true, "grant"),
            DroidLmAction.FindTextOnScreen("订单", tapOnMatch = true, reason = "activate"),
            DroidLmAction.Scroll(ScrollDirection.LEFT, reason = "horizontal"),
            DroidLmAction.Scroll(ScrollDirection.RIGHT, reason = "horizontal")
        )

        blocked.forEach { action ->
            val reason = ReadOnlyExecutionPolicy.rejectionReason(action)
            assertEquals("Expected action to be blocked: ${action.displayName()}", true, reason != null)
        }
    }
}
