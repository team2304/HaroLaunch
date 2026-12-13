package com.harolaunch.project;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

@Component
public class ZipProjectStorage {
    private static final int MAX_ENTRIES = 5000;          // project files kept after filtering
    private static final int MAX_RAW_ENTRIES = 200_000;   // everything in the archive, including skipped folders
    private static final long MAX_UNPACKED_BYTES = 250L * 1024 * 1024;
    /** Skipped wherever they appear: dependencies, caches, IDE and OS metadata. */
    private static final Set<String> JUNK_DIRECTORIES = Set.of("node_modules", ".venv", "venv", "__pycache__", ".idea", ".vscode",
            ".gradle", "__macosx", ".pytest_cache", ".mypy_cache");
    /** Build output, skipped only at the project root so source packages named "build" or "out" survive. */
    private static final Set<String> BUILD_OUTPUT = Set.of("target", "dist", "build", "out", "coverage", ".next");
    private static final Set<String> JUNK_FILES = Set.of(".ds_store", "thumbs.db");
    private final Path root;

    public ZipProjectStorage(@Value("${harolaunch.storage-root:./data/projects}") String root) {
        this.root = Paths.get(root).toAbsolutePath().normalize();
    }

    public record StoredArchive(Path path, Set<String> files) {}

    public StoredArchive store(MultipartFile upload, UUID projectId) throws IOException {
        if (upload.isEmpty() || upload.getOriginalFilename() == null || !upload.getOriginalFilename().toLowerCase().endsWith(".zip"))
            throw new IllegalArgumentException("Upload a non-empty ZIP archive.");
        Set<String> files = new HashSet<>();
        long expanded = 0;
        int entries = 0;
        try (InputStream raw = upload.getInputStream(); ZipInputStream zip = new ZipInputStream(raw)) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > MAX_RAW_ENTRIES) throw new IllegalArgumentException("The ZIP contains too many entries.");
                String name = safeName(entry.getName());
                if (!entry.isDirectory() && !ignored(name)) {
                    if (files.size() >= MAX_ENTRIES) throw new IllegalArgumentException("The project contains more than 5,000 files.");
                    if (!files.add(name)) throw new IllegalArgumentException("The ZIP contains duplicate file paths.");
                    int read;
                    while ((read = zip.read(buffer)) != -1) {
                        expanded += read;
                        if (expanded > MAX_UNPACKED_BYTES) throw new IllegalArgumentException("The uncompressed project exceeds 250 MB.");
                    }
                }
                zip.closeEntry();
            }
        }
        if (files.isEmpty()) throw new IllegalArgumentException("The ZIP does not contain any publishable files.");
        String rootFolder = commonRoot(files);
        Set<String> projectFiles = new HashSet<>();
        for (String file : files) {
            String path = strip(file, rootFolder);
            if (!buildOutput(path)) projectFiles.add(path);
        }
        if (projectFiles.isEmpty()) throw new IllegalArgumentException("The ZIP does not contain any publishable files.");
        Path destination = root.resolve(projectId + ".zip").normalize();
        if (!destination.startsWith(root)) throw new IllegalArgumentException("Invalid project path.");
        Files.createDirectories(root);
        try (InputStream source = upload.getInputStream()) { Files.copy(source, destination); }
        return new StoredArchive(destination, Set.copyOf(projectFiles));
    }

    public static String safeName(String name) {
        String normalized = name.replace('\\', '/');
        if (normalized.isBlank() || normalized.indexOf('\0') >= 0) throw new IllegalArgumentException("The ZIP contains an invalid path.");
        if (normalized.startsWith("/") || normalized.matches("^[A-Za-z]:.*")) throw new IllegalArgumentException("The ZIP contains an absolute path.");
        for (String part : normalized.split("/")) if (part.equals("..") || part.equals(".")) throw new IllegalArgumentException("The ZIP contains an unsafe path.");
        return normalized;
    }

    public static boolean ignored(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        String[] parts = lower.split("/");
        String file = parts[parts.length - 1];
        for (int i = 0; i < parts.length - 1; i++)
            if (parts[i].equals(".git") || JUNK_DIRECTORIES.contains(parts[i])) return true;
        return file.equals(".git") || JUNK_FILES.contains(file) || file.startsWith("._")
                || (file.startsWith(".env") && !file.equals(".env.example"))
                || lower.endsWith(".pem") || lower.endsWith(".key") || lower.endsWith(".p12") || lower.endsWith(".jks");
    }

    /** True for build output at the project root, e.g. target/app.jar; expects a root-stripped path. */
    public static boolean buildOutput(String projectPath) {
        int slash = projectPath.indexOf('/');
        return slash > 0 && BUILD_OUTPUT.contains(projectPath.substring(0, slash).toLowerCase(java.util.Locale.ROOT));
    }

    /** Returns "folder/" when every file lives under the same single top-level folder, otherwise "". */
    public static String commonRoot(Collection<String> files) {
        String root = null;
        for (String file : files) {
            int slash = file.indexOf('/');
            if (slash < 0) return "";
            String first = file.substring(0, slash + 1);
            if (root == null) root = first;
            else if (!root.equals(first)) return "";
        }
        return root == null ? "" : root;
    }

    public static String strip(String path, String root) {
        return !root.isEmpty() && path.startsWith(root) ? path.substring(root.length()) : path;
    }

    public static boolean executable(String path) {
        String file = path.substring(path.lastIndexOf('/') + 1);
        return file.equals("mvnw") || file.equals("gradlew") || file.endsWith(".sh");
    }
}
