package ai.droidlm.execution

import ai.droidlm.intent.DroidLmAction
import ai.droidlm.intent.ScrollDirection
import ai.droidlm.intent.displayName

/**
 * Defense-in-depth execution allowlist for the readonly build.
 *
 * This policy is evaluated immediately before action dispatch. It is not a
 * replacement for removing mutating capabilities from the accessibility layer.
 */
internal object ReadOnlyExecutionPolicy {
    fun rejectionReason(action: DroidLmAction): String? = when (action) {
        is DroidLmAction.NoOp,
        is DroidLmAction.NeedLlmPlanning,
        is DroidLmAction.OpenApp,
        DroidLmAction.PressHome,
        DroidLmAction.PressBack,
        is DroidLmAction.WaitForUi,
        is DroidLmAction.SearchAccessibilityContent,
        DroidLmAction.TakeScreenshot,
        DroidLmAction.OcrScreen,
        is DroidLmAction.VerifyTextChange,
        DroidLmAction.Done -> null

        is DroidLmAction.Scroll -> {
            if (action.direction == ScrollDirection.UP || action.direction == ScrollDirection.DOWN) {
                null
            } else {
                "Readonly mode permits vertical scrolling only"
            }
        }

        is DroidLmAction.FindTextOnScreen -> {
            if (action.tapOnMatch) "Readonly mode forbids activating text matches" else null
        }

        else -> "Action ${action.displayName()} is blocked by readonly execution policy"
    }
}
