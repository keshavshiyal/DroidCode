package com.droidcode.filesystem

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

object SafUtils {

    private const val TAG = "SafUtils"
    private const val PREF_NAME = "saf_tree_mappings"
    private const val MAX_SAF_IMPORT_FILES = 10_000
    private const val MAX_SAF_IMPORT_BYTES = 512L * 1024L * 1024L // 512 MB safety cap

    private val KNOWN_CODE_EXTENSIONS = setOf(
        "bat", "cmd", "sh", "bash", "zsh", "fish", "ps1",
        "php", "py", "pyw", "rb", "pl", "lua", "r", "go", "rs",
        "js", "mjs", "cjs", "jsx", "ts", "mts", "cts", "tsx",
        "java", "kt", "kts", "scala", "groovy", "gradle",
        "c", "h", "cpp", "cc", "cxx", "hpp", "cs", "swift", "dart", "m", "mm",
        "html", "htm", "xhtml", "xml", "svg", "css", "scss", "sass", "less",
        "json", "jsonc", "yaml", "yml", "toml", "ini", "cfg", "conf", "properties", "env",
        "sql", "md", "markdown", "rst", "csv", "tsv", "vue", "svelte", "astro",
        "makefile", "dockerfile", "gitignore", "gitattributes", "editorconfig", "lock"
    )

    @Volatile
    private var appContext: Context? = null

    @JvmStatic
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun getPrefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    @JvmStatic
    fun registerSafTree(context: Context, localPath: String, treeUri: Uri) {
        val prefs = getPrefs(context)
        prefs.edit { putString(PathValidator.safeCanonicalPath(File(localPath)), treeUri.toString()) }
    }

    @JvmStatic
    fun removeSafTree(context: Context, localPath: String) {
        val prefs = getPrefs(context)
        val canonical = PathValidator.safeCanonicalPath(File(localPath))
        prefs.edit {
            remove(localPath)
            remove(canonical)
        }
    }

    @JvmStatic
    fun getSafTreeUriForPath(context: Context, localPath: String): Uri? {
        val canonicalLocal = PathValidator.safeCanonicalPath(File(localPath))
        val prefs = getPrefs(context)
        val all = prefs.all
        var bestMatchKey = ""
        var bestMatchUri: Uri? = null

        for ((projPath, uriStr) in all) {
            val canonicalProj = PathValidator.safeCanonicalPath(File(projPath))
            if (uriStr is String && (canonicalLocal == canonicalProj || PathValidator.isStrictlyInside(canonicalLocal, canonicalProj))) {
                if (canonicalProj.length > bestMatchKey.length) {
                    bestMatchKey = canonicalProj
                    bestMatchUri = uriStr.toUri()
                }
            }
        }
        return bestMatchUri
    }

    @JvmStatic
    fun getSafProjectPath(context: Context, localPath: String): String? {
        val canonicalLocal = PathValidator.safeCanonicalPath(File(localPath))
        val prefs = getPrefs(context)
        val all = prefs.all
        var bestMatchKey: String? = null

        for ((projPath, _) in all) {
            val canonicalProj = PathValidator.safeCanonicalPath(File(projPath))
            if (canonicalLocal == canonicalProj || PathValidator.isStrictlyInside(canonicalLocal, canonicalProj)) {
                if (bestMatchKey == null || canonicalProj.length > bestMatchKey.length) {
                    bestMatchKey = canonicalProj
                }
            }
        }
        return bestMatchKey
    }

    private fun shortHash(input: String): String {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val digest = md.digest(input.toByteArray(Charsets.UTF_8))
            digest.take(4).joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            Integer.toHexString(input.hashCode())
        }
    }

    /**
     * Resolves a SAF tree Uri to an absolute local file path for IDE editing,
     * and registers the mapping so changes sync back to SAF storage device.
     * Call from a background thread (Dispatchers.IO) — see [resolvePathFromTreeUriAsync].
     */
    @JvmStatic
    fun resolvePathFromTreeUri(context: Context, uri: Uri): String? {
        init(context)
        try {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (e: Exception) {
                Log.w(TAG, "Could not persist SAF permission for $uri", e)
            }

            val docId = try {
                DocumentsContract.getTreeDocumentId(uri)
            } catch (e: Exception) {
                uri.lastPathSegment
            } ?: uri.path

            val decodedDocId = if (docId != null) Uri.decode(docId) else ""

            val documentTree = DocumentFile.fromTreeUri(context, uri)
            val extractedName = when {
                documentTree != null && !documentTree.name.isNullOrBlank() -> documentTree.name!!
                decodedDocId.contains("primary:") -> decodedDocId.substringAfter("primary:").split("/").lastOrNull { it.isNotEmpty() } ?: "project"
                decodedDocId.contains("/") -> decodedDocId.split("/").lastOrNull { it.isNotEmpty() } ?: "project"
                else -> "project"
            }

            val safeDisplay = extractedName.replace("[^a-zA-Z0-9_.-]".toRegex(), "_").trim('.').ifBlank { "project" }
            val uriHash = shortHash(uri.toString())
            val safRoot = File(context.filesDir, "saf_projects")
            val uniqueFolderName = "${safeDisplay}_$uriHash"
            val localProjectDir = PathValidator.resolveSafeChild(safRoot, uniqueFolderName)
            if (!localProjectDir.exists()) {
                localProjectDir.mkdirs()
            }

            if (documentTree != null && documentTree.exists()) {
                val stats = ImportStats()
                copyDocumentTreeRecursively(context, documentTree, localProjectDir, stats)
                registerSafTree(context, localProjectDir.absolutePath, uri)
                return localProjectDir.absolutePath
            }

            // Fallback for direct storage paths if reachable and safely contained
            if (decodedDocId.contains("primary:")) {
                val relativePath = decodedDocId.substringAfter("primary:").trimStart('/')
                val externalStorage = Environment.getExternalStorageDirectory()
                val targetFile = PathValidator.resolveSafeRelative(externalStorage, relativePath)
                if (!targetFile.exists()) {
                    targetFile.mkdirs()
                }
                return targetFile.absolutePath
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to resolve SAF tree URI: $uri", e)
        }
        return null
    }

    /**
     * Non-blocking IO wrapper around [resolvePathFromTreeUri].
     */
    suspend fun resolvePathFromTreeUriAsync(context: Context, uri: Uri): String? =
        withContext(Dispatchers.IO) {
            resolvePathFromTreeUri(context, uri)
        }

    /**
     * Strips an accidental trailing `.txt` appended by Android DocumentsProviders ONLY when
     * the preceding extension is a recognized non-text code/config extension.
     * Leaves files like `report.2026.txt`, `notes.final.txt`, or `v1.0.txt` untouched.
     */
    @JvmStatic
    fun getCleanFileName(name: String): String {
        if (name.endsWith(".txt", ignoreCase = true)) {
            val withoutTxt = name.substring(0, name.length - 4)
            val dotIndex = withoutTxt.lastIndexOf('.')
            if (dotIndex > 0) {
                val prevExt = withoutTxt.substring(dotIndex + 1).lowercase()
                if (prevExt in KNOWN_CODE_EXTENSIONS) {
                    return withoutTxt
                }
            }
        }
        return name
    }

    private class ImportStats(
        var fileCount: Int = 0,
        var totalBytes: Long = 0L
    )

    private fun copyDocumentTreeRecursively(
        context: Context,
        sourceTree: DocumentFile,
        destDir: File,
        stats: ImportStats
    ) {
        if (!destDir.exists()) {
            destDir.mkdirs()
        }
        val children = sourceTree.listFiles()
        for (file in children) {
            if (stats.fileCount >= MAX_SAF_IMPORT_FILES || stats.totalBytes >= MAX_SAF_IMPORT_BYTES) {
                Log.w(TAG, "SAF import safety limit reached (files=${stats.fileCount}, bytes=${stats.totalBytes})")
                return
            }
            val originalName = file.name ?: continue
            val validatedName = try {
                PathValidator.validateEntryName(originalName)
            } catch (e: Exception) {
                Log.w(TAG, "Skipping unsafe SAF entry name: $originalName", e)
                continue
            }

            if (file.isDirectory) {
                val subDestDir = PathValidator.resolveSafeChild(destDir, validatedName)
                copyDocumentTreeRecursively(context, file, subDestDir, stats)
            } else {
                // Keep local mirror clean without ever mutating/renaming the user's original SAF document
                val targetFile = PathValidator.resolveSafeChild(destDir, validatedName)
                try {
                    context.contentResolver.openInputStream(file.uri)?.use { input ->
                        targetFile.outputStream().use { output ->
                            val buffer = ByteArray(8192)
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                stats.totalBytes += read
                                if (stats.totalBytes > MAX_SAF_IMPORT_BYTES) {
                                    Log.w(TAG, "SAF import byte limit exceeded while reading $validatedName")
                                    return
                                }
                                output.write(buffer, 0, read)
                            }
                        }
                        stats.fileCount++
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to import SAF file: $validatedName", e)
                }
            }
        }
    }

    /**
     * Synchronizes a local file back to the actual SAF storage device or cloud location.
     * Returns true if sync succeeded (or if file is not SAF-backed), false on sync failure.
     */
    @JvmStatic
    fun syncFileToSaf(localFile: File): Boolean {
        val context = appContext ?: return true
        return try {
            val localPath = PathValidator.safeCanonicalPath(localFile)
            val projPath = getSafProjectPath(context, localPath) ?: return true
            val treeUri = getSafTreeUriForPath(context, localPath) ?: return true

            val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return false
            if (!rootDoc.exists()) return false

            val relativePath = if (localPath.startsWith(projPath)) {
                localPath.substring(projPath.length).trimStart(File.separatorChar)
            } else return true

            if (relativePath.isEmpty()) return true

            val segments = relativePath.split(File.separatorChar).filter { it.isNotEmpty() }
            var currentDoc: DocumentFile = rootDoc

            if (localFile.isDirectory) {
                for (segment in segments) {
                    var childDir = currentDoc.findFile(segment)
                    if (childDir == null || !childDir.isDirectory) {
                        childDir = currentDoc.createDirectory(segment)
                    }
                    if (childDir == null) return false
                    currentDoc = childDir
                }
                true
            } else {
                for (i in 0 until segments.size - 1) {
                    val dirName = segments[i]
                    var childDir = currentDoc.findFile(dirName)
                    if (childDir == null || !childDir.isDirectory) {
                        childDir = currentDoc.createDirectory(dirName)
                    }
                    if (childDir == null) return false
                    currentDoc = childDir
                }

                val fileName = segments.last()
                var targetDoc = currentDoc.findFile(fileName)
                if (targetDoc == null || !targetDoc.isFile) {
                    targetDoc = currentDoc.createFile("application/octet-stream", fileName)
                    // Only repair .txt if DocumentsProvider appended it during this createFile call
                    if (targetDoc != null && targetDoc.name == "$fileName.txt" && !fileName.endsWith(".txt", ignoreCase = true)) {
                        try {
                            targetDoc.renameTo(fileName)
                        } catch (e: Exception) {
                            Log.w(TAG, "Could not strip provider-appended .txt for $fileName", e)
                        }
                    }
                }

                if (targetDoc != null && localFile.exists()) {
                    context.contentResolver.openOutputStream(targetDoc.uri, "wt")?.use { output ->
                        localFile.inputStream().use { input ->
                            input.copyTo(output)
                        }
                    } ?: return false
                    true
                } else {
                    false
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to sync file to SAF: ${localFile.name}", e)
            false
        }
    }

    /**
     * Deletes a file or directory from the SAF tree on the storage device.
     */
    @JvmStatic
    fun deleteFromSaf(localFile: File): Boolean {
        val context = appContext ?: return true
        return try {
            val localPath = PathValidator.safeCanonicalPath(localFile)
            val projPath = getSafProjectPath(context, localPath) ?: return true
            val treeUri = getSafTreeUriForPath(context, localPath) ?: return true

            val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return false
            val relativePath = localPath.substring(projPath.length).trimStart(File.separatorChar)
            if (relativePath.isEmpty()) return true

            val segments = relativePath.split(File.separatorChar).filter { it.isNotEmpty() }
            var currentDoc: DocumentFile? = rootDoc

            for (i in 0 until segments.size - 1) {
                currentDoc = currentDoc?.findFile(segments[i])
                if (currentDoc == null) break
            }

            val targetName = segments.last()
            val targetDoc = currentDoc?.findFile(targetName)
            targetDoc?.delete() ?: true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to delete file from SAF: ${localFile.name}", e)
            false
        }
    }

    /**
     * Renames a file or directory in-place within the SAF tree on the storage device.
     */
    @JvmStatic
    fun renameInSaf(localFile: File, newName: String): Boolean {
        val context = appContext ?: return true
        return try {
            val localPath = PathValidator.safeCanonicalPath(localFile)
            val projPath = getSafProjectPath(context, localPath) ?: return true
            val treeUri = getSafTreeUriForPath(context, localPath) ?: return true

            val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return false
            val relativePath = localPath.substring(projPath.length).trimStart(File.separatorChar)
            if (relativePath.isEmpty()) return true

            val segments = relativePath.split(File.separatorChar).filter { it.isNotEmpty() }
            var currentDoc: DocumentFile? = rootDoc

            for (i in 0 until segments.size - 1) {
                currentDoc = currentDoc?.findFile(segments[i])
                if (currentDoc == null) break
            }

            val targetName = segments.last()
            val targetDoc = currentDoc?.findFile(targetName)
            targetDoc?.renameTo(newName) ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Failed to rename file in SAF: ${localFile.name} -> $newName", e)
            false
        }
    }

    /**
     * Moves a file or directory across directories in the SAF tree by syncing the new destination
     * and removing the old SAF entry once sync succeeds.
     */
    @JvmStatic
    fun moveInSaf(sourceLocalFile: File, destLocalFile: File): Boolean {
        val synced = syncFileToSaf(destLocalFile)
        if (!synced) return false
        return deleteFromSaf(sourceLocalFile)
    }

    data class ExportSummary(
        val successCount: Int,
        val failCount: Int
    )

    /**
     * Recursively exports an internal project directory to an external SAF folder.
     * Guaranteed to run on Dispatchers.IO without blocking the UI thread.
     * Skips symbolic links and respects coroutine cancellation.
     */
    @JvmStatic
    suspend fun exportProjectToSaf(
        context: Context,
        sourceDir: File,
        destinationTreeUri: Uri,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<ExportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDoc = DocumentFile.fromTreeUri(context, destinationTreeUri)
                ?: throw IllegalArgumentException("Failed to access destination storage folder")
            if (!rootDoc.canWrite()) {
                throw IllegalStateException("Destination storage folder is not writable")
            }

            val targetDirDoc = rootDoc.findFile(sourceDir.name)
                ?: rootDoc.createDirectory(sourceDir.name)
                ?: throw IllegalStateException("Could not create target folder: ${sourceDir.name}")

            val allFiles = mutableListOf<File>()
            val visitedDirs = mutableSetOf<String>()
            fun collectFiles(dir: File) {
                if (PathValidator.isSymbolicLink(dir)) return
                val canon = PathValidator.safeCanonicalPath(dir)
                if (!visitedDirs.add(canon)) return
                dir.listFiles()?.forEach { file ->
                    if (PathValidator.isSymbolicLink(file)) return@forEach
                    if (file.isDirectory) {
                        collectFiles(file)
                    } else {
                        allFiles.add(file)
                    }
                }
            }
            collectFiles(sourceDir)

            val totalFiles = allFiles.size
            var processedFiles = 0
            var successCount = 0
            var failCount = 0

            suspend fun copyRecursive(source: File, targetDoc: DocumentFile) {
                coroutineContext.ensureActive()
                val children = source.listFiles() ?: return
                for (child in children) {
                    coroutineContext.ensureActive()
                    if (PathValidator.isSymbolicLink(child)) continue
                    if (child.isDirectory) {
                        val subDoc = targetDoc.findFile(child.name)
                            ?: targetDoc.createDirectory(child.name)
                        if (subDoc != null) {
                            copyRecursive(child, subDoc)
                        } else {
                            Log.e(TAG, "Failed to create directory in SAF: ${child.name}")
                        }
                    } else {
                        try {
                            val exportName = child.name
                            var fileDoc = targetDoc.findFile(exportName)
                            if (fileDoc == null) {
                                fileDoc = targetDoc.createFile("application/octet-stream", exportName)
                                if (fileDoc != null && fileDoc.name == "$exportName.txt" && !exportName.endsWith(".txt", ignoreCase = true)) {
                                    try {
                                        fileDoc.renameTo(exportName)
                                    } catch (e: Exception) {
                                        Log.w(TAG, "Could not strip provider-appended .txt for $exportName", e)
                                    }
                                }
                            }
                            if (fileDoc != null) {
                                context.contentResolver.openOutputStream(fileDoc.uri, "wt")?.use { out ->
                                    child.inputStream().use { input ->
                                        input.copyTo(out)
                                    }
                                } ?: throw IllegalStateException("Failed to open output stream")
                                successCount++
                            } else {
                                throw IllegalStateException("Failed to create file document")
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to export file: ${child.name}", e)
                            failCount++
                        }
                        processedFiles++
                        val progress = if (totalFiles > 0) processedFiles.toFloat() / totalFiles else 1.0f
                        onProgress(progress, child.name)
                    }
                }
            }

            copyRecursive(sourceDir, targetDirDoc)
            ExportSummary(successCount = successCount, failCount = failCount)
        }
    }
}
