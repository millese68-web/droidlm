package ai.droidlm.e2e

import ai.droidlm.DroidLMApp
import ai.droidlm.intent.DroidLmAction
import android.os.Environment
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class DroidLmWorkspaceFileOpsReleaseE2ETest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val targetContext = instrumentation.targetContext
    private val app: DroidLMApp
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() = runBlocking {
        grantWorkspaceFilePermissions()
        app.executor.cancelActive()
    }

    @After
    fun tearDown() {
        runCatching { executeShell("am force-stop $DOCS_PACKAGE") }
        runCatching { executeShell("am force-stop $SHEETS_PACKAGE") }
    }

    @Test
    fun bulletOperationIsBlockedWithoutChangingDocumentFile() = runBlocking {
        val seed = "Shopping list\ncurrent line\nnext line\n"
        val file = prepareFile("docs/current-line.txt", seed, "text/plain", DOCS_PACKAGE)
        val result = app.workspaceFileOperationController.formatCurrentLineAsBullet(
            "Add a bullet point on the current line",
            DroidLmAction.FormatCurrentLineAsBullet(fileUri = fileUri(file))
        )
        assertBlocked(result)
        assertEquals(seed, readDeviceFile(file.absolutePath))
    }

    @Test
    fun replaceOperationIsBlockedWithoutChangingDocumentFile() = runBlocking {
        val seed = "Release note: draft\n"
        val file = prepareFile("docs/replace-draft.txt", seed, "text/plain", DOCS_PACKAGE)
        val result = app.workspaceFileOperationController.replaceDocumentText(
            "Replace draft with final",
            DroidLmAction.ReplaceDocumentText(targetText = "draft", replacementText = "final", fileUri = fileUri(file))
        )
        assertBlocked(result)
        assertEquals(seed, readDeviceFile(file.absolutePath))
    }

    @Test
    fun appendNoteOperationIsBlockedWithoutChangingDocumentFile() = runBlocking {
        val seed = "Quarterly notes\n"
        val file = prepareFile("docs/append-note.txt", seed, "text/plain", DOCS_PACKAGE)
        val result = app.workspaceFileOperationController.appendDocumentNote(
            "Append a note saying reviewed by DroidLM",
            DroidLmAction.AppendDocumentNote(note = "reviewed by DroidLM", fileUri = fileUri(file))
        )
        assertBlocked(result)
        assertEquals(seed, readDeviceFile(file.absolutePath))
    }

    @Test
    fun setCurrentCellOperationIsBlockedWithoutChangingSpreadsheetFile() = runBlocking {
        val seed = "Year,Value\n,10\n"
        val file = prepareFile("spreadsheets/current-cell.csv", seed, "text/csv", SHEETS_PACKAGE)
        val result = app.workspaceFileOperationController.setCurrentSheetCell(
            "Put 2026 in the current cell",
            DroidLmAction.SetCurrentSheetCell(value = "2026", fileUri = fileUri(file))
        )
        assertBlocked(result)
        assertEquals(seed, readDeviceFile(file.absolutePath))
    }

    @Test
    fun addSpreadsheetRowOperationIsBlockedWithoutChangingSpreadsheetFile() = runBlocking {
        val seed = "Month,Value,Status\nMarch,80,pending\n"
        val file = prepareFile("spreadsheets/add-row.csv", seed, "text/csv", SHEETS_PACKAGE)
        val result = app.workspaceFileOperationController.addSpreadsheetRow(
            "Add a row with April, 120, approved",
            DroidLmAction.AddSpreadsheetRow(values = listOf("April", "120", "approved"), fileUri = fileUri(file))
        )
        assertBlocked(result)
        assertEquals(seed, readDeviceFile(file.absolutePath))
    }

    private fun assertBlocked(result: ai.droidlm.portal.ActionResult) {
        assertFalse(result.success)
        assertEquals("READ_ONLY_CONTROLLER_BLOCKED", result.errorCode)
    }

    private fun prepareFile(relativePath: String, seedText: String, mimeType: String, viewerPackage: String): File {
        val file = File(deviceRunRoot(), relativePath)
        val directory = file.parentFile ?: throw AssertionError("Expected parent directory for ${file.absolutePath}")
        if (!directory.exists()) executeShell("mkdir -p ${directory.absolutePath}")
        assertTrue(directory.exists() || directory.mkdirs())
        FileOutputStream(file).bufferedWriter(Charsets.UTF_8).use { it.write(seedText) }
        assertTrue(file.isFile)
        executeShell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://${file.absolutePath}")
        executeShell(
            "am start -W -a android.intent.action.VIEW -p $viewerPackage -d file://${file.absolutePath} -t $mimeType"
        )
        SystemClock.sleep(250)
        return file
    }

    private fun grantWorkspaceFilePermissions() = Unit

    private fun fileUri(file: File): String = "file://${file.absolutePath}"

    private fun readDeviceFile(devicePath: String): String = executeShell("cat $devicePath")

    private fun executeShell(command: String): String {
        val output = instrumentation.uiAutomation.executeShellCommand(command)
        return output.use { descriptor ->
            java.io.FileInputStream(descriptor.fileDescriptor).bufferedReader().use { it.readText() }
        }
    }

    private fun deviceRunRoot(): File {
        val documentsDir = targetContext.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
            ?: throw AssertionError("Expected app-specific external documents directory")
        return File(documentsDir, "DroidLMTestRuns/file-ops-release")
    }

    companion object {
        private const val DOCS_PACKAGE = "com.google.android.apps.docs.editors.docs"
        private const val SHEETS_PACKAGE = "com.google.android.apps.docs.editors.sheets"
    }
}
