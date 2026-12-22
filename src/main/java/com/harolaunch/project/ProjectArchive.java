package com.harolaunch.project;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * An uploaded ZIP seen as the files that make up the project: dependencies, build output, editor files and secrets are
 * left out, and a single top-level folder is removed. Left-out entries are never unpacked, so a ZIP with a large
 * node_modules folder costs no more than one without.
 */
public final class ProjectArchive implements AutoCloseable {
    private static final int MAX_FILES = 5000;           // project files kept after filtering
    private static final int MAX_ENTRIES = 200_000;      // everything in the archive, including skipped folders
    private static final long MAX_UNPACKED_BYTES = 250L * 1024 * 1024;
    private static final int MAX_TEXT_BYTES = 1024 * 1024;

    /** Skipped wherever they appear: dependencies, caches, editor and system metadata, private keys. */
    private static final Set<String> SKIPPED_FOLDERS = Set.of("node_modules", "bower_components", ".venv", "venv", "__pycache__",
            ".pytest_cache", ".mypy_cache", ".ruff_cache", ".tox", ".ipynb_checkpoints", ".gradle", ".next", ".nuxt", ".svelte-kit",
            ".angular", ".turbo", ".parcel-cache", ".dart_tool", ".terraform", ".idea", ".vscode", ".vs", ".git", ".svn", ".hg",
            "__macosx", ".ssh", ".aws", ".gnupg");
    /** Skipped at the project root and next to a build file, so source packages named "build" or "out" survive. */
    private static final Set<String> BUILD_OUTPUT = Set.of("target", "dist", "build", "out", "coverage");
    private static final Set<String> BUILD_FILES = Set.of("pom.xml", "build.gradle", "build.gradle.kts", "package.json");
    private static final Set<String> SKIPPED_FILES = Set.of(".git", ".ds_store", "thumbs.db", "desktop.ini",
            "id_rsa", "id_dsa", "id_ecdsa", "id_ed25519", ".git-credentials", ".netrc", "_netrc", ".pypirc", ".htpasswd");
    private static final List<String> SECRET_SUFFIXES = List.of(".pem", ".key", ".p12", ".pfx", ".jks", ".keystore", ".ppk");
    private static final Set<String> EXAMPLE_ENVIRONMENTS = Set.of(".env.example", ".env.sample", ".env.template", ".env.dist");

    private final ZipFile zip;
    private final SortedMap<String, ZipEntry> files;

    private ProjectArchive(ZipFile zip) {
        this.zip = zip;
        this.files = projectFiles(zip);
    }

    /** Opens an archive and checks its table of contents. Problems the user can fix are {@link IllegalArgumentException}s. */
    public static ProjectArchive open(Path path) throws IOException {
        if (!Files.isRegularFile(path)) throw new IllegalArgumentException("The uploaded archive is missing from storage. Upload the project again.");
        ZipFile zip = openZip(path);
        try { return new ProjectArchive(zip); }
        catch (RuntimeException exception) { zip.close(); throw exception; }
    }

    private static ZipFile openZip(Path path) throws IOException {
        try { return new ZipFile(path.toFile(), StandardCharsets.UTF_8); }
        catch (ZipException notUtf8) {
            // Names without the UTF-8 flag are in the original DOS encoding; older Windows versions still write them.
            try { return new ZipFile(path.toFile(), Charset.forName("IBM437")); }
            catch (ZipException exception) {
                throw new IllegalArgumentException(String.valueOf(exception.getMessage()).contains("encrypted")
                        ? "The ZIP is protected with a password. Create one without a password and upload it again."
                        : "The file is not a ZIP archive, or it is damaged. Create the ZIP again and retry.");
            }
        }
    }

    private static SortedMap<String, ZipEntry> projectFiles(ZipFile zip) {
        if (zip.size() > MAX_ENTRIES) throw new IllegalArgumentException("The ZIP contains too many entries.");
        Map<String, ZipEntry> kept = new TreeMap<>();
        for (ZipEntry entry : Collections.list(zip.entries())) {
            String path = safePath(entry.getName());
            if (path.isEmpty() || path.endsWith("/") || skipped(path)) continue;
            if (kept.put(path, entry) != null) throw new IllegalArgumentException("The ZIP contains duplicate file paths.");
        }
        String root = commonRoot(kept.keySet());
        Set<String> moduleFolders = new HashSet<>(Set.of(""));
        for (String path : kept.keySet())
            if (BUILD_FILES.contains(fileName(path))) moduleFolders.add(folder(path.substring(root.length())));

        SortedMap<String, ZipEntry> files = new TreeMap<>();
        long unpacked = 0;
        for (var file : kept.entrySet()) {
            String path = file.getKey().substring(root.length());
            if (buildOutput(path, moduleFolders)) continue;
            files.put(path, file.getValue());
            unpacked += file.getValue().getSize();
        }
        if (files.isEmpty()) throw new IllegalArgumentException("The ZIP does not contain any publishable files.");
        if (files.size() > MAX_FILES) throw new IllegalArgumentException("The project contains more than 5,000 files.");
        if (unpacked > MAX_UNPACKED_BYTES) throw new IllegalArgumentException("The uncompressed project exceeds 250 MB.");
        return files;
    }

    /** Paths of all project files, relative to the project root and sorted. */
    public Set<String> files() { return Collections.unmodifiableSet(files.keySet()); }

    public long size(String file) { return files.get(file).getSize(); }

    public byte[] read(String file) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream((int) size(file));
        unpack(file, bytes);
        return bytes.toByteArray();
    }

    /** The content of a text file, or "" when it does not exist or is too large to be a source file. */
    public String text(String file) throws IOException {
        return files.containsKey(file) && size(file) <= MAX_TEXT_BYTES ? decode(read(file)) : "";
    }

    /** Unpacks every project file once, so that a damaged archive is refused at upload and not when publishing. */
    public void verify() throws IOException {
        for (String file : files.keySet()) unpack(file, OutputStream.nullOutputStream());
    }

    /** Compares the data with the announced size and checksum, and stops as soon as there is more than announced. */
    private void unpack(String file, OutputStream target) throws IOException {
        ZipEntry entry = files.get(file);
        CRC32 checksum = new CRC32();
        long size = 0;
        byte[] buffer = new byte[1 << 15];
        try (InputStream source = zip.getInputStream(entry)) {
            for (int read; size <= entry.getSize() && (read = source.read(buffer)) != -1; size += read) {
                checksum.update(buffer, 0, read);
                target.write(buffer, 0, read);
            }
        } catch (IOException exception) { size = -1; }
        if (size != entry.getSize() || checksum.getValue() != entry.getCrc())
            throw new IllegalArgumentException("The ZIP is damaged: " + file + " cannot be read. Create the ZIP again and retry.");
    }

    @Override
    public void close() throws IOException { zip.close(); }

    /** Windows tools write UTF-16 ("command > file" in Windows PowerShell) and Windows-1252 as well as UTF-8. */
    private static String decode(byte[] bytes) {
        if (bytes.length >= 2 && ((bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xfe) || (bytes[0] == (byte) 0xfe && bytes[1] == (byte) 0xff)))
            return new String(bytes, StandardCharsets.UTF_16);
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            return text.startsWith("\uFEFF") ? text.substring(1) : text;
        } catch (CharacterCodingException exception) { return new String(bytes, Charset.forName("windows-1252")); }
    }

    // ---- paths -----------------------------------------------------------------------------------------------------

    /** Forward slashes, no "." parts, and never a path that could leave the project. Folders keep their final slash. */
    private static String safePath(String name) {
        String path = name.replace('\\', '/');
        if (path.startsWith("/") || path.matches("^[A-Za-z]:.*")) throw new IllegalArgumentException("The ZIP contains an absolute path.");
        List<String> parts = new ArrayList<>();
        for (String part : path.split("/")) {
            if (part.equals("..") || part.indexOf('\0') >= 0) throw new IllegalArgumentException("The ZIP contains an unsafe path.");
            if (!part.isEmpty() && !part.equals(".")) parts.add(part);
        }
        return String.join("/", parts) + (path.endsWith("/") && !parts.isEmpty() ? "/" : "");
    }

    private static boolean skipped(String path) {
        String[] parts = path.toLowerCase(Locale.ROOT).split("/");
        String file = parts[parts.length - 1];
        for (int i = 0; i < parts.length - 1; i++) if (SKIPPED_FOLDERS.contains(parts[i])) return true;
        return SKIPPED_FILES.contains(file) || file.startsWith("._")
                || (file.startsWith(".env") && !EXAMPLE_ENVIRONMENTS.contains(file))
                || SECRET_SUFFIXES.stream().anyMatch(file::endsWith);
    }

    private static boolean buildOutput(String path, Set<String> moduleFolders) {
        for (String module : moduleFolders) {
            int end = path.indexOf('/', module.length());
            if (end > 0 && path.startsWith(module) && BUILD_OUTPUT.contains(path.substring(module.length(), end).toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    /** "folder/" when every file lives under the same single top-level folder, otherwise "". */
    private static String commonRoot(Collection<String> files) {
        String root = null;
        for (String file : files) {
            int slash = file.indexOf('/');
            if (slash < 0 || (root != null && !file.startsWith(root))) return "";
            root = file.substring(0, slash + 1);
        }
        return root == null ? "" : root;
    }

    /** The folder part including its final slash, or "" for a file at the root. */
    static String folder(String path) { return path.substring(0, path.lastIndexOf('/') + 1); }

    static String fileName(String path) { return path.substring(path.lastIndexOf('/') + 1); }
}
