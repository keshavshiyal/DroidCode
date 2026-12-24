package com.droidcode.language.json

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

enum class JsonNodeType {
    OBJECT, ARRAY, STRING, NUMBER, BOOLEAN, NULL
}

data class JsonTreeNode(
    val key: String?,
    val value: Any?,
    val type: JsonNodeType,
    val children: List<JsonTreeNode> = emptyList(),
    val summary: String = ""
)

data class JsonValidationResult(
    val isValid: Boolean,
    val errorMessage: String? = null,
    val line: Int = 1,
    val column: Int = 1
)

object JsonToolHelper {

    private const val MAX_TREE_DEPTH = 64

    /**
     * Formats JSON text with standard indentation (defaults to 2 spaces).
     * Rejects unexpected trailing characters after the root value.
     */
    fun formatJson(content: String, indentSpaces: Int = 2): Result<String> {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return Result.success("")

        return try {
            val tokener = JSONTokener(trimmed)
            val nextVal = tokener.nextValue()
            ensureNoTrailingContent(tokener)
            val formatted = when (nextVal) {
                is JSONObject -> nextVal.toString(indentSpaces)
                is JSONArray -> nextVal.toString(indentSpaces)
                else -> return Result.failure(IllegalArgumentException("Content is not a JSON object or array"))
            }
            Result.success(formatted)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Minifies JSON text by removing insignificant whitespace outside string literals.
     * Rejects unexpected trailing characters after the root value.
     */
    fun minifyJson(content: String): Result<String> {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return Result.success("")

        return try {
            val tokener = JSONTokener(trimmed)
            val nextVal = tokener.nextValue()
            ensureNoTrailingContent(tokener)
            val minified = when (nextVal) {
                is JSONObject -> nextVal.toString()
                is JSONArray -> nextVal.toString()
                else -> return Result.failure(IllegalArgumentException("Content is not a JSON object or array"))
            }
            Result.success(minified)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Validates JSON text, reporting syntax errors with accurate line and column numbers.
     */
    fun validateJson(content: String): JsonValidationResult {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) {
            return JsonValidationResult(isValid = true)
        }

        try {
            val tokener = JSONTokener(trimmed)
            val value = tokener.nextValue()
            if (value !is JSONObject && value !is JSONArray) {
                return JsonValidationResult(
                    isValid = false,
                    errorMessage = "Root value must be an object '{ ... }' or array '[ ... ]'",
                    line = 1,
                    column = 1
                )
            }
            if (tokener.more()) {
                val next = tokener.nextClean()
                if (next != 0.toChar()) {
                    val (line, col) = parseLineAndColFromTokener(tokener.toString(), trimmed)
                    return JsonValidationResult(
                        isValid = false,
                        errorMessage = "Unexpected trailing character '$next' after root JSON value",
                        line = line,
                        column = col
                    )
                }
            }
            return JsonValidationResult(isValid = true)
        } catch (e: Exception) {
            val msg = e.message ?: "Invalid JSON syntax"
            val (line, col) = parseLineAndColFromError(msg, content)
            return JsonValidationResult(
                isValid = false,
                errorMessage = msg,
                line = line,
                column = col
            )
        }
    }

    /**
     * Builds an in-memory hierarchical tree representation from JSON text,
     * capped at [MAX_TREE_DEPTH] to prevent StackOverflowError on deeply nested payloads.
     */
    fun buildJsonTree(content: String): Result<JsonTreeNode> {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) {
            return Result.success(JsonTreeNode(key = "root", value = null, type = JsonNodeType.NULL, summary = "empty"))
        }

        return try {
            val tokener = JSONTokener(trimmed)
            val root = tokener.nextValue()
            ensureNoTrailingContent(tokener)
            val treeNode = parseNode(key = "root", value = root, depth = 0)
            Result.success(treeNode)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun ensureNoTrailingContent(tokener: JSONTokener) {
        if (tokener.more()) {
            val next = tokener.nextClean()
            if (next != 0.toChar()) {
                throw IllegalArgumentException("Unexpected trailing character '$next' after root JSON value")
            }
        }
    }

    private fun parseNode(key: String?, value: Any?, depth: Int): JsonTreeNode {
        if (depth >= MAX_TREE_DEPTH) {
            return JsonTreeNode(
                key = key,
                value = null,
                type = JsonNodeType.STRING,
                summary = "[Max nesting depth $MAX_TREE_DEPTH reached]"
            )
        }
        return when (value) {
            null, JSONObject.NULL -> JsonTreeNode(
                key = key,
                value = null,
                type = JsonNodeType.NULL,
                summary = "null"
            )
            is JSONObject -> {
                val keys = value.keys()
                val children = ArrayList<JsonTreeNode>()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = value.opt(k)
                    children.add(parseNode(key = k, value = v, depth = depth + 1))
                }
                JsonTreeNode(
                    key = key,
                    value = value,
                    type = JsonNodeType.OBJECT,
                    children = children,
                    summary = "{ ${children.size} properties }"
                )
            }
            is JSONArray -> {
                val children = ArrayList<JsonTreeNode>()
                for (i in 0 until value.length()) {
                    val item = value.opt(i)
                    children.add(parseNode(key = "[$i]", value = item, depth = depth + 1))
                }
                JsonTreeNode(
                    key = key,
                    value = value,
                    type = JsonNodeType.ARRAY,
                    children = children,
                    summary = "[ ${children.size} items ]"
                )
            }
            is String -> JsonTreeNode(
                key = key,
                value = value,
                type = JsonNodeType.STRING,
                summary = "\"$value\""
            )
            is Number -> JsonTreeNode(
                key = key,
                value = value,
                type = JsonNodeType.NUMBER,
                summary = value.toString()
            )
            is Boolean -> JsonTreeNode(
                key = key,
                value = value,
                type = JsonNodeType.BOOLEAN,
                summary = value.toString()
            )
            else -> JsonTreeNode(
                key = key,
                value = value.toString(),
                type = JsonNodeType.STRING,
                summary = value.toString()
            )
        }
    }

    private fun parseLineAndColFromTokener(tokenerDesc: String, content: String): Pair<Int, Int> {
        val lineColMatch = Regex("character (\\d+) line (\\d+)").find(tokenerDesc)
        if (lineColMatch != null) {
            val col = lineColMatch.groupValues[1].toIntOrNull() ?: 1
            val line = lineColMatch.groupValues[2].toIntOrNull() ?: 1
            return Pair(line.coerceAtLeast(1), col.coerceAtLeast(1))
        }
        return parseLineAndColFromError(tokenerDesc, content)
    }

    private fun parseLineAndColFromError(errorMsg: String, content: String): Pair<Int, Int> {
        val charMatch = Regex("at (?:character )?(\\d+)").find(errorMsg)
        if (charMatch != null) {
            val charIdx = (charMatch.groupValues[1].toIntOrNull() ?: 0).coerceIn(0, content.length)
            val prefix = content.take(charIdx)
            val lines = prefix.split("\n")
            val line = lines.size
            val col = lines.last().length + 1
            return Pair(line, col)
        }
        return Pair(1, 1)
    }
}
