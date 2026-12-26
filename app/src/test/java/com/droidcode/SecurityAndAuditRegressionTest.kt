package com.droidcode

import com.droidcode.database.sqlite.SqliteDatabaseProvider
import com.droidcode.editor.EditorTab
import com.droidcode.editor.FileViewerType
import com.droidcode.editor.UndoManager
import com.droidcode.filesystem.LocalFileSystem
import com.droidcode.filesystem.PathValidator
import com.droidcode.filesystem.SafUtils
import com.droidcode.language.css.CssColorHelper
import com.droidcode.language.js.JsSyntaxChecker
import com.droidcode.language.json.JsonToolHelper
import com.droidcode.project.ProjectTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecurityAndAuditRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun pathValidatorRejectsTraversalAndSeparators() {
        val parent = tempFolder.newFolder("safe_parent")
        val badNames = listOf("", "  ", ".", "..", "../evil", "a/b", "a\\b", "foo\u0000bar")
        for (name in badNames) {
            var threw = false
            try {
                PathValidator.resolveSafeChild(parent, name)
            } catch (_: IllegalArgumentException) {
                threw = true
            } catch (_: SecurityException) {
                threw = true
            }
            assertTrue("Expected rejection for '$name'", threw)
        }

        val good = PathValidator.resolveSafeChild(parent, "main.kt")
        assertEquals("main.kt", good.name)
    }

    @Test
    fun pathValidatorPrefixBoundaryCheckPreventsFalsePositive() {
        val root = tempFolder.newFolder("prefix_test")
        val foo = File(root, "foo").apply { mkdirs() }
        val foobar = File(root, "foobar").apply { mkdirs() }

        assertFalse(PathValidator.isSameOrInside(foobar, foo))
        assertTrue(PathValidator.isSameOrInside(foo, foo))
        val inside = File(foo, "sub").apply { mkdirs() }
        assertTrue(PathValidator.isSameOrInside(inside, foo))

        // Moving foo into sibling foobar must succeed (previously failed due to naive startsWith)
        val moved = LocalFileSystem.getInstance().moveFileOrDirectory(foo, foobar)
        assertTrue(moved.exists())
        assertEquals(foobar.canonicalPath, moved.parentFile?.canonicalPath)
    }

    @Test
    fun localFileSystemRejectsPathTraversalOnCreateAndRename() {
        val root = tempFolder.newFolder("fs_traversal")
        val fs = LocalFileSystem.getInstance()
        val f = fs.createFile(root, "ok.txt")

        var createThrew = false
        try {
            fs.createFile(root, "../escape.txt")
        } catch (_: Exception) {
            createThrew = true
        }
        assertTrue(createThrew)

        var renameThrew = false
        try {
            fs.renameFile(f, "../escape2.txt")
        } catch (_: Exception) {
            renameThrew = true
        }
        assertTrue(renameThrew)
    }

    @Test
    fun safCleanFileNamePreservesProseAndDateTxtFiles() {
        assertEquals("report.2026.txt", SafUtils.getCleanFileName("report.2026.txt"))
        assertEquals("notes.final.txt", SafUtils.getCleanFileName("notes.final.txt"))
        assertEquals("v1.0.txt", SafUtils.getCleanFileName("v1.0.txt"))
        assertEquals("temp.bat", SafUtils.getCleanFileName("temp.bat.txt"))
    }

    @Test
    fun sqliteHelpersEscapeIdentifiersAndCsvFormulas() {
        assertEquals("\"my\"\"table\"", SqliteDatabaseProvider.quoteIdentifier("my\"table"))
        assertEquals("\"'=CMD|'/C calc'!A0\"", SqliteDatabaseProvider.escapeCsvCell("=CMD|'/C calc'!A0"))
        assertEquals("\"hello \"\"world\"\"\"", SqliteDatabaseProvider.escapeCsvCell("hello \"world\""))
        assertTrue(SqliteDatabaseProvider.isDestructiveSql("DROP TABLE users;"))
        assertTrue(SqliteDatabaseProvider.isDestructiveSql("/* comment */ DELETE FROM users;"))
        assertFalse(SqliteDatabaseProvider.isDestructiveSql("SELECT * FROM users;"))
        assertEquals("SELECT 1", SqliteDatabaseProvider.stripLeadingSqlComments("-- lead\n/* block */\nSELECT 1"))
    }

    @Test
    fun jsonToolRejectsTrailingGarbageAndCapsDepth() {
        assertTrue(JsonToolHelper.formatJson("{\"a\":1} GARBAGE").isFailure)
        assertTrue(JsonToolHelper.minifyJson("[1,2] trailing").isFailure)
        val deep = "[".repeat(120) + "1" + "]".repeat(120)
        val treeRes = JsonToolHelper.buildJsonTree(deep)
        assertTrue(treeRes.isSuccess)
    }

    @Test
    fun cssColorHelperWrapsHue360ToRed() {
        val c360 = CssColorHelper.parseColor("hsl(360, 100%, 50%)")
        assertNotNull(c360)
        assertEquals(255, CssColorHelper.red(c360!!))
        assertEquals(0, CssColorHelper.green(c360))
        assertEquals(0, CssColorHelper.blue(c360))
    }

    @Test
    fun jsSyntaxCheckerHandlesRegexAndTemplateExpressions() {
        val code = """
            const re = /["'(\[{]/g;
            const greet = (u) => `hi ${'$'}{u.name || "anon"}!`;
        """.trimIndent()
        val diags = JsSyntaxChecker.checkSyntax(code)
        assertTrue("Expected no diagnostics, got: $diags", diags.isEmpty())
    }

    @Test
    fun projectTemplateEscapesHtmlAndJsLiterals() {
        val root = tempFolder.newFolder("template_escape")
        val weirdName = "demo_<tag>\"name"
        val proj = ProjectTemplate.createProjectFromTemplate(root, weirdName, ProjectTemplate.Type.WEB)
        val html = File(proj.directory, "index.html").readText()
        assertFalse(html.contains("<tag>"))
        assertTrue(html.contains("&lt;tag&gt;"))
        val js = File(proj.directory, "app.js").readText()
        assertTrue(js.contains("\\\"name"))
    }

    @Test
    fun editorTabRecognizesUtf16BomAndTracksExternalVersionSeparately() {
        val root = tempFolder.newFolder("bom_test")
        val utf16File = File(root, "utf16.txt")
        val bom = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        val payload = "hi".toByteArray(Charsets.UTF_16LE)
        utf16File.writeBytes(bom + payload)
        assertEquals(FileViewerType.TEXT, EditorTab.detectViewerType(utf16File))

        val tab = EditorTab(utf16File.absolutePath, utf16File.name, "abc")
        val extBefore = tab.externalContentVersion
        tab.updateContent("abcd", fromEditorView = true)
        assertEquals(extBefore, tab.externalContentVersion)
        tab.updateContent("abcde", fromEditorView = false)
        assertEquals(extBefore + 1, tab.externalContentVersion)
    }

    @Test
    fun undoManagerDoesNotCorruptStackOnMismatchWithoutSnapshot() {
        val mgr = UndoManager()
        val bigBase = "a".repeat(3000)
        mgr.pushState(bigBase)
        mgr.pushState(bigBase + "X")
        assertTrue(mgr.canUndo())
        // Passing an unrelated document must NOT drop the undo entry silently
        val res = mgr.undoWithCursor("totally different text")
        assertEquals("totally different text", res.text)
        assertTrue(mgr.canUndo())
        assertFalse(mgr.canRedo())
    }

    @Test
    fun localFileSystemFlagsInvalidUtf8AsDecodingWarning() {
        val root = tempFolder.newFolder("encoding_test")
        val file = File(root, "latin1.txt")
        // 0xFF 0xFE is UTF-16LE BOM, so use 0xE9 ('é' in ISO-8859-1, invalid standalone UTF-8)
        file.writeBytes(byteArrayOf('c'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), 0xE9.toByte()))
        val result = LocalFileSystem.getInstance().readFileWithMetadata(file)
        assertTrue(result.hadDecodingErrors)
        assertEquals("ISO-8859-1", result.encoding)
    }
}
