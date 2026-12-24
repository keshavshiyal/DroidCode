package com.droidcode.database.sqlite

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.droidcode.database.DatabaseProvider
import java.io.File

data class SqliteColumnInfo(
    val cid: Int,
    val name: String,
    val type: String,
    val notNull: Boolean,
    val defaultValue: String?,
    val isPrimaryKey: Boolean
)

data class SqliteTableInfo(
    val name: String,
    val type: String, // "table" or "view"
    val rowCount: Long = 0L,
    val columns: List<SqliteColumnInfo> = emptyList()
)

data class SqliteQueryResult(
    val columns: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
    val rowsAffected: Int = 0,
    val executionTimeMs: Long = 0L,
    val error: String? = null
)

class SqliteDatabaseProvider(
    val dbFile: File,
    private var readOnly: Boolean = true
) : DatabaseProvider {

    private var database: SQLiteDatabase? = null
    var openError: String? = null
        private set

    init {
        open()
    }

    val isReadOnlyMode: Boolean
        get() = readOnly

    private fun open() {
        try {
            if (database == null || !database!!.isOpen) {
                if (!dbFile.exists()) {
                    openError = "Database file does not exist: ${dbFile.name}"
                    return
                }
                val flags = if (readOnly) {
                    SQLiteDatabase.OPEN_READONLY
                } else {
                    SQLiteDatabase.OPEN_READWRITE
                }
                database = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, flags)
                openError = null
            }
        } catch (e: Exception) {
            openError = e.message ?: "Failed to open SQLite database"
            database = null
        }
    }

    fun setReadOnlyMode(newReadOnly: Boolean): Boolean {
        if (this.readOnly == newReadOnly && database?.isOpen == true) return true
        close()
        this.readOnly = newReadOnly
        open()
        return openError == null && database?.isOpen == true
    }

    override fun getProviderId(): String = "sqlite"

    override fun getDisplayName(): String = "SQLite (${dbFile.name})"

    override fun isConnected(): Boolean = database?.isOpen == true

    override fun executeQuery(sql: String): String {
        val result = execute(sql)
        if (result.error != null) {
            throw Exception(result.error)
        }
        val sb = StringBuilder()
        sb.append(result.columns.joinToString(" | ")).append("\n")
        sb.append("-".repeat(40)).append("\n")
        for (row in result.rows.take(50)) {
            sb.append(row.joinToString(" | ")).append("\n")
        }
        sb.append("\n(${result.rows.size} rows returned in ${result.executionTimeMs}ms)")
        return sb.toString()
    }

    /**
     * Executes SQL safely, routing CTE/SELECT/VALUES/read-PRAGMAs through rawQuery
     * and reporting real affected row counts for DML statements.
     */
    fun execute(sql: String): SqliteQueryResult {
        val trimmed = sql.trim()
        if (trimmed.isEmpty()) {
            return SqliteQueryResult(error = "Empty query")
        }

        val startTime = System.currentTimeMillis()
        val db = database ?: return SqliteQueryResult(error = openError ?: "Database not connected")

        val normalized = stripLeadingSqlComments(trimmed)
        val upperPrefix = normalized.take(24).uppercase()
        val isReadPragma = upperPrefix.startsWith("PRAGMA") && !normalized.contains('=')
        val isSelect = upperPrefix.startsWith("SELECT") ||
            upperPrefix.startsWith("WITH") ||
            upperPrefix.startsWith("VALUES") ||
            upperPrefix.startsWith("EXPLAIN") ||
            isReadPragma

        if (!isSelect && readOnly) {
            return SqliteQueryResult(
                executionTimeMs = System.currentTimeMillis() - startTime,
                error = "Database is open in Read-Only mode. Enable Write Mode to run DDL/DML statements."
            )
        }

        return try {
            if (isSelect) {
                var cursor: Cursor? = null
                try {
                    cursor = db.rawQuery(trimmed, null)
                    val cols = cursor.columnNames.toList()
                    val rows = ArrayList<List<String>>()

                    while (cursor.moveToNext() && rows.size < 500) {
                        val row = ArrayList<String>(cols.size)
                        for (i in cols.indices) {
                            if (cursor.isNull(i)) {
                                row.add("NULL")
                            } else {
                                val str = try {
                                    cursor.getString(i)
                                } catch (e: Exception) {
                                    "[BLOB]"
                                }
                                row.add(str ?: "NULL")
                            }
                        }
                        rows.add(row)
                    }

                    val timeMs = System.currentTimeMillis() - startTime
                    SqliteQueryResult(
                        columns = cols,
                        rows = rows,
                        executionTimeMs = timeMs
                    )
                } finally {
                    cursor?.close()
                }
            } else {
                db.execSQL(trimmed)
                var affected = 0
                var changesCursor: Cursor? = null
                try {
                    changesCursor = db.rawQuery("SELECT changes()", null)
                    if (changesCursor.moveToFirst()) {
                        affected = changesCursor.getInt(0)
                    }
                } catch (_: Exception) {
                    // Ignore if changes() unsupported
                } finally {
                    changesCursor?.close()
                }
                val timeMs = System.currentTimeMillis() - startTime
                SqliteQueryResult(
                    rowsAffected = affected,
                    executionTimeMs = timeMs
                )
            }
        } catch (e: Exception) {
            SqliteQueryResult(
                executionTimeMs = System.currentTimeMillis() - startTime,
                error = e.message ?: "Execution error"
            )
        }
    }

    /**
     * Retrieves all tables, views, and schemas using properly escaped SQL identifiers.
     */
    fun getTables(): List<SqliteTableInfo> {
        val db = database ?: return emptyList()
        val tables = ArrayList<SqliteTableInfo>()

        var cursor: Cursor? = null
        try {
            cursor = db.rawQuery(
                "SELECT name, type FROM sqlite_master WHERE type IN ('table', 'view') AND name NOT LIKE 'sqlite_%' ORDER BY name",
                null
            )
            while (cursor.moveToNext()) {
                val tableName = cursor.getString(0)
                val type = cursor.getString(1)
                val quoted = quoteIdentifier(tableName)

                var count = 0L
                var countCursor: Cursor? = null
                try {
                    countCursor = db.rawQuery("SELECT count(*) FROM $quoted", null)
                    if (countCursor.moveToFirst()) {
                        count = countCursor.getLong(0)
                    }
                } catch (_: Exception) {
                    // Ignore count errors on complex views
                } finally {
                    countCursor?.close()
                }

                val columns = getTableColumns(tableName)
                tables.add(SqliteTableInfo(tableName, type, count, columns))
            }
        } catch (_: Exception) {
            // Ignore schema errors
        } finally {
            cursor?.close()
        }

        return tables
    }

    fun getTableColumns(tableName: String): List<SqliteColumnInfo> {
        val db = database ?: return emptyList()
        val columns = ArrayList<SqliteColumnInfo>()
        var cursor: Cursor? = null
        try {
            val quoted = quoteIdentifier(tableName)
            cursor = db.rawQuery("PRAGMA table_info($quoted)", null)
            while (cursor.moveToNext()) {
                val cid = cursor.getInt(0)
                val name = cursor.getString(1)
                val type = cursor.getString(2)
                val notNull = cursor.getInt(3) == 1
                val dflt = cursor.getString(4)
                val pk = cursor.getInt(5) == 1
                columns.add(SqliteColumnInfo(cid, name, type, notNull, dflt, pk))
            }
        } catch (_: Exception) {
            // Ignore
        } finally {
            cursor?.close()
        }
        return columns
    }

    fun close() {
        try {
            if (database?.isOpen == true) {
                database?.close()
            }
        } catch (_: Exception) {
            // Ignore
        }
        database = null
    }

    companion object {
        /**
         * Safely quotes a SQLite identifier by doubling embedded double quotes.
         */
        @JvmStatic
        fun quoteIdentifier(identifier: String): String {
            return "\"" + identifier.replace("\"", "\"\"") + "\""
        }

        /**
         * Returns true if the SQL statement appears destructive or schema/attachment-modifying.
         */
        @JvmStatic
        fun isDestructiveSql(sql: String): Boolean {
            val cleaned = stripLeadingSqlComments(sql).uppercase()
            val keywords = listOf("DROP ", "DELETE ", "ALTER ", "ATTACH ", "DETACH ", "VACUUM", "REINDEX", "TRUNCATE ")
            return keywords.any { cleaned.startsWith(it) || cleaned.contains(";$it") || cleaned.contains("; $it") }
        }

        /**
         * Neutralizes spreadsheet CSV formula injection and escapes quotes per RFC 4180.
         */
        @JvmStatic
        fun escapeCsvCell(value: String): String {
            val neutralized = if (value.isNotEmpty() && value[0] in listOf('=', '+', '-', '@', '\t', '\r')) {
                "'$value"
            } else {
                value
            }
            return "\"" + neutralized.replace("\"", "\"\"") + "\""
        }

        internal fun stripLeadingSqlComments(sql: String): String {
            var idx = 0
            val len = sql.length
            while (idx < len) {
                while (idx < len && sql[idx].isWhitespace()) idx++
                if (idx + 1 < len && sql[idx] == '-' && sql[idx + 1] == '-') {
                    val nl = sql.indexOf('\n', idx + 2)
                    idx = if (nl == -1) len else nl + 1
                } else if (idx + 1 < len && sql[idx] == '/' && sql[idx + 1] == '*') {
                    val close = sql.indexOf("*/", idx + 2)
                    idx = if (close == -1) len else close + 2
                } else {
                    break
                }
            }
            return sql.substring(idx)
        }
    }
}
