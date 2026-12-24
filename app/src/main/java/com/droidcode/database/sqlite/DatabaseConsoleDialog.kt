package com.droidcode.database.sqlite

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatabaseConsoleDialog(
    dbFile: File,
    onDismissRequest: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var provider by remember(dbFile) { mutableStateOf<SqliteDatabaseProvider?>(null) }
    var openError by remember(dbFile) { mutableStateOf<String?>(null) }
    var isReadOnly by remember(dbFile) { mutableStateOf(true) }
    var tables by remember { mutableStateOf<List<SqliteTableInfo>>(emptyList()) }
    var selectedTable by remember { mutableStateOf<SqliteTableInfo?>(null) }
    var queryText by remember { mutableStateOf("SELECT * FROM ") }
    var queryResult by remember { mutableStateOf<SqliteQueryResult?>(null) }
    var isRunningQuery by remember { mutableStateOf(false) }
    var pendingDestructiveSql by remember { mutableStateOf<String?>(null) }

    val refreshTables: () -> Unit = {
        val activeProvider = provider
        if (activeProvider != null) {
            scope.launch {
                val loaded = withContext(Dispatchers.IO) { activeProvider.getTables() }
                tables = loaded
                if (selectedTable == null && loaded.isNotEmpty()) {
                    val first = loaded.first()
                    selectedTable = first
                    queryText = "SELECT * FROM ${SqliteDatabaseProvider.quoteIdentifier(first.name)} LIMIT 50;"
                }
            }
        }
    }

    LaunchedEffect(dbFile) {
        val created = withContext(Dispatchers.IO) { SqliteDatabaseProvider(dbFile, readOnly = true) }
        provider = created
        openError = created.openError
        if (created.isConnected) {
            val loaded = withContext(Dispatchers.IO) { created.getTables() }
            tables = loaded
            if (loaded.isNotEmpty()) {
                val first = loaded.first()
                selectedTable = first
                queryText = "SELECT * FROM ${SqliteDatabaseProvider.quoteIdentifier(first.name)} LIMIT 50;"
            }
        }
    }

    DisposableEffect(provider) {
        val activeProvider = provider
        onDispose {
            activeProvider?.close()
        }
    }

    val executeSqlImmediate: (String) -> Unit = { sql ->
        val activeProvider = provider
        if (activeProvider != null) {
            isRunningQuery = true
            scope.launch {
                try {
                    val res = withContext(Dispatchers.IO) { activeProvider.execute(sql) }
                    queryResult = res
                } finally {
                    isRunningQuery = false
                }
            }
        }
    }

    val runQuery: (String) -> Unit = { sql ->
        if (!isReadOnly && SqliteDatabaseProvider.isDestructiveSql(sql)) {
            pendingDestructiveSql = sql
        } else {
            executeSqlImmediate(sql)
        }
    }

    if (pendingDestructiveSql != null) {
        val sqlToConfirm = pendingDestructiveSql!!
        AlertDialog(
            onDismissRequest = { pendingDestructiveSql = null },
            title = { Text("Confirm Destructive SQL") },
            text = { Text("This statement may modify or delete data/schema:\n\n$sqlToConfirm\n\nContinue?") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDestructiveSql = null
                        executeSqlImmediate(sqlToConfirm)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Execute") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDestructiveSql = null }) { Text("Cancel") }
            }
        )
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.background,
            tonalElevation = 6.dp
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top App Bar
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    tonalElevation = 2.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Storage,
                            contentDescription = "SQLite Console",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "SQLite Database Console",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${dbFile.name} (${tables.size} tables) • ${if (isReadOnly) "Read-Only" else "Read/Write"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        FilterChip(
                            selected = !isReadOnly,
                            onClick = {
                                val targetReadOnly = !isReadOnly
                                val activeProvider = provider
                                if (activeProvider != null) {
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            activeProvider.setReadOnlyMode(targetReadOnly)
                                        }
                                        if (ok) {
                                            isReadOnly = targetReadOnly
                                            openError = null
                                        } else {
                                            openError = activeProvider.openError
                                        }
                                    }
                                }
                            },
                            label = { Text(if (isReadOnly) "RO" else "RW", fontSize = 11.sp) }
                        )

                        IconButton(onClick = { refreshTables() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh Tables")
                        }

                        IconButton(onClick = onDismissRequest) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                    }
                }

                if (openError != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Database error: $openError",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                // Table Selector Chips
                if (tables.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        for (tbl in tables) {
                            val quoted = SqliteDatabaseProvider.quoteIdentifier(tbl.name)
                            FilterChip(
                                selected = selectedTable?.name == tbl.name,
                                onClick = {
                                    selectedTable = tbl
                                    queryText = "SELECT * FROM $quoted LIMIT 50;"
                                    runQuery(queryText)
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.TableChart,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = {
                                    Text("${tbl.name} (${tbl.rowCount})", fontSize = 12.sp)
                                }
                            )
                        }
                    }
                    HorizontalDivider()
                }

                // SQL Query Box
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    OutlinedTextField(
                        value = queryText,
                        onValueChange = { queryText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(84.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        placeholder = { Text("SELECT * FROM ...", fontSize = 12.sp) },
                        maxLines = 4
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            selectedTable?.let { tbl ->
                                val quoted = SqliteDatabaseProvider.quoteIdentifier(tbl.name)
                                SuggestionChip(
                                    onClick = {
                                        queryText = "SELECT * FROM $quoted LIMIT 50;"
                                        runQuery(queryText)
                                    },
                                    label = { Text("SELECT *", fontSize = 11.sp) }
                                )
                                SuggestionChip(
                                    onClick = {
                                        queryText = "SELECT count(*) FROM $quoted;"
                                        runQuery(queryText)
                                    },
                                    label = { Text("COUNT(*)", fontSize = 11.sp) }
                                )
                                SuggestionChip(
                                    onClick = {
                                        queryText = "PRAGMA table_info($quoted);"
                                        runQuery(queryText)
                                    },
                                    label = { Text("SCHEMA", fontSize = 11.sp) }
                                )
                            }
                        }

                        Button(
                            onClick = { runQuery(queryText) },
                            enabled = !isRunningQuery && queryText.isNotBlank() && provider?.isConnected == true,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Run", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Run", fontSize = 13.sp)
                        }
                    }
                }

                HorizontalDivider()

                // Query Execution Status / Error
                val result = queryResult
                if (result != null) {
                    Surface(
                        color = if (result.error != null) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val statusText = when {
                                result.error != null -> "Error: ${result.error}"
                                result.columns.isNotEmpty() -> "${result.rows.size} rows returned in ${result.executionTimeMs}ms"
                                else -> "${result.rowsAffected} row(s) affected in ${result.executionTimeMs}ms"
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (result.error != null) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )

                            if (result.rows.isNotEmpty()) {
                                TextButton(
                                    onClick = {
                                        val csv = buildString {
                                            append(result.columns.joinToString(",") { SqliteDatabaseProvider.escapeCsvCell(it) }).append("\n")
                                            for (row in result.rows) {
                                                append(row.joinToString(",") { SqliteDatabaseProvider.escapeCsvCell(it) }).append("\n")
                                            }
                                        }
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("CSV Results", csv))
                                        Toast.makeText(context, "Exported ${result.rows.size} rows to clipboard (CSV)", Toast.LENGTH_SHORT).show()
                                    },
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy CSV", modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Copy CSV", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }

                // Results Grid Table
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(4.dp)
                ) {
                    if (result == null || (result.rows.isEmpty() && result.columns.isEmpty())) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = if (isRunningQuery) "Executing query..." else "No query results to display",
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            )
                        }
                    } else {
                        val horizontalScroll = rememberScrollState()
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .horizontalScroll(horizontalScroll)
                        ) {
                            Row(
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.primaryContainer)
                                    .padding(vertical = 6.dp)
                            ) {
                                Text(
                                    text = "#",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.width(40.dp).padding(horizontal = 4.dp)
                                )
                                for (col in result.columns) {
                                    Text(
                                        text = col,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.width(130.dp).padding(horizontal = 4.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            HorizontalDivider()

                            LazyColumn(modifier = Modifier.fillMaxSize()) {
                                items(result.rows.indices.toList()) { rowIdx ->
                                    val rowData = result.rows[rowIdx]
                                    val rowBg = if (rowIdx % 2 == 0) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                                    Row(
                                        modifier = Modifier
                                            .background(rowBg)
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = (rowIdx + 1).toString(),
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                            modifier = Modifier.width(40.dp).padding(horizontal = 4.dp)
                                        )
                                        for (cell in rowData) {
                                            Text(
                                                text = cell,
                                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                                                color = if (cell == "NULL") MaterialTheme.colorScheme.error.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.width(130.dp).padding(horizontal = 4.dp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
