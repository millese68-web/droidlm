package ai.droidlm.prompts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PromptHistoryRepositoryTest {
    @Test fun recordsNewestFirstAndTrimsWithinCurrentSession() {
        val context = testContext()
        var now = 1_000L
        val repository = PromptHistoryRepository(context, maxEntries = 2, nowProvider = { now })

        repository.record(" first prompt ", "voice_prompt")
        now = 2_000L
        repository.record("second prompt", "manual_command")
        now = 3_000L
        repository.record("third prompt", "voice_prompt")

        val prompts = repository.prompts.value
        assertEquals(listOf("third prompt", "second prompt"), prompts.map { it.prompt })
        assertEquals(listOf(3_000L, 2_000L), prompts.map { it.timestampMs })
        assertEquals(listOf("voice_prompt", "manual_command"), prompts.map { it.source })
    }

    @Test fun doesNotPersistPromptsAcrossRepositoryInstances() {
        val context = testContext()
        val repository = PromptHistoryRepository(context, nowProvider = { 4_000L })
        repository.record("private spoken command", "voice_prompt")

        val restored = PromptHistoryRepository(context)
        assertEquals(emptyList<PromptHistoryEntry>(), restored.prompts.value)
        assertEquals(null, context.getSharedPreferences("prompt_history", Context.MODE_PRIVATE).getString("prompts", null))
    }

    @Test fun removesLegacyPlaintextHistoryOnInitialization() {
        val context = testContext()
        val preferences = context.getSharedPreferences("prompt_history", Context.MODE_PRIVATE)
        preferences.edit()
            .putString("prompts", """[{"prompt":"legacy private command","timestampMs":4000,"source":"voice_prompt"}]""")
            .commit()

        val repository = PromptHistoryRepository(context)

        assertEquals(emptyList<PromptHistoryEntry>(), repository.prompts.value)
        assertEquals(null, preferences.getString("prompts", null))
    }

    private fun testContext(): Context {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("prompt_history", Context.MODE_PRIVATE).edit().clear().commit()
        return context
    }
}
