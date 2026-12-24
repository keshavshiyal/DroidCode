package com.droidcode.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.webkit.ConsoleMessage
import android.webkit.MimeTypeMap
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.net.toUri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.droidcode.filesystem.PathValidator
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_CONSOLE_LOGS = 500

data class WebConsoleLog(
    val level: ConsoleMessage.MessageLevel,
    val message: String,
    val sourceId: String,
    val lineNumber: Int,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Sandboxed HTML Live Preview renderer confined to the previewed file's parent directory.
 * Blocks external/content/intent navigation, restricts local file subresource access to the
 * preview root, caps console logs to prevent OOM, and destroys the WebView on dispose.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HtmlPreviewDialog(
    htmlContent: String,
    filePath: String,
    onDismissRequest: () -> Unit
) {
    val file = remember(filePath) { File(filePath) }
    val parentDir = remember(file) { file.parentFile ?: file }
    val baseUrl = remember(parentDir) { parentDir.toUri().toString().trimEnd('/') + "/" }

    var webViewInstance by remember { mutableStateOf<WebView?>(null) }
    var lastLoadedHtml by remember { mutableStateOf<String?>(null) }
    var pageTitle by remember { mutableStateOf(file.name) }
    var isLoading by remember { mutableStateOf(false) }
    var hasError by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("") }
    var showConsoleLogs by remember { mutableStateOf(false) }
    val consoleLogs = remember { mutableStateListOf<WebConsoleLog>() }

    DisposableEffect(Unit) {
        onDispose {
            webViewInstance?.apply {
                stopLoading()
                loadUrl("about:blank")
                clearHistory()
                removeAllViews()
                destroy()
            }
            webViewInstance = null
        }
    }

    val reloadPage = {
        webViewInstance?.let { wv ->
            hasError = false
            errorMessage = ""
            lastLoadedHtml = htmlContent
            wv.loadDataWithBaseURL(
                baseUrl,
                htmlContent,
                "text/html",
                "UTF-8",
                null
            )
        }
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
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.OpenInBrowser,
                            contentDescription = "Live Preview",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pageTitle.ifEmpty { file.name },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${file.name} (Sandboxed)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // Console Log toggle
                        val errorCount = consoleLogs.count { it.level == ConsoleMessage.MessageLevel.ERROR }
                        IconButton(onClick = { showConsoleLogs = !showConsoleLogs }) {
                            BadgedBox(
                                badge = {
                                    if (errorCount > 0) {
                                        Badge(containerColor = MaterialTheme.colorScheme.error) {
                                            Text(errorCount.toString())
                                        }
                                    } else if (consoleLogs.isNotEmpty()) {
                                        Badge(containerColor = MaterialTheme.colorScheme.primary) {
                                            Text(consoleLogs.size.toString())
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.BugReport,
                                    contentDescription = "Console Logs",
                                    tint = if (showConsoleLogs) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        IconButton(onClick = { reloadPage() }) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reload Page"
                            )
                        }

                        IconButton(onClick = onDismissRequest) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close"
                            )
                        }
                    }
                }

                if (isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                if (hasError) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Web Error",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = errorMessage,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                // Web Content Area
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            createConfiguredWebView(
                                context = ctx,
                                sandboxRoot = parentDir,
                                onTitleReceived = { pageTitle = it },
                                onLoadingChanged = { isLoading = it },
                                onErrorOccurred = { err ->
                                    hasError = true
                                    errorMessage = err
                                },
                                onConsoleMessage = { log ->
                                    if (consoleLogs.size >= MAX_CONSOLE_LOGS) {
                                        consoleLogs.removeAt(0)
                                    }
                                    consoleLogs.add(log)
                                }
                            ).also { wv ->
                                webViewInstance = wv
                                lastLoadedHtml = htmlContent
                                wv.loadDataWithBaseURL(
                                    baseUrl,
                                    htmlContent,
                                    "text/html",
                                    "UTF-8",
                                    null
                                )
                            }
                        },
                        update = { wv ->
                            if (lastLoadedHtml != htmlContent) {
                                lastLoadedHtml = htmlContent
                                hasError = false
                                errorMessage = ""
                                wv.loadDataWithBaseURL(
                                    baseUrl,
                                    htmlContent,
                                    "text/html",
                                    "UTF-8",
                                    null
                                )
                            }
                        }
                    )
                }

                // Collapsible Console Drawer
                AnimatedVisibility(visible = showConsoleLogs) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 4.dp
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Console Output (${consoleLogs.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                TextButton(onClick = { consoleLogs.clear() }) {
                                    Text("Clear")
                                }
                            }
                            HorizontalDivider()

                            if (consoleLogs.isEmpty()) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "No console messages recorded",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                    )
                                }
                            } else {
                                val timeFormat = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()) }
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 8.dp)
                                ) {
                                    items(consoleLogs) { log ->
                                        val levelColor = when (log.level) {
                                            ConsoleMessage.MessageLevel.ERROR -> MaterialTheme.colorScheme.error
                                            ConsoleMessage.MessageLevel.WARNING -> Color(0xFFF57C00)
                                            ConsoleMessage.MessageLevel.DEBUG -> Color(0xFF0097A7)
                                            else -> MaterialTheme.colorScheme.onSurface
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = "[${timeFormat.format(Date(log.timestamp))}] ",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                            )
                                            Text(
                                                text = "[${log.level.name}] ",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 11.sp
                                                ),
                                                color = levelColor
                                            )
                                            Text(
                                                text = "${log.message} (${log.sourceId.substringAfterLast('/')}:${log.lineNumber})",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp
                                                ),
                                                color = levelColor
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createConfiguredWebView(
    context: Context,
    sandboxRoot: File,
    onTitleReceived: (String) -> Unit,
    onLoadingChanged: (Boolean) -> Unit,
    onErrorOccurred: (String) -> Unit,
    onConsoleMessage: (WebConsoleLog) -> Unit
): WebView {
    val sandboxCanonical = PathValidator.safeCanonicalPath(sandboxRoot)

    return WebView(context).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
            loadWithOverviewMode = true
            useWideViewPort = true
            displayZoomControls = false
            builtInZoomControls = true
            cacheMode = WebSettings.LOAD_NO_CACHE
        }

        webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                title?.let { onTitleReceived(it) }
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onLoadingChanged(newProgress < 100)
            }

            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                if (consoleMessage != null) {
                    onConsoleMessage(
                        WebConsoleLog(
                            level = consoleMessage.messageLevel(),
                            message = consoleMessage.message() ?: "",
                            sourceId = consoleMessage.sourceId() ?: "",
                            lineNumber = consoleMessage.lineNumber()
                        )
                    )
                }
                return true
            }
        }

        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return true
                val scheme = uri.scheme?.lowercase() ?: return true
                if (scheme == "about" || scheme == "data" || scheme == "blob") {
                    return false
                }
                if (scheme == "file") {
                    val path = uri.path ?: return true
                    val target = File(path)
                    if (PathValidator.isStrictlyInside(PathValidator.safeCanonicalPath(target), sandboxCanonical)
                        && !PathValidator.isSymbolicLink(target)
                    ) {
                        return false
                    }
                }
                onConsoleMessage(
                    WebConsoleLog(
                        level = ConsoleMessage.MessageLevel.WARNING,
                        message = "Blocked navigation outside preview sandbox: $uri",
                        sourceId = "sandbox",
                        lineNumber = 0
                    )
                )
                return true
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                val scheme = uri.scheme?.lowercase() ?: return null
                if (scheme == "file") {
                    val path = uri.path ?: return blockedResponse()
                    val target = File(path)
                    val targetCanonical = PathValidator.safeCanonicalPath(target)
                    if (!PathValidator.isStrictlyInside(targetCanonical, sandboxCanonical)
                        || PathValidator.isSymbolicLink(target)
                        || !target.isFile
                    ) {
                        return blockedResponse()
                    }
                    val ext = target.extension.lowercase()
                    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
                    return try {
                        WebResourceResponse(mime, "UTF-8", FileInputStream(target))
                    } catch (_: Exception) {
                        blockedResponse()
                    }
                }
                if (scheme == "content" || scheme == "intent" || scheme == "javascript") {
                    return blockedResponse()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                onLoadingChanged(true)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                onLoadingChanged(false)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    onErrorOccurred(error?.description?.toString() ?: "Failed to load page")
                }
            }
        }
    }
}

private fun blockedResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
