package com.droidcode.filesystem

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * Centralized filesystem safety & path containment utility.
 * Prevents path traversal, symlink escape, and accidental access to internal app data directories.
 */
object PathValidator {

    @JvmField
    val FORBIDDEN_INTERNAL_DIRS: Set<String> = setOf(
        "code_cache",
        "debug_logs",
        "databases",
        "shared_prefs",
        "app_webview",
        "cache",
        "no_backup",
        "lib"
    )

    /**
     * Validates a single file or directory name (no path separators, no traversal segments, no null bytes).
     */
    @JvmStatic
    fun validateEntryName(rawName: String?): String {
        if (rawName == null) {
            throw IllegalArgumentException("File name cannot be null")
        }
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("File name cannot be empty")
        }
        if (trimmed == "." || trimmed == "..") {
            throw IllegalArgumentException("Invalid file name: $trimmed")
        }
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\u0000')) {
            throw IllegalArgumentException("File name contains illegal path characters: $trimmed")
        }
        return trimmed
    }

    /**
     * Resolves [rawName] safely inside [parentDir], verifying the canonical path stays strictly within [parentDir].
     */
    @JvmStatic
    fun resolveSafeChild(parentDir: File, rawName: String?): File {
        val cleanName = validateEntryName(rawName)
        val candidate = File(parentDir, cleanName)
        val parentCanonical = safeCanonicalPath(parentDir)
        val candidateCanonical = safeCanonicalPath(candidate)
        if (!isStrictlyInside(candidateCanonical, parentCanonical)) {
            throw SecurityException("Path traversal detected: '$cleanName' escapes '${parentDir.name}'")
        }
        return candidate
    }

    /**
     * Resolves a relative path (may contain subdirectories) inside [baseDir], blocking `..` escapes.
     */
    @JvmStatic
    fun resolveSafeRelative(baseDir: File, relativePath: String): File {
        if (relativePath.contains('\u0000')) {
            throw SecurityException("Relative path contains null byte")
        }
        val normalized = relativePath.replace('\\', '/')
        val candidate = File(baseDir, normalized)
        val baseCanonical = safeCanonicalPath(baseDir)
        val candidateCanonical = safeCanonicalPath(candidate)
        if (candidateCanonical != baseCanonical && !isStrictlyInside(candidateCanonical, baseCanonical)) {
            throw SecurityException("Path traversal detected: '$relativePath' escapes base directory")
        }
        return candidate
    }

    /**
     * Returns true if [childCanonical] is strictly inside [parentCanonical] (with separator boundary).
     */
    @JvmStatic
    fun isStrictlyInside(childCanonical: String, parentCanonical: String): Boolean {
        val normalizedParent = parentCanonical.trimEnd(File.separatorChar)
        if (normalizedParent.isEmpty()) {
            // Root directory
            return childCanonical.startsWith(File.separator) && childCanonical.length > 1
        }
        return childCanonical.startsWith(normalizedParent + File.separator)
    }

    /**
     * Returns true if [child] is equal to or inside [parent], using canonical paths and separator boundaries.
     */
    @JvmStatic
    fun isSameOrInside(child: File, parent: File): Boolean {
        val childCanonical = safeCanonicalPath(child)
        val parentCanonical = safeCanonicalPath(parent)
        return childCanonical == parentCanonical || isStrictlyInside(childCanonical, parentCanonical)
    }

    /**
     * Returns true if [file] is a symbolic link (safe across API 24+ and JVM tests).
     */
    @JvmStatic
    fun isSymbolicLink(file: File): Boolean {
        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                Files.isSymbolicLink(file.toPath())
            } else {
                val parent = file.parentFile ?: return false
                val canonParent = parent.canonicalFile
                val fileInCanonParent = File(canonParent, file.name)
                fileInCanonParent.canonicalPath != fileInCanonParent.absolutePath
            }
        } catch (_: Throwable) {
            // Fallback for Robolectric/JVM environments where Build.VERSION.SDK_INT may vary
            try {
                val parent = file.parentFile ?: return false
                val fileInCanonParent = File(parent.canonicalFile, file.name)
                fileInCanonParent.canonicalPath != fileInCanonParent.absolutePath
            } catch (_: Exception) {
                false
            }
        }
    }

    /**
     * Returns true if [file] resides in or equals a forbidden app-private system directory.
     */
    @JvmStatic
    fun isForbiddenInternalPath(context: Context, file: File): Boolean {
        val targetCanonical = safeCanonicalPath(file)
        val dataDir = context.applicationInfo?.dataDir?.let { File(it) }
        val filesDir = context.filesDir
        val cacheDir = context.cacheDir

        if (cacheDir != null && (targetCanonical == safeCanonicalPath(cacheDir) || isStrictlyInside(targetCanonical, safeCanonicalPath(cacheDir)))) {
            return true
        }

        if (filesDir != null) {
            for (forbiddenName in FORBIDDEN_INTERNAL_DIRS) {
                val forbiddenInFiles = File(filesDir, forbiddenName)
                if (targetCanonical == safeCanonicalPath(forbiddenInFiles) ||
                    isStrictlyInside(targetCanonical, safeCanonicalPath(forbiddenInFiles))
                ) {
                    return true
                }
            }
        }

        if (dataDir != null) {
            for (forbiddenName in FORBIDDEN_INTERNAL_DIRS) {
                val forbiddenInData = File(dataDir, forbiddenName)
                if (targetCanonical == safeCanonicalPath(forbiddenInData) ||
                    isStrictlyInside(targetCanonical, safeCanonicalPath(forbiddenInData))
                ) {
                    return true
                }
            }
        }

        return false
    }

    /**
     * Checks whether [file] is safe to share/open externally via FileProvider.
     */
    @JvmStatic
    fun isAllowedForExternalOpen(context: Context, file: File): Boolean {
        if (!file.exists()) return false
        if (isSymbolicLink(file)) return false
        if (isForbiddenInternalPath(context, file)) return false
        val filesDir = context.filesDir
        val targetCanonical = safeCanonicalPath(file)
        if (filesDir != null && targetCanonical == safeCanonicalPath(filesDir)) {
            return false
        }
        return true
    }

    /**
     * Checks whether [targetFile] is safe to overwrite from Save As.
     * Prevents writing into app-private system dirs (databases, shared_prefs, debug_logs, etc.).
     */
    @JvmStatic
    fun isSafeSaveDestination(context: Context, targetFile: File, workspaceRoot: File?): Boolean {
        if (isForbiddenInternalPath(context, targetFile)) return false
        if (workspaceRoot != null && isSameOrInside(targetFile, workspaceRoot)) {
            return true
        }
        val filesDir = context.filesDir ?: return false
        val safProjectsDir = File(filesDir, "saf_projects")
        if (isStrictlyInside(safeCanonicalPath(targetFile), safeCanonicalPath(safProjectsDir))) {
            return true
        }
        // Allow saving into user project subdirectories inside filesDir (not filesDir root or forbidden dirs)
        return isStrictlyInside(safeCanonicalPath(targetFile), safeCanonicalPath(filesDir)) &&
            targetFile.parentFile?.let { safeCanonicalPath(it) != safeCanonicalPath(filesDir) } == true
    }

    /**
     * Checks whether [path] is safe to delete permanently as an internal workspace.
     * Never allows deleting filesDir itself, saf_projects itself, or any forbidden internal dir.
     */
    @JvmStatic
    fun isSafeWorkspaceToDelete(context: Context, target: File): Boolean {
        val filesDir = context.filesDir ?: return false
        val filesCanonical = safeCanonicalPath(filesDir)
        val safProjectsCanonical = safeCanonicalPath(File(filesDir, "saf_projects"))
        val targetCanonical = safeCanonicalPath(target)

        if (targetCanonical == filesCanonical || targetCanonical == safProjectsCanonical) {
            return false
        }
        if (isForbiddenInternalPath(context, target)) {
            return false
        }
        if (isSymbolicLink(target)) {
            return false
        }
        // Must be strictly inside filesDir (internal app storage project) or saf_projects
        return isStrictlyInside(targetCanonical, filesCanonical)
    }

    @JvmStatic
    fun safeCanonicalPath(file: File): String {
        return try {
            file.canonicalPath
        } catch (_: IOException) {
            file.absolutePath
        }
    }
}
