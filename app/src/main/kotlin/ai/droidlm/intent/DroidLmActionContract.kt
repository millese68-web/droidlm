package ai.droidlm.intent

object DroidLmActionContract {
    val supportedActions: List<String> = listOf(
        "OPEN_APP",
        "GLOBAL_HOME",
        "GLOBAL_BACK",
        "WAIT_FOR_UI",
        "FIND_TEXT_ON_SCREEN",
        "SEARCH_ACCESSIBILITY_CONTENT",
        "OCR_SCREEN",
        "TAKE_SCREENSHOT",
        "SCROLL",
        "VERIFY_TEXT_CHANGE",
        "DONE",
        "NO_OP"
    )

    val supportedActionsPrompt: String = supportedActions.joinToString(", ", postfix = ".")

    fun contains(action: String): Boolean = supportedActions.contains(action.uppercase())
}
