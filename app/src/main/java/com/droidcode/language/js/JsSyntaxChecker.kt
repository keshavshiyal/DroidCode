package com.droidcode.language.js

enum class DiagnosticSeverity {
    ERROR, WARNING, INFO
}

data class JsDiagnostic(
    val line: Int,
    val column: Int,
    val message: String,
    val severity: DiagnosticSeverity = DiagnosticSeverity.ERROR
)

object JsSyntaxChecker {

    private data class BracketLocation(
        val char: Char,
        val line: Int,
        val col: Int,
        val resumesTemplate: Boolean = false
    )

    private val REGEX_PRECEDING_CHARS = setOf('(', '[', '{', ',', ';', '=', ':', '?', '!', '&', '|', '~', '^', '+', '-', '*', '%')

    /**
     * Performs lightweight, high-performance static syntax analysis on JavaScript/TypeScript code.
     * Supports CRLF normalization, template literal `${...}` expressions, and regex literals.
     */
    fun checkSyntax(code: String): List<JsDiagnostic> {
        if (code.isBlank()) return emptyList()

        val diagnostics = ArrayList<JsDiagnostic>()
        val lines = code.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        val bracketStack = ArrayDeque<BracketLocation>()

        var inBlockComment = false
        var inTemplateLiteral = false
        var templateStartLine = 0
        var templateStartCol = 0

        for (lineIdx in lines.indices) {
            val line = lines[lineIdx]
            val lineNum = lineIdx + 1
            var col = 0
            val len = line.length
            var lastSignificantChar: Char = '\n'

            while (col < len) {
                if (inBlockComment) {
                    val endComment = line.indexOf("*/", col)
                    if (endComment != -1) {
                        inBlockComment = false
                        col = endComment + 2
                    } else {
                        break
                    }
                    continue
                }

                if (inTemplateLiteral) {
                    val ch = line[col]
                    if (ch == '\\') {
                        col += 2
                        continue
                    }
                    if (ch == '$' && col + 1 < len && line[col + 1] == '{') {
                        // Enter interpolation expression; matching '}' resumes template literal
                        bracketStack.addLast(BracketLocation('{', lineNum, col + 2, resumesTemplate = true))
                        inTemplateLiteral = false
                        lastSignificantChar = '{'
                        col += 2
                        continue
                    }
                    if (ch == '`') {
                        inTemplateLiteral = false
                        lastSignificantChar = '`'
                        col++
                    } else {
                        col++
                    }
                    continue
                }

                val ch = line[col]

                if (ch.isWhitespace()) {
                    col++
                    continue
                }

                // Check line comment //
                if (col < len - 1 && ch == '/' && line[col + 1] == '/') {
                    break
                }

                // Check block comment start /*
                if (col < len - 1 && ch == '/' && line[col + 1] == '*') {
                    inBlockComment = true
                    col += 2
                    continue
                }

                // Basic regex literal detection (/pattern/flags)
                if (ch == '/' && (lastSignificantChar == '\n' || lastSignificantChar in REGEX_PRECEDING_CHARS)) {
                    var rCol = col + 1
                    var inCharClass = false
                    var escaped = false
                    var foundEnd = false
                    while (rCol < len) {
                        val rc = line[rCol]
                        if (escaped) {
                            escaped = false
                        } else if (rc == '\\') {
                            escaped = true
                        } else if (rc == '[') {
                            inCharClass = true
                        } else if (rc == ']') {
                            inCharClass = false
                        } else if (rc == '/' && !inCharClass) {
                            foundEnd = true
                            rCol++
                            while (rCol < len && line[rCol].isLetter()) rCol++
                            break
                        }
                        rCol++
                    }
                    if (foundEnd) {
                        lastSignificantChar = '/'
                        col = rCol
                        continue
                    }
                }

                // String literals '...' and "..."
                if (ch == '"' || ch == '\'') {
                    val quote = ch
                    val startCol = col + 1
                    var escaped = false
                    var closed = false
                    col++
                    while (col < len) {
                        val c = line[col]
                        if (escaped) {
                            escaped = false
                        } else if (c == '\\') {
                            escaped = true
                        } else if (c == quote) {
                            closed = true
                            col++
                            break
                        }
                        col++
                    }
                    if (!closed) {
                        diagnostics.add(
                            JsDiagnostic(
                                line = lineNum,
                                column = startCol,
                                message = "Unclosed string literal",
                                severity = DiagnosticSeverity.ERROR
                            )
                        )
                    }
                    lastSignificantChar = quote
                    continue
                }

                // Template string literal `...`
                if (ch == '`') {
                    inTemplateLiteral = true
                    templateStartLine = lineNum
                    templateStartCol = col + 1
                    lastSignificantChar = '`'
                    col++
                    continue
                }

                // Opening brackets
                if (ch == '(' || ch == '[' || ch == '{') {
                    bracketStack.addLast(BracketLocation(ch, lineNum, col + 1))
                    lastSignificantChar = ch
                    col++
                    continue
                }

                // Closing brackets
                if (ch == ')' || ch == ']' || ch == '}') {
                    if (bracketStack.isEmpty()) {
                        diagnostics.add(
                            JsDiagnostic(
                                line = lineNum,
                                column = col + 1,
                                message = "Unmatched closing bracket '$ch'",
                                severity = DiagnosticSeverity.ERROR
                            )
                        )
                    } else {
                        val top = bracketStack.removeLast()
                        val expected = when (top.char) {
                            '(' -> ')'
                            '[' -> ']'
                            '{' -> '}'
                            else -> ' '
                        }
                        if (ch != expected) {
                            diagnostics.add(
                                JsDiagnostic(
                                    line = lineNum,
                                    column = col + 1,
                                    message = "Mismatched closing bracket: found '$ch' but expected '$expected' (opened at line ${top.line}, col ${top.col})",
                                    severity = DiagnosticSeverity.ERROR
                                )
                            )
                        } else if (top.resumesTemplate) {
                            inTemplateLiteral = true
                            col++
                            continue
                        }
                    }
                    lastSignificantChar = ch
                    col++
                    continue
                }

                // Check common operator syntax anomalies (e.g. triple plus '+++')
                if (col < len - 2 && ch == '+' && line[col + 1] == '+' && line[col + 2] == '+') {
                    diagnostics.add(
                        JsDiagnostic(
                            line = lineNum,
                            column = col + 1,
                            message = "Invalid sequence '+++'",
                            severity = DiagnosticSeverity.WARNING
                        )
                    )
                }

                lastSignificantChar = ch
                col++
            }
        }

        if (inTemplateLiteral) {
            diagnostics.add(
                JsDiagnostic(
                    line = templateStartLine,
                    column = templateStartCol,
                    message = "Unclosed template literal '`' reaching end of file",
                    severity = DiagnosticSeverity.ERROR
                )
            )
        }

        while (bracketStack.isNotEmpty()) {
            val unclosed = bracketStack.removeLast()
            diagnostics.add(
                JsDiagnostic(
                    line = unclosed.line,
                    column = unclosed.col,
                    message = "Unclosed opening bracket '${unclosed.char}'",
                    severity = DiagnosticSeverity.ERROR
                )
            )
        }

        return diagnostics.sortedWith(compareBy({ it.line }, { it.column }))
    }
}
