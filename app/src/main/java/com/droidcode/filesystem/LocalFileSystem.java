package com.droidcode.filesystem;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class LocalFileSystem {

    private static final LocalFileSystem INSTANCE = new LocalFileSystem();

    private static final long MAX_READ_SIZE_BYTES = 16L * 1024L * 1024L; // 16 MB safety limit to avoid OOM

    private static final Set<String> DEFAULT_IGNORED_DIRS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            ".git", ".gradle", ".idea", ".cxx", ".externalNativeBuild", "__pycache__"
    )));

    private LocalFileSystem() {}

    public static LocalFileSystem getInstance() {
        return INSTANCE;
    }

    public static boolean isIgnoredDirectory(String dirName) {
        return dirName != null && DEFAULT_IGNORED_DIRS.contains(dirName);
    }

    /**
     * Shallow listing of directory contents (depth = 1).
     * Strictly read-only: never renames or mutates files on disk.
     */
    public List<FileNode> listDirectory(File directory) {
        return listDirectory(directory, Collections.emptySet());
    }

    /**
     * Lazy hierarchical listing of directory contents.
     * Strictly read-only: only subdirectories whose absolute paths are present in expandedPaths
     * will have their children recursively resolved. Symbolic links are never traversed.
     */
    public List<FileNode> listDirectory(File directory, Set<String> expandedPaths) {
        List<FileNode> nodes = new ArrayList<>();
        if (directory == null || !directory.exists() || !directory.isDirectory()) {
            return nodes;
        }

        File[] files = directory.listFiles();
        if (files != null) {
            Arrays.sort(files, (a, b) -> {
                if (a.isDirectory() != b.isDirectory()) {
                    return a.isDirectory() ? -1 : 1;
                }
                return a.getName().compareToIgnoreCase(b.getName());
            });

            for (File file : files) {
                if (file.getName().equals(".DS_Store") || isIgnoredDirectory(file.getName())) continue;
                FileNode node = FileNode.fromFile(file);
                if (node != null) {
                    if (node.isFolder()) {
                        if (!PathValidator.isSymbolicLink(file)
                                && expandedPaths != null
                                && expandedPaths.contains(file.getAbsolutePath())) {
                            List<FileNode> subChildren = listDirectory(file, expandedPaths);
                            node.setChildren(subChildren);
                        } else {
                            node.setChildren(new ArrayList<>());
                        }
                    }
                    nodes.add(node);
                }
            }
        }
        return nodes;
    }

    /**
     * Recursive directory listing for complete tree inspections / exports.
     * Strictly read-only and skips symbolic-link directories to prevent infinite loops.
     */
    public List<FileNode> listDirectoryRecursive(File directory) {
        return listDirectoryRecursiveInternal(directory, 0, 30, new HashSet<>());
    }

    private List<FileNode> listDirectoryRecursiveInternal(File directory, int depth, int maxDepth, Set<String> visited) {
        List<FileNode> nodes = new ArrayList<>();
        if (directory == null || !directory.exists() || !directory.isDirectory() || depth >= maxDepth) {
            return nodes;
        }
        String canonicalDir = PathValidator.safeCanonicalPath(directory);
        if (!visited.add(canonicalDir)) {
            return nodes;
        }

        File[] files = directory.listFiles();
        if (files != null) {
            Arrays.sort(files, (a, b) -> {
                if (a.isDirectory() != b.isDirectory()) {
                    return a.isDirectory() ? -1 : 1;
                }
                return a.getName().compareToIgnoreCase(b.getName());
            });

            for (File file : files) {
                if (file.getName().equals(".DS_Store") || isIgnoredDirectory(file.getName())) continue;
                FileNode node = FileNode.fromFile(file);
                if (node != null) {
                    if (node.isFolder() && !PathValidator.isSymbolicLink(file)) {
                        List<FileNode> subChildren = listDirectoryRecursiveInternal(file, depth + 1, maxDepth, visited);
                        node.setChildren(subChildren);
                    }
                    nodes.add(node);
                }
            }
        }
        return nodes;
    }

    public File createFile(File parentDir, String fileName) throws Exception {
        if (parentDir == null || !parentDir.exists() || !parentDir.isDirectory()) {
            throw new IllegalArgumentException("Invalid parent directory");
        }
        String cleanFileName = PathValidator.validateEntryName(fileName);
        File newFile = PathValidator.resolveSafeChild(parentDir, cleanFileName);
        if (newFile.exists()) {
            throw new IllegalArgumentException("File already exists: " + cleanFileName);
        }
        boolean created = newFile.createNewFile();
        if (!created) {
            throw new RuntimeException("Could not create file: " + cleanFileName);
        }
        SafUtils.syncFileToSaf(newFile);
        return newFile;
    }

    public File createDirectory(File parentDir, String dirName) throws Exception {
        if (parentDir == null || !parentDir.exists() || !parentDir.isDirectory()) {
            throw new IllegalArgumentException("Invalid parent directory");
        }
        String cleanDirName = PathValidator.validateEntryName(dirName);
        File newDir = PathValidator.resolveSafeChild(parentDir, cleanDirName);
        if (newDir.exists()) {
            throw new IllegalArgumentException("Directory already exists: " + cleanDirName);
        }
        boolean created = newDir.mkdirs();
        if (!created) {
            throw new RuntimeException("Could not create directory: " + cleanDirName);
        }
        SafUtils.syncFileToSaf(newDir);
        return newDir;
    }

    public File renameFile(File targetFile, String newName) throws Exception {
        if (targetFile == null || !targetFile.exists()) {
            throw new IllegalArgumentException("Target file does not exist");
        }
        File parentDir = targetFile.getParentFile();
        if (parentDir == null) {
            throw new IllegalArgumentException("Cannot rename root directory");
        }
        String cleanName = PathValidator.validateEntryName(newName);
        File destination = PathValidator.resolveSafeChild(parentDir, cleanName);
        if (destination.exists()) {
            throw new IllegalArgumentException("Destination name already exists: " + cleanName);
        }
        boolean renamed = targetFile.renameTo(destination);
        if (!renamed) {
            throw new RuntimeException("Failed to rename file");
        }
        // Only sync to SAF after local rename succeeds
        SafUtils.renameInSaf(targetFile, cleanName);
        return destination;
    }

    public File rename(File targetFile, String newName) throws Exception {
        return renameFile(targetFile, newName);
    }

    public File duplicateFile(File source) throws Exception {
        if (source == null || !source.exists()) {
            throw new IllegalArgumentException("Source file does not exist");
        }
        File parent = source.getParentFile();
        if (parent == null) {
            throw new IllegalArgumentException("Cannot duplicate root directory");
        }
        return copyFileOrDirectory(source, parent);
    }

    public File copyFileOrDirectory(File source, File targetDir) throws Exception {
        if (source == null || !source.exists()) {
            throw new IllegalArgumentException("Source file does not exist");
        }
        if (targetDir == null || !targetDir.exists() || !targetDir.isDirectory()) {
            throw new IllegalArgumentException("Target directory is invalid");
        }
        if (source.isDirectory() && !PathValidator.isSymbolicLink(source)
                && PathValidator.isSameOrInside(targetDir, source)) {
            throw new IllegalArgumentException("Cannot copy a folder into itself or a subfolder");
        }

        File dest = PathValidator.resolveSafeChild(targetDir, source.getName());
        if (dest.exists()) {
            String uniqueName = getUniqueCopyName(targetDir, source.getName());
            dest = PathValidator.resolveSafeChild(targetDir, uniqueName);
        }

        copyRecursive(source, dest, new HashSet<>());
        SafUtils.syncFileToSaf(dest);
        return dest;
    }

    private void copyRecursive(File src, File dest, Set<String> visitedDirs) throws Exception {
        if (PathValidator.isSymbolicLink(src)) {
            // Skip symbolic links during recursive copy to prevent escaping project root or infinite loops
            return;
        }
        if (src.isDirectory()) {
            String canonicalSrc = PathValidator.safeCanonicalPath(src);
            if (!visitedDirs.add(canonicalSrc)) {
                return;
            }
            if (!dest.exists()) {
                boolean created = dest.mkdirs();
                if (!created && !dest.exists()) {
                    throw new RuntimeException("Failed to create directory: " + dest.getAbsolutePath());
                }
            }
            File[] children = src.listFiles();
            if (children != null) {
                for (File child : children) {
                    File childDest = PathValidator.resolveSafeChild(dest, child.getName());
                    copyRecursive(child, childDest, visitedDirs);
                }
            }
        } else {
            File parent = dest.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.exists()) {
                throw new RuntimeException("Failed to create parent directory: " + parent.getAbsolutePath());
            }
            try (FileInputStream in = new FileInputStream(src);
                 FileOutputStream out = new FileOutputStream(dest)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = in.read(buffer)) != -1) {
                    out.write(buffer, 0, bytesRead);
                }
            }
        }
    }

    public File moveFileOrDirectory(File source, File targetDir) throws Exception {
        if (source == null || !source.exists()) {
            throw new IllegalArgumentException("Source file does not exist");
        }
        if (targetDir == null || !targetDir.exists() || !targetDir.isDirectory()) {
            throw new IllegalArgumentException("Target directory is invalid");
        }

        // Prevent moving a folder into itself or its descendant using canonical path boundaries
        if (source.isDirectory() && PathValidator.isSameOrInside(targetDir, source)) {
            throw new IllegalArgumentException("Cannot move a folder into itself or a subfolder");
        }

        File dest = PathValidator.resolveSafeChild(targetDir, source.getName());
        if (dest.exists()) {
            String uniqueName = getUniqueCopyName(targetDir, source.getName());
            dest = PathValidator.resolveSafeChild(targetDir, uniqueName);
        }

        File originalParent = source.getParentFile();
        boolean sameParent = originalParent != null
                && PathValidator.safeCanonicalPath(originalParent).equals(PathValidator.safeCanonicalPath(targetDir));

        if (source.renameTo(dest)) {
            if (sameParent) {
                SafUtils.renameInSaf(source, dest.getName());
            } else {
                SafUtils.moveInSaf(source, dest);
            }
            return dest;
        } else {
            copyRecursive(source, dest, new HashSet<>());
            boolean deletedSource = deleteFile(source);
            if (!deletedSource && source.exists()) {
                throw new RuntimeException("Copied to destination, but failed to remove original source: " + source.getName());
            }
            SafUtils.syncFileToSaf(dest);
            return dest;
        }
    }

    private String getUniqueCopyName(File dir, String originalName) {
        String baseName;
        String extension;
        int dotIndex = originalName.lastIndexOf('.');
        if (dotIndex > 0 && !originalName.startsWith(".")) {
            baseName = originalName.substring(0, dotIndex);
            extension = originalName.substring(dotIndex);
        } else {
            baseName = originalName;
            extension = "";
        }

        String candidate = baseName + "_copy" + extension;
        File testFile = new File(dir, candidate);
        int counter = 1;
        while (testFile.exists()) {
            candidate = baseName + "_copy" + counter + extension;
            testFile = new File(dir, candidate);
            counter++;
        }
        return candidate;
    }

    public boolean deleteFile(File targetFile) {
        if (targetFile == null || (!targetFile.exists() && !PathValidator.isSymbolicLink(targetFile))) {
            return false;
        }
        // Never recurse into symbolic links — delete only the link itself
        if (!PathValidator.isSymbolicLink(targetFile) && targetFile.isDirectory()) {
            File[] contents = targetFile.listFiles();
            if (contents != null) {
                for (File child : contents) {
                    deleteFileInternal(child);
                }
            }
        }
        boolean deleted = targetFile.delete();
        if (deleted) {
            SafUtils.deleteFromSaf(targetFile);
        }
        return deleted;
    }

    private boolean deleteFileInternal(File targetFile) {
        if (targetFile == null || (!targetFile.exists() && !PathValidator.isSymbolicLink(targetFile))) {
            return false;
        }
        if (!PathValidator.isSymbolicLink(targetFile) && targetFile.isDirectory()) {
            File[] contents = targetFile.listFiles();
            if (contents != null) {
                for (File child : contents) {
                    deleteFileInternal(child);
                }
            }
        }
        return targetFile.delete();
    }

    public boolean deleteDirectory(File targetDir) {
        return deleteFile(targetDir);
    }

    public static class FileReadResult {
        public final String content;
        public final String encoding;
        public final boolean hasBom;
        public final boolean hadDecodingErrors;

        public FileReadResult(String content, String encoding, boolean hasBom) {
            this(content, encoding, hasBom, false);
        }

        public FileReadResult(String content, String encoding, boolean hasBom, boolean hadDecodingErrors) {
            this.content = content != null ? content : "";
            this.encoding = encoding != null ? encoding : "UTF-8";
            this.hasBom = hasBom;
            this.hadDecodingErrors = hadDecodingErrors;
        }
    }

    public FileReadResult readFileWithMetadata(File file) throws Exception {
        if (file == null || !file.exists() || !file.isFile()) {
            throw new IllegalArgumentException("File does not exist or is a directory");
        }
        long fileLength = file.length();
        if (fileLength > MAX_READ_SIZE_BYTES) {
            throw new IllegalArgumentException("File exceeds maximum editable size (16MB). Open externally or view a smaller slice.");
        }

        byte[] bytes;
        try (FileInputStream fis = new FileInputStream(file)) {
            int len = (int) fileLength;
            bytes = new byte[len];
            int totalRead = 0;
            int read;
            while (totalRead < len && (read = fis.read(bytes, totalRead, len - totalRead)) != -1) {
                totalRead += read;
            }
            if (totalRead < len) {
                bytes = Arrays.copyOf(bytes, totalRead);
            }
        }

        // BOM detection
        if (bytes.length >= 3 &&
                (bytes[0] & 0xFF) == 0xEF &&
                (bytes[1] & 0xFF) == 0xBB &&
                (bytes[2] & 0xFF) == 0xBF) {
            String text = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
            return new FileReadResult(text, "UTF-8", true, false);
        } else if (bytes.length >= 2 &&
                (bytes[0] & 0xFF) == 0xFF &&
                (bytes[1] & 0xFF) == 0xFE) {
            String text = new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
            return new FileReadResult(text, "UTF-16LE", true, false);
        } else if (bytes.length >= 2 &&
                (bytes[0] & 0xFF) == 0xFE &&
                (bytes[1] & 0xFF) == 0xFF) {
            String text = new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
            return new FileReadResult(text, "UTF-16BE", true, false);
        }

        // Strict UTF-8 check so non-UTF-8 files are flagged instead of silently corrupted on save
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            String text = decoder.decode(ByteBuffer.wrap(bytes)).toString();
            return new FileReadResult(text, "UTF-8", false, false);
        } catch (CharacterCodingException e) {
            String fallback = new String(bytes, StandardCharsets.ISO_8859_1);
            return new FileReadResult(fallback, "ISO-8859-1", false, true);
        }
    }

    public String readFileToString(File file) throws Exception {
        return readFileWithMetadata(file).content;
    }

    public void writeStringToFile(File file, String content) throws Exception {
        writeStringToFile(file, content, "UTF-8", false);
    }

    public void writeStringToFile(File file, String content, String encoding, boolean includeBom) throws Exception {
        if (file == null) {
            throw new IllegalArgumentException("Target file cannot be null");
        }
        File parent = file.getParentFile();
        if (parent == null) {
            throw new IllegalArgumentException("Target file must have a valid parent directory");
        }
        if (!parent.exists() && !parent.mkdirs() && !parent.exists()) {
            throw new RuntimeException("Could not create parent directory: " + parent.getAbsolutePath());
        }

        Charset charset;
        try {
            charset = (encoding != null && !encoding.isEmpty()) ? Charset.forName(encoding) : StandardCharsets.UTF_8;
        } catch (Exception e) {
            charset = StandardCharsets.UTF_8;
        }

        File tempFile = File.createTempFile(".tmp_", ".tmp", parent);
        boolean tempCleanedUp = false;
        try {
            try (FileOutputStream fos = new FileOutputStream(tempFile)) {
                if (includeBom) {
                    if (charset.name().equalsIgnoreCase("UTF-8")) {
                        fos.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
                    } else if (charset.name().equalsIgnoreCase("UTF-16LE")) {
                        fos.write(new byte[]{(byte) 0xFF, (byte) 0xFE});
                    } else if (charset.name().equalsIgnoreCase("UTF-16BE")) {
                        fos.write(new byte[]{(byte) 0xFE, (byte) 0xFF});
                    }
                }
                byte[] bytes = (content != null ? content : "").getBytes(charset);
                fos.write(bytes);
                fos.flush();
                try {
                    fos.getFD().sync();
                } catch (Exception ignored) {}
            }

            // First try direct atomic rename
            if (tempFile.renameTo(file)) {
                tempCleanedUp = true;
            } else {
                // Safe backup-and-swap fallback: never delete original before replacement succeeds
                File backupFile = null;
                boolean movedOriginal = false;
                if (file.exists()) {
                    backupFile = File.createTempFile(".bak_", ".tmp", parent);
                    backupFile.delete();
                    movedOriginal = file.renameTo(backupFile);
                }
                try {
                    if (tempFile.renameTo(file)) {
                        tempCleanedUp = true;
                    } else {
                        // Last resort copy from temp to target
                        try (FileInputStream in = new FileInputStream(tempFile);
                             FileOutputStream out = new FileOutputStream(file)) {
                            byte[] buf = new byte[8192];
                            int n;
                            while ((n = in.read(buf)) != -1) {
                                out.write(buf, 0, n);
                            }
                            out.flush();
                            try {
                                out.getFD().sync();
                            } catch (Exception ignored) {}
                        }
                    }
                    if (backupFile != null && backupFile.exists()) {
                        backupFile.delete();
                    }
                } catch (Exception writeErr) {
                    // Restore original file from backup if swap/copy failed
                    if (movedOriginal && backupFile != null && backupFile.exists()) {
                        if (file.exists()) {
                            file.delete();
                        }
                        backupFile.renameTo(file);
                    }
                    throw writeErr;
                }
            }
        } finally {
            if (!tempCleanedUp && tempFile.exists()) {
                tempFile.delete();
            }
        }

        SafUtils.syncFileToSaf(file);
    }
}
