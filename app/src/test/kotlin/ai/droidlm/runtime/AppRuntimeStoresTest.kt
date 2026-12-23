package ai.droidlm.runtime

import ai.droidlm.intent.ScrollDirection
import ai.droidlm.portal.AccessibilityGateway
import ai.droidlm.portal.ActionResult
import ai.droidlm.portal.PortalState
import ai.droidlm.portal.ScreenshotResult
import ai.droidlm.textedit.EditableTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppRuntimeStoresTest {
    @Test fun overlayRuntimeStartsStoppedAndToggles() {
        val runtime = OverlayRuntime()

        assertFalse(runtime.isRunning.value)

        runtime.setRunning(true)
        assertTrue(runtime.isRunning.value)

        runtime.setRunning(false)
        assertFalse(runtime.isRunning.value)
    }

    @Test fun overlayRuntimeStoresAndClearsNotices() {
        val runtime = OverlayRuntime()

        assertNull(runtime.notice.value)

        runtime.showNotice("Uploaded", "gs://bucket/object.zip", OverlayNoticeKind.SUCCESS)

        assertEquals("Uploaded", runtime.notice.value?.title)
        assertEquals("gs://bucket/object.zip", runtime.notice.value?.details)
        assertEquals(OverlayNoticeKind.SUCCESS, runtime.notice.value?.kind)

        runtime.clearNotice()

        assertNull(runtime.notice.value)
    }

    @Test fun listeningRuntimeStartsStoppedAndToggles() {
        val runtime = ListeningRuntime()

        assertFalse(runtime.isRunning.value)

        runtime.setRunning(true)
        assertTrue(runtime.isRunning.value)

        runtime.setRunning(false)
        assertFalse(runtime.isRunning.value)
    }

    @Test fun accessibilityRuntimeIgnoresStaleDetach() {
        val runtime = AccessibilityRuntime()
        val firstGateway = FakeAccessibilityGateway()
        val secondGateway = FakeAccessibilityGateway()

        val firstToken = runtime.attach(firstGateway)
        val secondToken = runtime.attach(secondGateway)
        runtime.detach(firstToken)

        assertTrue(runtime.isConnected.value)
        assertSame(secondGateway, runtime.currentGateway())

        runtime.detach(secondToken)

        assertFalse(runtime.isConnected.value)
        assertNull(runtime.currentGateway())
    }

    @Test fun accessibilityRuntimeTracksEventStreamState() {
        val runtime = AccessibilityRuntime()

        val first = runtime.recordAccessibilityEvent(
            eventType = 1,
            packageName = "com.example",
            className = "ExampleActivity",
            contentChangeTypes = 2,
            windowChangeTypes = null,
            eventTimeMs = 100L,
            observedAtElapsedMs = 1_000L
        )
        val second = runtime.recordAccessibilityEvent(
            eventType = 2,
            packageName = "com.example.next",
            className = "NextActivity",
            contentChangeTypes = 4,
            windowChangeTypes = 8,
            eventTimeMs = 150L,
            observedAtElapsedMs = 1_250L
        )

        val state = runtime.eventState.value
        assertTrue(state.hasEvents)
        assertSame(second, state.lastEvent)
        assertSame(first, state.previousEvent)
        assertEquals(2L, state.sequence)
        assertEquals(50L, state.quietForMs(1_300L))
        assertEquals(0L, state.quietForMs(1_200L))
        assertEquals("com.example.next", state.lastEvent?.packageName)
        assertEquals(8, state.lastEvent?.windowChangeTypes)
    }

    @Test fun accessibilityRuntimeResetsEventStreamOnAttachAndDetach() {
        val runtime = AccessibilityRuntime()
        runtime.recordAccessibilityEvent(
            eventType = 1,
            packageName = "com.example",
            className = "ExampleActivity",
            contentChangeTypes = null,
            windowChangeTypes = null,
            eventTimeMs = 100L,
            observedAtElapsedMs = 1_000L
        )

        val token = runtime.attach(FakeAccessibilityGateway())

        assertFalse(runtime.eventState.value.hasEvents)
        assertEquals(0L, runtime.eventState.value.sequence)

        runtime.recordAccessibilityEvent(
            eventType = 2,
            packageName = "com.example",
            className = "ExampleActivity",
            contentChangeTypes = null,
            windowChangeTypes = null,
            eventTimeMs = 120L,
            observedAtElapsedMs = 1_200L
        )
        runtime.detach(token)

        assertFalse(runtime.eventState.value.hasEvents)
        assertEquals(0L, runtime.eventState.value.sequence)
    }

    private class FakeAccessibilityGateway : AccessibilityGateway {
        override fun captureState(includeAllWindows: Boolean): PortalState =
            PortalState(null, null, null, null, emptyList())

        override suspend fun scroll(
            direction: ScrollDirection,
            targetNodeId: String?,
            untilText: String?
        ): ActionResult = ActionResult.ok()

        override suspend fun waitForUi(
            text: String?,
            packageName: String?,
            nodeId: String?,
            timeoutMs: Int
        ): ActionResult = ActionResult.ok()

        override suspend fun findTextOnScreen(text: String): ActionResult = ActionResult.ok()
        override fun performGlobalBack(): ActionResult = ActionResult.ok()
        override fun performGlobalHome(): ActionResult = ActionResult.ok()
        override suspend fun takeScreenshotBitmap(): ScreenshotResult = ScreenshotResult(false)
        override fun findFocusedEditableTarget(): EditableTarget? = null
        override fun findEditableTargets(): List<EditableTarget> = emptyList()
        override fun getNodeText(nodeId: String): String? = null
        override fun getNodeSelection(nodeId: String): Pair<Int, Int>? = null
    }
}
