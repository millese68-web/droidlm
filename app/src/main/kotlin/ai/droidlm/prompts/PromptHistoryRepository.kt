package ai.droidlm.prompts

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PromptHistoryEntry(
    val prompt: String,
    val timestampMs: Long,
    val source: String
)

class PromptHistoryRepository(
    context: Context,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val nowProvider: () -> Long = { System.currentTimeMillis() }
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val _prompts = MutableStateFlow<List<PromptHistoryEntry>>(emptyList())
    val prompts: StateFlow<List<PromptHistoryEntry>> = _prompts.asStateFlow()

    init {
        // Remove plaintext command history written by older versions of the app.
        preferences.edit().remove(KEY_PROMPTS).commit()
    }

    fun record(prompt: String, source: String) {
        val trimmed = prompt.trim()
        if (trimmed.isBlank()) return
        val updated = (listOf(PromptHistoryEntry(trimmed, nowProvider(), source)) + _prompts.value)
            .take(maxEntries.coerceAtLeast(1))
        _prompts.value = updated
    }

    fun clear() {
        _prompts.value = emptyList()
        preferences.edit().remove(KEY_PROMPTS).apply()
    }

    companion object {
        private const val PREFERENCES_NAME = "prompt_history"
        private const val KEY_PROMPTS = "prompts"
        private const val DEFAULT_MAX_ENTRIES = 50
    }
}
