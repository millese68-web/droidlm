package ai.droidlm.execution

import ai.droidlm.intent.AnchorPosition
import ai.droidlm.intent.DroidLmAction
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Test

class ExecutionDiagnosticsPrivacyTest {
    @Test fun actionTraceTargetsNeverStoreScreenTextPreviews() {
        val secret = "Passenger Zhang pickup 12:30 Nanyang East Station"
        val actions = listOf(
            DroidLmAction.TapText(text = secret, reason = "find passenger"),
            DroidLmAction.WaitForUi(text = secret, reason = "wait for card"),
            DroidLmAction.FindTextOnScreen(text = secret, reason = "locate card"),
            DroidLmAction.DialogAction(buttonText = secret, reason = "inspect dialog"),
            DroidLmAction.SelectTab(label = secret, reason = "inspect tab"),
            DroidLmAction.NavigateToArtifactTarget(label = secret, reason = "inspect item"),
            DroidLmAction.TapTextAnchor(anchorText = secret, anchorPosition = AnchorPosition.BEFORE, reason = "inspect anchor"),
            DroidLmAction.InsertTextAtAnchor(anchorText = secret, anchorPosition = AnchorPosition.BEFORE, text = secret, sectionLabel = secret, reason = "inspect insertion")
        )
        actions.forEach { action ->
            val fields = ExecutionDiagnostics.actionTargetSpecForLog(action)
            val serialized = fields.toString()
            assertFalse("Sensitive screen text leaked for ${action.javaClass.simpleName}", serialized.contains(secret))
            assertFalse(serialized.contains("Preview"))
        }
        assertEquals(secret.length, ExecutionDiagnostics.actionTargetSpecForLog(actions[1])["textLength"])
    }
}
