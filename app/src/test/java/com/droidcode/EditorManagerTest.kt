package com.droidcode

import com.droidcode.editor.EditorManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EditorManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var editorMgr: EditorManager

    @Before
    fun setUp() {
        editorMgr = EditorManager.getInstance()
        editorMgr.closeAllTabs()
    }

    @Test
    fun testOpenTabAndSwitching() {
        val file1 = tempFolder.newFile("main.kt")
        val file2 = tempFolder.newFile("app.js")
        file1.writeText("fun main() {}")
        file2.writeText("console.log('hi');")

        assertEquals(0, editorMgr.tabs.size)
        assertEquals(-1, editorMgr.activeTabIndex)

        val tab1 = editorMgr.openFile(file1)
        assertEquals(1, editorMgr.tabs.size)
        assertEquals(0, editorMgr.activeTabIndex)
        assertEquals("main.kt", editorMgr.activeTab?.fileName)
        assertEquals("fun main() {}", editorMgr.activeTab?.content)

        val tab2 = editorMgr.openFile(file2)
        assertEquals(2, editorMgr.tabs.size)
        assertEquals(1, editorMgr.activeTabIndex)
        assertEquals("app.js", editorMgr.activeTab?.fileName)

        // Opening existing file should switch to it rather than create duplicate
        editorMgr.openFile(file1)
        assertEquals(2, editorMgr.tabs.size)
        assertEquals(0, editorMgr.activeTabIndex)
    }

    @Test
    fun testContentUpdatesAndDirtyState() {
        val file = tempFolder.newFile("test.txt")
        file.writeText("initial content")

        val tab = editorMgr.openFile(file)
        assertFalse(tab.isModified)

        editorMgr.updateActiveTabContent("updated content")
        assertTrue(tab.isModified)
        assertEquals("updated content", tab.content)

        // Save active tab
        editorMgr.saveActiveTab()
        assertFalse(tab.isModified)
        assertEquals("updated content", file.readText())
    }

    @Test
    fun testUndoAndRedo() {
        val file = tempFolder.newFile("notes.txt")
        file.writeText("A")

        editorMgr.openFile(file)
        editorMgr.updateActiveTabContent("B")
        editorMgr.updateActiveTabContent("C")

        assertTrue(editorMgr.canUndoActiveTab())
        editorMgr.undoActiveTab()
        assertEquals("B", editorMgr.activeTab?.content)

        editorMgr.undoActiveTab()
        assertEquals("A", editorMgr.activeTab?.content)

        assertTrue(editorMgr.canRedoActiveTab())
        editorMgr.redoActiveTab()
        assertEquals("B", editorMgr.activeTab?.content)
    }

    @Test
    fun testCloseTab() {
        val file1 = tempFolder.newFile("file1.txt")
        val file2 = tempFolder.newFile("file2.txt")
        editorMgr.openFile(file1)
        editorMgr.openFile(file2)

        assertEquals(2, editorMgr.tabs.size)
        editorMgr.closeTab(0)
        assertEquals(1, editorMgr.tabs.size)
        assertEquals("file2.txt", editorMgr.activeTab?.fileName)
    }

    @Test
    fun `closing a tab before the active tab keeps the same tab active`() {
        val a = tempFolder.newFile("a.kt").apply { writeText("a") }
        val b = tempFolder.newFile("b.kt").apply { writeText("b") }
        val c = tempFolder.newFile("c.kt").apply { writeText("c") }
        editorMgr.openFile(a)
        val tabB = editorMgr.openFile(b)
        editorMgr.openFile(c)
        editorMgr.selectTab(tabB.id)
        editorMgr.closeTab(0)
        assertEquals("b.kt", editorMgr.activeTab?.fileName)
    }

    @Test
    fun `updateCursor retains explicit line and column coordinates`() {
        val file = tempFolder.newFile("code.kt").apply { writeText("hello\nworld") }
        val tab = editorMgr.openFile(file)
        tab.updateCursor(2, 3)
        assertEquals(2, tab.line)
        assertEquals(3, tab.column)
    }

    @Test
    fun `updateSelection single point cursor does not corrupt line and column`() {
        val file = tempFolder.newFile("sample.kt").apply { writeText("val x = 1\nval y = 2") }
        val tab = editorMgr.openFile(file)
        tab.updateCursor(1, 4)
        tab.updateSelection(3, 3)
        assertEquals(1, tab.line)
        assertEquals(4, tab.column)
        assertEquals(3, tab.cursorPosition)
    }

    @Test
    fun `undoTab and redoTab operate independently on non-active tab`() {
        val file1 = tempFolder.newFile("file1.kt").apply { writeText("initial1") }
        val file2 = tempFolder.newFile("file2.kt").apply { writeText("initial2") }
        val tab1 = editorMgr.openFile(file1)
        val tab2 = editorMgr.openFile(file2)
        editorMgr.selectTab(tab2.id)

        editorMgr.updateTabContent(tab1, "updated1")
        editorMgr.updateTabContent(tab2, "updated2")

        // Undo tab1 while tab2 is active
        editorMgr.undoTab(tab1)
        assertEquals("initial1", tab1.content)
        assertEquals("updated2", tab2.content)

        // Redo tab1 while tab2 is active
        editorMgr.redoTab(tab1)
        assertEquals("updated1", tab1.content)
        assertEquals("updated2", tab2.content)
    }
}


