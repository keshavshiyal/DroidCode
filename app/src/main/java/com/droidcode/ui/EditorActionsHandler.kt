package com.droidcode.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.droidcode.editor.EditorManager
import com.droidcode.editor.EditorTab
import com.droidcode.git.GitService
import com.droidcode.project.WorkspaceManager
import com.droidcode.settings.AppSettings
import java.io.File
import kotlin.math.max
import kotlin.math.min

object EditorActionsHandler {

    fun cut(context: Context, tab: EditorTab, value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val text = value.text
        val sel = value.selection
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return

        if (sel.start != sel.end) {
            val cutText = text.substring(min(sel.start, sel.end), max(sel.start, sel.end))
            clipboard.setPrimaryClip(ClipData.newPlainText("editor", cutText))
            val newText = text.substring(0, min(sel.start, sel.end)) + text.substring(max(sel.start, sel.end))
            onUpdate(TextFieldValue(newText, TextRange(min(sel.start, sel.end))))
        } else {
            val lineInfo = getLineAtCursor(text, sel.start)
            clipboard.setPrimaryClip(ClipData.newPlainText("editor", lineInfo.lineText))
            val (removeStart, removeEnd) = if (lineInfo.lineEnd < text.length) {
                lineInfo.lineStart to (lineInfo.lineEnd + 1)
            } else if (lineInfo.lineStart > 0) {
                (lineInfo.lineStart - 1) to lineInfo.lineEnd
            } else {
                0 to text.length
            }
            val newText = text.substring(0, removeStart) + text.substring(removeEnd)
            onUpdate(TextFieldValue(newText, TextRange(removeStart.coerceAtMost(newText.length))))
        }
    }

    fun copy(context: Context, tab: EditorTab, value: TextFieldValue) {
        val text = value.text
        val sel = value.selection
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return

        val copyText = if (sel.start != sel.end) {
            text.substring(min(sel.start, sel.end), max(sel.start, sel.end))
        } else {
            getLineAtCursor(text, sel.start).lineText
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("editor", copyText))
        Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
    }

    fun paste(context: Context, value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clipData = clipboard.primaryClip
        if (clipData != null && clipData.itemCount > 0) {
            val pasteText = clipData.getItemAt(0).coerceToText(context)?.toString() ?: ""
            insertTextAtSelection(value, pasteText, onUpdate)
        }
    }

    fun pastePlain(context: Context, value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clipData = clipboard.primaryClip
        if (clipData != null && clipData.itemCount > 0) {
            val rawText = clipData.getItemAt(0).coerceToText(context)?.toString() ?: ""
            val plainText = rawText.replace("\r", "")
            insertTextAtSelection(value, plainText, onUpdate)
        }
    }

    fun selectAll(value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        onUpdate(value.copy(selection = TextRange(0, value.text.length)))
    }

    fun selectLine(value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val lineInfo = getLineAtCursor(value.text, value.selection.start)
        onUpdate(value.copy(selection = TextRange(lineInfo.lineStart, lineInfo.lineEnd)))
    }

    fun duplicateLineOrSelection(value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val text = value.text
        val sel = value.selection
        if (sel.start != sel.end) {
            val start = min(sel.start, sel.end)
            val end = max(sel.start, sel.end)
            val selectedText = text.substring(start, end)
            val newText = text.substring(0, end) + selectedText + text.substring(end)
            onUpdate(TextFieldValue(newText, TextRange(end, end + selectedText.length)))
        } else {
            val lineInfo = getLineAtCursor(text, sel.start)
            val newText = text.substring(0, lineInfo.lineEnd) + "\n" + lineInfo.lineText + text.substring(lineInfo.lineEnd)
            val newCursor = lineInfo.lineEnd + 1 + (sel.start - lineInfo.lineStart)
            onUpdate(TextFieldValue(newText, TextRange(newCursor.coerceAtMost(newText.length))))
        }
    }

    fun deleteLine(value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val text = value.text
        val lineInfo = getLineAtCursor(text, value.selection.start)
        val removeEnd = (lineInfo.lineEnd + 1).coerceAtMost(text.length)
        val newText = text.substring(0, lineInfo.lineStart) + text.substring(removeEnd)
        onUpdate(TextFieldValue(newText, TextRange(lineInfo.lineStart.coerceAtMost(newText.length))))
    }

    fun joinLines(value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val text = value.text
        val lineInfo = getLineAtCursor(text, value.selection.start)
        if (lineInfo.lineEnd < text.length) {
            val nextLineStart = lineInfo.lineEnd + 1
            val nextLineInfo = getLineAtCursor(text, nextLineStart)
            val trimmedNext = nextLineInfo.lineText.trimStart()
            val newText = text.substring(0, lineInfo.lineEnd) + " " + trimmedNext + text.substring(nextLineInfo.lineEnd)
            onUpdate(TextFieldValue(newText, TextRange(lineInfo.lineEnd)))
        }
    }

    fun goToLine(tab: EditorTab, targetLine: Int, onUpdate: (TextFieldValue) -> Unit) {
        val lines = tab.content.split("\n")
        val validLine = targetLine.coerceIn(1, lines.size.coerceAtLeast(1))
        var offset = 0
        for (i in 0 until (validLine - 1)) {
            offset += lines[i].length + 1
        }
        tab.updateCursor(offset)
        onUpdate(TextFieldValue(tab.content, TextRange(offset)))
    }

    fun goToDefinition(context: Context, tab: EditorTab, value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val symbol = getSymbolAtCursor(value.text, value.selection.start)
        if (symbol.isEmpty()) {
            Toast.makeText(context, "No symbol under cursor", Toast.LENGTH_SHORT).show()
            return
        }
        val lines = tab.content.split("\n")
        val defPattern = Regex("""\b(fun|class|interface|object|enum|def|val|var|const|function|struct|type)\s+${Regex.escape(symbol)}\b""")

        for ((idx, lineText) in lines.withIndex()) {
            if (defPattern.containsMatchIn(lineText)) {
                goToLine(tab, idx + 1, onUpdate)
                Toast.makeText(context, "Jumped to definition of '$symbol'", Toast.LENGTH_SHORT).show()
                return
            }
        }
        Toast.makeText(context, "No declaration/definition found for '$symbol'", Toast.LENGTH_LONG).show()
    }

    fun formatDocument(tab: EditorTab, onUpdate: (TextFieldValue) -> Unit) {
        val lines = tab.content.split("\n")
        var indentLevel = 0
        val formatted = StringBuilder()

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                formatted.append("\n")
                continue
            }
            if (trimmed.startsWith("}") || trimmed.startsWith(")") || trimmed.startsWith("]") || trimmed.startsWith("</")) {
                indentLevel = (indentLevel - 1).coerceAtLeast(0)
            }
            formatted.append("    ".repeat(indentLevel)).append(trimmed).append("\n")

            val openCount = trimmed.count { it == '{' || it == '(' || it == '[' }
            val closeCount = trimmed.count { it == '}' || it == ')' || it == ']' }
            indentLevel = (indentLevel + openCount - closeCount).coerceAtLeast(0)
        }

        val resultText = formatted.toString().trimEnd() + "\n"
        tab.updateContent(resultText)
        onUpdate(TextFieldValue(resultText, TextRange(tab.cursorPosition.coerceAtMost(resultText.length))))
    }

    fun toggleCommentLine(tab: EditorTab, value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val prefix = when (tab.languageId.lowercase()) {
            "python", "shell", "yaml", "toml", "config" -> "# "
            "sql" -> "-- "
            "html", "xml" -> "<!-- "
            else -> "// "
        }
        val suffix = if (tab.languageId.lowercase() in listOf("html", "xml")) " -->" else ""

        val text = value.text
        val lineInfo = getLineAtCursor(text, value.selection.start)
        val lineText = lineInfo.lineText

        val newText = if (lineText.trimStart().startsWith(prefix.trim())) {
            val leadingLen = lineText.takeWhile { it == ' ' || it == '\t' }.length
            val pTrim = prefix.trim()
            val afterPrefix = if (lineText.startsWith(prefix, leadingLen)) {
                lineText.removeRange(leadingLen, leadingLen + prefix.length)
            } else {
                lineText.removeRange(leadingLen, leadingLen + pTrim.length)
            }
            val uncompressed = if (suffix.isNotEmpty() && afterPrefix.trimEnd().endsWith(suffix.trim())) {
                val trimmedEndLen = afterPrefix.trimEnd().length
                val sLen = if (afterPrefix.startsWith(suffix, (trimmedEndLen - suffix.length).coerceAtLeast(0))) {
                    suffix.length
                } else {
                    suffix.trim().length
                }
                afterPrefix.removeRange(trimmedEndLen - sLen, trimmedEndLen)
            } else {
                afterPrefix
            }
            text.substring(0, lineInfo.lineStart) + uncompressed + text.substring(lineInfo.lineEnd)
        } else {
            val indented = prefix + lineText + suffix
            text.substring(0, lineInfo.lineStart) + indented + text.substring(lineInfo.lineEnd)
        }

        tab.updateContent(newText)
        onUpdate(TextFieldValue(newText, TextRange(value.selection.start)))
    }

    fun indent(value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val indentStr = "    "
        val sel = value.selection
        val newText = value.text.substring(0, sel.start) + indentStr + value.text.substring(sel.end)
        val newPos = sel.start + indentStr.length
        onUpdate(TextFieldValue(newText, TextRange(newPos)))
    }

    fun outdent(value: TextFieldValue, onUpdate: (TextFieldValue) -> Unit) {
        val text = value.text
        val lineInfo = getLineAtCursor(text, value.selection.start)
        val lineText = lineInfo.lineText
        val removeCount = if (lineText.startsWith("\t")) 1 else min(lineText.takeWhile { it == ' ' }.length, 4)
        if (removeCount > 0) {
            val newText = text.substring(0, lineInfo.lineStart) + lineText.substring(removeCount) + text.substring(lineInfo.lineEnd)
            val newPos = (value.selection.start - removeCount).coerceAtLeast(lineInfo.lineStart)
            onUpdate(TextFieldValue(newText, TextRange(newPos)))
        }
    }

    fun runFile(context: Context, tab: EditorTab, onShowResult: (String, String) -> Unit) {
        val file = tab.file
        val title = "Run Configuration: ${file.name}"
        val ext = file.extension.lowercase()
        val resultText = "No execution runtime is currently configured for '.${ext.ifEmpty { "plain" }}' files.\n\n" +
                "Language execution environments, SDK toolchains, and runners are planned for Milestone 3.\n\n" +
                "File: ${file.absolutePath}\n" +
                "Size: ${file.length()} bytes"
        onShowResult(title, resultText)
    }

    fun debugFile(context: Context, tab: EditorTab, onShowResult: (String, String) -> Unit) {
        val file = tab.file
        val title = "Debug Configuration: ${file.name}"
        val ext = file.extension.lowercase()
        val resultText = "No debugger runtime is currently configured for '.${ext.ifEmpty { "plain" }}' files.\n\n" +
                "DAP (Debug Adapter Protocol) and debugger runners are planned for Milestone 3.\n\n" +
                "File: ${file.absolutePath}"
        onShowResult(title, resultText)
    }

    fun gitDiff(context: Context, tab: EditorTab, onShowResult: (String, String) -> Unit) {
        val gitService = GitService.getInstance()
        val projMgr = WorkspaceManager.getInstance()
        val proj = projMgr.currentProject
        val gitStatus = gitService.inspectWorkspace(proj)

        if (!gitStatus.isGitRepo) {
            Toast.makeText(context, "Active workspace is not a Git repository", Toast.LENGTH_LONG).show()
            return
        }

        val diffText = if (tab.isModified) {
            val origLines = tab.originalContent.lines()
            val curLines = tab.content.lines()
            val diffBuilder = StringBuilder()
            diffBuilder.append("--- a/${tab.fileName} (Disk)\n")
            diffBuilder.append("+++ b/${tab.fileName} (Buffer)\n")
            val maxLines = max(origLines.size, curLines.size)
            var changesFound = 0
            for (i in 0 until maxLines) {
                val orig = origLines.getOrNull(i)
                val cur = curLines.getOrNull(i)
                if (orig != cur) {
                    changesFound++
                    diffBuilder.append("@@ line ${i + 1} @@\n")
                    if (orig != null) diffBuilder.append("- $orig\n")
                    if (cur != null) diffBuilder.append("+ $cur\n")
                }
                if (changesFound >= 100) {
                    diffBuilder.append("... [diff truncated after 100 changes]\n")
                    break
                }
            }
            diffBuilder.toString()
        } else {
            "Clean working tree: No uncommitted buffer changes in '${tab.fileName}'."
        }
        onShowResult("Git Diff - ${tab.fileName} [${gitStatus.currentBranch}]", diffText)
    }

    fun gitBlame(context: Context, tab: EditorTab, onShowResult: (String, String) -> Unit) {
        val gitService = GitService.getInstance()
        val proj = WorkspaceManager.getInstance().currentProject
        val gitStatus = gitService.inspectWorkspace(proj)

        if (!gitStatus.isGitRepo) {
            Toast.makeText(context, "Active workspace is not a Git repository", Toast.LENGTH_LONG).show()
            return
        }

        val text = "Git Blame analysis requires JGit integration (planned for Milestone 3).\n\n" +
                "Repository: ${proj?.name ?: "Unknown"}\n" +
                "Active Branch: ${gitStatus.currentBranch}\n" +
                "Target File: ${tab.fileName}"
        onShowResult("Git Blame - ${tab.fileName}", text)
    }

    fun gitHistory(context: Context, tab: EditorTab, onShowResult: (String, String) -> Unit) {
        val gitService = GitService.getInstance()
        val proj = WorkspaceManager.getInstance().currentProject
        val gitStatus = gitService.inspectWorkspace(proj)

        if (!gitStatus.isGitRepo) {
            Toast.makeText(context, "Active workspace is not a Git repository", Toast.LENGTH_LONG).show()
            return
        }

        val text = "Git commit history requires JGit integration (planned for Milestone 3).\n\n" +
                "Repository: ${proj?.name ?: "Unknown"}\n" +
                "Active Branch: ${gitStatus.currentBranch}\n" +
                "Target File: ${tab.fileName}"
        onShowResult("Git History - ${tab.fileName}", text)
    }

    private fun insertTextAtSelection(value: TextFieldValue, textToInsert: String, onUpdate: (TextFieldValue) -> Unit) {
        val currentText = value.text
        val sel = value.selection
        val start = min(sel.start, sel.end)
        val end = max(sel.start, sel.end)

        val newText = currentText.substring(0, start) + textToInsert + currentText.substring(end)
        val newPos = start + textToInsert.length
        onUpdate(TextFieldValue(newText, TextRange(newPos)))
    }

    private fun getLineAtCursor(text: String, cursorPos: Int): LineInfo {
        val pos = cursorPos.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (pos - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', pos).let { if (it < 0) text.length else it }
        val lineText = text.substring(lineStart, lineEnd)
        return LineInfo(lineStart, lineEnd, lineText)
    }

    private fun getSymbolAtCursor(text: String, cursorPos: Int): String {
        if (text.isEmpty()) return ""
        val pos = cursorPos.coerceIn(0, text.length - 1)
        var start = pos
        var end = pos

        while (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] == '_')) {
            start--
        }
        while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_')) {
            end++
        }
        return if (start < end) text.substring(start, end) else ""
    }

    private data class LineInfo(val lineStart: Int, val lineEnd: Int, val lineText: String)
}
