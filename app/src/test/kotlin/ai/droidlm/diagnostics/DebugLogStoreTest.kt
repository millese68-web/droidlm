package ai.droidlm.diagnostics

import ai.droidlm.logs.ActionLogRepository
import ai.droidlm.settings.SettingsRepository
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
class DebugLogStoreTest {
    @Test fun diagnosticsRedactsSpokenTextAndPromptFieldsBeforePersistence() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.cacheDir, "droidlm-diagnostics").deleteRecursively()
        val settingsRepository = SettingsRepository(context)
        val diagnosticsLogger = SpeechDiagnosticsLogger(context, settingsRepository, ActionLogRepository())

        settingsRepository.updateDebugLoggingEnabled(true)
        diagnosticsLogger.setEnabled(true)
        diagnosticsLogger.record(
            null,
            "privacy_redaction_test",
            mapOf(
                "transcript" to "private pickup at Nanyang station",
                "transcriptLength" to 34,
                "alternatives" to listOf("private alternate destination"),
                "nested" to mapOf("prompt" to "private planning request", "safeCount" to 3)
            )
        )

        val snapshot = diagnosticsLogger.exportSnapshot()
        assertNotNull(snapshot)
        val contents = snapshot!!.readText()

        assertFalse(contents.contains("private pickup at Nanyang station"))
        assertFalse(contents.contains("private alternate destination"))
        assertFalse(contents.contains("private planning request"))
        assertTrue(contents.contains("\"transcriptLength\":34"))
        assertTrue(contents.contains("\"safeCount\":3"))
    }

    @Test fun bundleIncludesIssueDescriptionWhenProvided() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.cacheDir, "droidlm-debug-logs").deleteRecursively()
        File(context.cacheDir, "droidlm-debug-exports").deleteRecursively()
        File(context.cacheDir, "droidlm-diagnostics").deleteRecursively()

        val settingsRepository = SettingsRepository(context)
        val actionLogs = ActionLogRepository()
        val diagnosticsLogger = SpeechDiagnosticsLogger(context, settingsRepository, actionLogs)
        val debugLogStore = DebugLogStore(context, settingsRepository, actionLogs, diagnosticsLogger)
        val description = "Speech stopped after I tapped record."

        settingsRepository.updateDebugLoggingEnabled(true)
        diagnosticsLogger.setEnabled(true)
        assertNotNull(debugLogStore.retainText("state", "test", "diagnostic body"))

        val bundle = debugLogStore.createBundle(description)

        assertNotNull(bundle)
        ZipFile(bundle!!).use { zip ->
            assertEquals("$description\n", zip.readEntry("issue-description.txt"))
            val manifest = zip.readEntry("manifest.json")
            assertTrue(manifest.contains("\"path\":\"issue-description.txt\""))
            assertTrue(manifest.contains("\"category\":\"issue\""))
            assertFalse(zip.entries().asSequence().any { it.name.contains("state/") })
        }
        assertFalse(File(context.cacheDir, "droidlm-debug-logs").exists())
        }
    }

    @Test fun manifestRecordsPrivacyMetadataForRetainedSensitiveCategories() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.cacheDir, "droidlm-debug-logs").deleteRecursively()
        File(context.cacheDir, "droidlm-debug-exports").deleteRecursively()
        File(context.cacheDir, "droidlm-diagnostics").deleteRecursively()

        val settingsRepository = SettingsRepository(context)
        val actionLogs = ActionLogRepository()
        val diagnosticsLogger = SpeechDiagnosticsLogger(context, settingsRepository, actionLogs)
        val debugLogStore = DebugLogStore(context, settingsRepository, actionLogs, diagnosticsLogger)

        settingsRepository.updateDebugLoggingEnabled(true)
        diagnosticsLogger.setEnabled(true)
        assertNotNull(debugLogStore.retainText("audio", "test-audio", "pcm bytes", extension = "pcm"))
        assertNotNull(debugLogStore.retainText("llm", "plan-preview", "{}", extension = "json"))

        val bundle = debugLogStore.createBundle("network timeout")

        assertNotNull(bundle)
        ZipFile(bundle!!).use { zip ->
            val manifest = zip.readEntry("manifest.json")
            assertTrue(manifest.contains("\"includesRawAudio\":false"))
            assertTrue(manifest.contains("\"includesLlmTraces\":false"))
            assertTrue(manifest.contains("\"includesScreenshots\":false"))
            assertTrue(manifest.contains("\"apiKeysIncluded\":false"))
            assertFalse(zip.entries().asSequence().any { it.name.contains("audio/") || it.name.contains("llm/") || it.name.contains("screenshots/") })
        }
        assertFalse(File(context.cacheDir, "droidlm-debug-logs").exists())
        }
    }


    @Test fun expiredCaptureFilesArePrunedBeforeBundleCreation() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.cacheDir, "droidlm-debug-logs").deleteRecursively()
        File(context.cacheDir, "droidlm-debug-exports").deleteRecursively()
        File(context.cacheDir, "droidlm-diagnostics").deleteRecursively()

        val settingsRepository = SettingsRepository(context)
        val actionLogs = ActionLogRepository()
        val diagnosticsLogger = SpeechDiagnosticsLogger(context, settingsRepository, actionLogs)
        val debugLogStore = DebugLogStore(context, settingsRepository, actionLogs, diagnosticsLogger)
        settingsRepository.updateDebugLoggingEnabled(true)
        diagnosticsLogger.setEnabled(true)

        val expired = debugLogStore.retainText("screenshots", "expired", "old screen pixels")
        val fresh = debugLogStore.retainText("state", "fresh", "safe metadata")
        assertNotNull(expired)
        assertNotNull(fresh)
        expired!!.setLastModified(System.currentTimeMillis() - 8L * 24 * 60 * 60 * 1_000)

        val bundle = debugLogStore.createBundle()
        assertNotNull(bundle)
        assertFalse(expired.exists())
        assertFalse(fresh!!.exists())
        ZipFile(bundle!!).use { zip ->
            assertFalse(zip.entries().asSequence().any { it.name.contains("expired") })
            assertFalse(zip.entries().asSequence().any { it.name.contains("fresh") })
        }
        assertFalse(File(context.cacheDir, "droidlm-debug-logs").exists())
    }

    private fun ZipFile.readEntry(name: String): String {
        val entry = getEntry(name) ?: throw AssertionError("Missing zip entry $name")
        return getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}
