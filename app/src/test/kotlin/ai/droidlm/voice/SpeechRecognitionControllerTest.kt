package ai.droidlm.voice

import ai.droidlm.diagnostics.SpeechDiagnosticsLogger
import ai.droidlm.logs.ActionLogRepository
import ai.droidlm.settings.SettingsRepository
import android.Manifest
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class SpeechRecognitionControllerTest {
    @Test fun stopCurrentKeepsVoskActiveUntilTranscriptFinalizes() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val logs = ActionLogRepository()
        val diagnostics = SpeechDiagnosticsLogger(context, SettingsRepository(context), logs)
        val fakeVosk = FakeVoskRecognizer(context, logs, diagnostics)
        val controller = SpeechRecognitionController(context, logs, diagnostics, fakeVosk)

        val recognition = async {
            controller.recognizeCommand(
                preferOffline = true,
                maxDurationMs = 20_000L,
                languageTag = "en-US",
                diagnosticSessionId = "test-session"
            )
        }
        fakeVosk.ready.await()

        assertTrue(controller.stopCurrent())
        assertTrue(controller.state.value.isStopping)
        assertTrue(controller.state.value.isActive)

        fakeVosk.completeTranscript("open google docs")

        assertEquals("open google docs", recognition.await())
        assertEquals(1, fakeVosk.stopCalls)
        assertEquals(0, fakeVosk.cancelCalls)
        assertFalse(controller.state.value.isListening)
        assertFalse(controller.state.value.isStopping)
    }

    @Test fun voskAutoStopTransitionsToStoppingBeforeFinalTranscript() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val logs = ActionLogRepository()
        val diagnostics = SpeechDiagnosticsLogger(context, SettingsRepository(context), logs)
        val fakeVosk = FakeVoskRecognizer(context, logs, diagnostics)
        val controller = SpeechRecognitionController(context, logs, diagnostics, fakeVosk)

        val recognition = async {
            controller.recognizeCommand(
                preferOffline = true,
                maxDurationMs = 20_000L,
                languageTag = "en-US",
                diagnosticSessionId = "test-session"
            )
        }
        fakeVosk.ready.await()

        fakeVosk.signalStopping("silence_after_speech")

        assertFalse(controller.state.value.isListening)
        assertTrue(controller.state.value.isStopping)
        assertTrue(controller.state.value.isActive)

        fakeVosk.completeTranscript("open google docs")

        assertEquals("open google docs", recognition.await())
        assertFalse(controller.state.value.isStopping)
        assertEquals("open google docs", controller.state.value.finalTranscript)
    }


    @Test fun onlinePreferenceStillUsesOnlyBundledOfflineRecognizer() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val logs = ActionLogRepository()
        val diagnostics = SpeechDiagnosticsLogger(context, SettingsRepository(context), logs)
        val fakeVosk = FakeVoskRecognizer(context, logs, diagnostics)
        val controller = SpeechRecognitionController(context, logs, diagnostics, fakeVosk)

        val recognition = async {
            controller.recognizeCommand(
                preferOffline = false,
                maxDurationMs = 20_000L,
                languageTag = "en-US",
                diagnosticSessionId = "local-only-test"
            )
        }
        fakeVosk.ready.await()
        fakeVosk.completeTranscript("read visible orders")

        assertEquals("read visible orders", recognition.await())
        assertEquals(1, fakeVosk.recognitionCalls)
        assertEquals(fakeVosk.providerLabel, controller.state.value.providerLabel)
        assertTrue(logs.logs.value.none { it.message.contains("read visible orders", ignoreCase = true) })
        assertTrue(logs.logs.value.any { it.message == "Local speech transcription completed" })
    }

    @Test fun recognizerFailureTextIsNotWrittenToActionLogs() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val logs = ActionLogRepository()
        val diagnostics = SpeechDiagnosticsLogger(context, SettingsRepository(context), logs)
        val secret = "private pickup at Nanyang station"
        val failing = FakeOfflineRecognizer(
            providerLabel = "Local English",
            failure = IllegalStateException(secret)
        )
        val controller = SpeechRecognitionController(context, logs, diagnostics, failing)

        val error = runCatching {
            controller.recognizeCommand(
                preferOffline = true,
                maxDurationMs = 5_000L,
                languageTag = "en-US",
                diagnosticSessionId = "failure-redaction-test"
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertFalse(logs.logs.value.any { it.message.contains(secret, ignoreCase = true) })
        assertEquals("Local speech recognition failed.", logs.logs.value.first().message)
    }

    @Test fun unsupportedLanguageFailsClosedInsteadOfUsingSystemSpeech() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val logs = ActionLogRepository()
        val diagnostics = SpeechDiagnosticsLogger(context, SettingsRepository(context), logs)
        val local = FakeOfflineRecognizer(providerLabel = "Local English", transcript = "ignored")
        val unsupported = object : OfflineSpeechRecognizer by local {
            override fun supportsLanguage(languageTag: String): Boolean = false
        }
        val controller = SpeechRecognitionController(context, logs, diagnostics, unsupported)

        val error = runCatching {
            controller.recognizeCommand(
                preferOffline = false,
                maxDurationMs = 5_000L,
                languageTag = "zh-CN",
                diagnosticSessionId = "unsupported-local-test"
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertTrue(error?.message.orEmpty().contains("System or online speech recognition is disabled"))
        assertEquals(0, local.recognitionCalls)
    }

    private class FakeOfflineRecognizer(
        override val providerLabel: String,
        private val transcript: String = "",
        private val failure: Throwable? = null,
        private val supportedLanguages: Set<String> = setOf("en")
    ) : OfflineSpeechRecognizer {
        var recognitionCalls = 0
            private set

        override fun supportsLanguage(languageTag: String): Boolean =
            java.util.Locale.forLanguageTag(languageTag).language in supportedLanguages

        override suspend fun preloadModel(languageTag: String, source: String): Boolean = failure == null

        override suspend fun recognizeCommand(
            languageTag: String,
            maxDurationMs: Long,
            diagnosticSessionId: String?,
            callbacks: VoskOfflineSpeechRecognizer.Callbacks
        ): String {
            recognitionCalls += 1
            failure?.let { throw it }
            return transcript
        }

        override fun stopCurrent(): Boolean = false

        override fun cancelCurrent(): Boolean = false
    }


    @Test fun voskSupportsChineseAndEnglishButDoesNotClaimOtherLanguages() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val logs = ActionLogRepository()
        val diagnostics = SpeechDiagnosticsLogger(context, SettingsRepository(context), logs)
        val recognizer = VoskOfflineSpeechRecognizer(context, logs, diagnostics)

        assertTrue(recognizer.supportsLanguage("zh-CN"))
        assertTrue(recognizer.supportsLanguage("zh-Hans-CN"))
        assertTrue(recognizer.supportsLanguage("en-US"))
        assertFalse(recognizer.supportsLanguage("ja-JP"))
    }

    @Test fun fallbackSelectsVoskForChineseWhenSherpaOnlySupportsEnglish() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val logs = ActionLogRepository()
        val diagnostics = SpeechDiagnosticsLogger(context, SettingsRepository(context), logs)
        val primary = FakeOfflineRecognizer(
            providerLabel = "Sherpa offline English speech",
            transcript = "should not be used",
            supportedLanguages = setOf("en")
        )
        val fallback = FakeOfflineRecognizer(
            providerLabel = "Built-in offline Vosk speech",
            transcript = "打开设置",
            supportedLanguages = setOf("en", "zh")
        )
        val recognizer = FallbackOfflineSpeechRecognizer(primary, fallback, diagnostics)

        assertTrue(recognizer.supportsLanguage("zh-CN"))
        val transcript = recognizer.recognizeCommand(
            languageTag = "zh-CN",
            maxDurationMs = 5_000L,
            diagnosticSessionId = "chinese-fallback-test",
            callbacks = VoskOfflineSpeechRecognizer.Callbacks()
        )

        assertEquals("打开设置", transcript)
        assertEquals(0, primary.recognitionCalls)
        assertEquals(1, fallback.recognitionCalls)
        assertEquals(fallback.providerLabel, recognizer.providerLabel)
    }

    @Test fun offlineRecognizerFallsBackWhenPrimaryFails() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val logs = ActionLogRepository()
        val diagnostics = SpeechDiagnosticsLogger(context, SettingsRepository(context), logs)
        val primary = FakeOfflineRecognizer(providerLabel = "Sherpa offline English speech", failure = IllegalStateException("Sherpa model missing"))
        val fallback = FakeOfflineRecognizer(providerLabel = "Built-in offline English speech", transcript = "open my summary of docs")
        val recognizer = FallbackOfflineSpeechRecognizer(primary, fallback, diagnostics)

        val transcript = recognizer.recognizeCommand(
            languageTag = "en-US",
            maxDurationMs = 20_000L,
            diagnosticSessionId = "test-session",
            callbacks = VoskOfflineSpeechRecognizer.Callbacks()
        )

        assertEquals("open my summary of docs", transcript)
        assertEquals(1, primary.recognitionCalls)
        assertEquals(1, fallback.recognitionCalls)
        assertEquals(fallback.providerLabel, recognizer.providerLabel)
    }


    private class FakeVoskRecognizer(
        context: Context,
        logs: ActionLogRepository,
        diagnostics: SpeechDiagnosticsLogger
    ) : VoskOfflineSpeechRecognizer(context, logs, diagnostics) {
        val ready = CompletableDeferred<Unit>()
        private val transcript = CompletableDeferred<String>()
        private lateinit var callbacks: Callbacks
        var recognitionCalls = 0
            private set
        var stopCalls = 0
            private set
        var cancelCalls = 0
            private set

        fun completeTranscript(value: String) {
            transcript.complete(value)
        }

        fun signalStopping(reason: String) {
            callbacks.onStopping(reason)
        }

        override fun supportsLanguage(languageTag: String): Boolean = true

        override suspend fun recognizeCommand(
            languageTag: String,
            maxDurationMs: Long,
            diagnosticSessionId: String?,
            callbacks: Callbacks
        ): String {
            recognitionCalls += 1
            this.callbacks = callbacks
            callbacks.onStarting()
            callbacks.onReady()
            ready.complete(Unit)
            return transcript.await()
        }

        override fun stopCurrent(): Boolean {
            stopCalls += 1
            return true
        }

        override fun cancelCurrent(): Boolean {
            cancelCalls += 1
            transcript.completeExceptionally(IllegalStateException("Built-in offline speech cancelled."))
            return true
        }
    }
}
