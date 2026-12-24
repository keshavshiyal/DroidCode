package com.droidcode.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

enum class FileViewerType {
    TEXT,
    IMAGE,
    VIDEO,
    PDF,
    UNSUPPORTED
}

class EditorTab(
    val filePath: String,
    val fileName: String,
    initialContent: String?,
    languageId: String? = null,
    initialViewerType: FileViewerType = detectViewerType(File(filePath))
) {
    val id: String = filePath

    var viewerType: FileViewerType by mutableStateOf(initialViewerType)

    var content: String by mutableStateOf(initialContent ?: "")
        private set

    var isReadOnly: Boolean by mutableStateOf(false)
    var isReadError: Boolean by mutableStateOf(false)
    var readErrorMessage: String? by mutableStateOf(null)
    var hasDecodingWarning: Boolean by mutableStateOf(false)

    var contentVersion: Long by mutableLongStateOf(0L)
        private set

    /**
     * Tracks only external mutations (reload, format, undo/redo, JSON tools, etc.)
     * so CodeEditorView never resets its active typing buffer due to its own debounced echo.
     */
    var externalContentVersion: Long by mutableLongStateOf(0L)
        private set

    private var _lineStartOffsets: IntArray? = null
    val lineStartOffsets: IntArray
        get() {
            var offsets = _lineStartOffsets
            if (offsets == null) {
                offsets = computeLineStartOffsets(content)
                _lineStartOffsets = offsets
            }
            return offsets
        }

    fun forceOpenAsText(rawText: String) {
        this.content = rawText
        this.originalContent = rawText
        this._lineStartOffsets = null
        this.viewerType = FileViewerType.TEXT
        this.contentVersion++
        this.externalContentVersion++
        this.isModified = false
        calculateLineColumn()
    }

    var originalContent: String = content
        private set

    var isModified: Boolean by mutableStateOf(false)
        private set

    var cursorPosition: Int by mutableIntStateOf(0)

    var line: Int by mutableIntStateOf(1)
        private set

    var column: Int by mutableIntStateOf(1)
        private set

    var languageId: String by mutableStateOf(languageId ?: detectLanguage(fileName))

    var encoding: String by mutableStateOf("UTF-8")

    var hasBom: Boolean by mutableStateOf(false)

    var lineEnding: String by mutableStateOf(if (initialContent?.contains("\r\n") == true) "CRLF" else "LF")

    var selectionStart: Int by mutableIntStateOf(0)
    var selectionEnd: Int by mutableIntStateOf(0)

    var scrollX: Int = 0
    var scrollY: Int = 0

    var findQuery: String by mutableStateOf("")
    var replaceQuery: String by mutableStateOf("")
    var showFindBar: Boolean by mutableStateOf(false)
    var showReplaceBar: Boolean by mutableStateOf(false)
    var currentMatchIndex: Int by mutableIntStateOf(0)

    val foldedLines = mutableStateListOf<Int>()

    fun getContentWithLineEndings(): String {
        val isCrlf = lineEnding.equals("CRLF", ignoreCase = true)
        val src = content
        val sb = StringBuilder(src.length + 16)
        var i = 0
        while (i < src.length) {
            val c = src[i]
            if (c == '\r') {
                if (i + 1 < src.length && src[i + 1] == '\n') {
                    i++
                }
                sb.append(if (isCrlf) "\r\n" else "\n")
            } else if (c == '\n') {
                sb.append(if (isCrlf) "\r\n" else "\n")
            } else {
                sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    data class SelectionRequest(val start: Int, val end: Int, val requestVersion: Long)

    var pendingSelectionRequest: SelectionRequest? by mutableStateOf(null)
        private set
    private var selectionRequestCounter: Long = 0L

    fun requestSelection(start: Int, end: Int) {
        val maxLen = content.length
        val clampedStart = start.coerceIn(0, maxLen)
        val clampedEnd = end.coerceIn(0, maxLen)
        updateSelection(clampedStart, clampedEnd)
        pendingSelectionRequest = SelectionRequest(clampedStart, clampedEnd, ++selectionRequestCounter)
    }

    fun updateSelection(start: Int, end: Int) {
        val maxLen = content.length
        this.selectionStart = start.coerceIn(0, maxLen)
        this.selectionEnd = end.coerceIn(0, maxLen)
        this.cursorPosition = this.selectionEnd
        calculateLineColumn()
    }

    /**
     * Updates content from either an external mutation (default) or the active editor view itself.
     * Passing [fromEditorView] = true suppresses unnecessary full buffer resets in CodeEditorView.
     */
    fun updateContent(newContent: String, fromEditorView: Boolean = false) {
        if (this.content == newContent) return
        this.content = newContent
        this._lineStartOffsets = null
        this.contentVersion++
        if (!fromEditorView) {
            this.externalContentVersion++
        }
        this.isModified = (this.content != this.originalContent)
        calculateLineColumn()
    }

    fun markSaved() {
        this.originalContent = this.content
        this.isModified = false
    }

    fun updateCursor(position: Int) {
        this.cursorPosition = position.coerceIn(0, content.length)
        calculateLineColumn()
    }

    fun updateCursor(targetLine: Int, targetColumn: Int) {
        this.line = targetLine
        this.column = targetColumn
        val lineIdx = (targetLine - 1).coerceIn(0, (lineStartOffsets.size - 1).coerceAtLeast(0))
        val lineStart = lineStartOffsets.getOrElse(lineIdx) { 0 }
        this.cursorPosition = (lineStart + (targetColumn - 1).coerceAtLeast(0)).coerceIn(0, content.length.coerceAtLeast(0))
    }

    val file: File
        get() = File(filePath)

    val extension: String
        get() = file.extension

    private fun calculateLineColumn() {
        val pos = cursorPosition.coerceIn(0, content.length)
        val offsets = lineStartOffsets
        var low = 0
        var high = offsets.size - 1
        var lineIdx = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (offsets[mid] <= pos) {
                lineIdx = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        this.line = lineIdx + 1
        this.column = pos - offsets[lineIdx] + 1
    }

    private fun computeLineStartOffsets(text: String): IntArray {
        val starts = mutableListOf<Int>()
        starts.add(0)
        for (i in 0 until text.length) {
            if (text[i] == '\n') {
                starts.add(i + 1)
            }
        }
        return starts.toIntArray()
    }

    companion object {
        fun detectViewerType(file: File): FileViewerType {
            if (!file.exists()) return FileViewerType.UNSUPPORTED
            val ext = file.extension.lowercase()

            if (ext in listOf("png", "jpg", "jpeg", "gif", "webp", "svg", "bmp", "ico", "avif", "heic", "heif", "tif", "tiff")) {
                return FileViewerType.IMAGE
            }
            if (ext in listOf("mp4", "mkv", "avi", "webm", "mov", "3gp")) {
                return FileViewerType.VIDEO
            }
            if (ext == "pdf") {
                return FileViewerType.PDF
            }
            if (ext in listOf(
                    "zip", "apk", "exe", "bin", "db", "so", "aab", "class", "pyc", "dex", "tar", "gz",
                    "7z", "rar", "aar", "jar", "iso", "dmg", "sqlite", "sqlite3", "doc", "docx", "xls",
                    "xlsx", "ppt", "pptx", "ttf", "otf", "woff", "woff2", "eot", "mp3", "wav", "aac",
                    "flac", "ogg", "m4a"
                )
            ) {
                return FileViewerType.UNSUPPORTED
            }

            return try {
                val bytes = file.inputStream().use { stream ->
                    val buf = ByteArray(1024)
                    val read = stream.read(buf, 0, 1024)
                    if (read <= 0) ByteArray(0) else buf.copyOf(read)
                }
                // Recognize UTF-16LE / UTF-16BE / UTF-8 BOMs before null-byte binary detection
                val hasUtf16Bom = bytes.size >= 2 && (
                    ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xFE) ||
                    ((bytes[0].toInt() and 0xFF) == 0xFE && (bytes[1].toInt() and 0xFF) == 0xFF)
                )
                val hasUtf8Bom = bytes.size >= 3 &&
                    (bytes[0].toInt() and 0xFF) == 0xEF &&
                    (bytes[1].toInt() and 0xFF) == 0xBB &&
                    (bytes[2].toInt() and 0xFF) == 0xBF
                if (hasUtf16Bom || hasUtf8Bom) {
                    FileViewerType.TEXT
                } else if (bytes.contains(0.toByte())) {
                    FileViewerType.UNSUPPORTED
                } else {
                    FileViewerType.TEXT
                }
            } catch (e: Exception) {
                FileViewerType.UNSUPPORTED
            }
        }

        fun detectLanguage(name: String?): String {
            if (name == null) return "text"
            val lower = name.lowercase()
            return when {
                lower.endsWith(".html") || lower.endsWith(".htm") -> "html"
                lower.endsWith(".css") -> "css"
                lower.endsWith(".js") || lower.endsWith(".jsx") -> "javascript"
                lower.endsWith(".ts") || lower.endsWith(".tsx") -> "typescript"
                lower.endsWith(".json") -> "json"
                lower.endsWith(".sql") -> "sql"
                lower.endsWith(".py") -> "python"
                lower.endsWith(".java") -> "java"
                lower.endsWith(".kt") || lower.endsWith(".kts") -> "kotlin"
                lower.endsWith(".md") -> "markdown"
                lower.endsWith(".xml") -> "xml"
                lower.endsWith(".sh") || lower.endsWith(".bash") -> "shell"
                lower.endsWith(".properties") || lower.endsWith(".gradle") || lower.endsWith(".toml") -> "config"
                else -> "text"
            }
        }
    }
}
