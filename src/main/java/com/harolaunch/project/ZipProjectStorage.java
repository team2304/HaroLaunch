package com.harolaunch.project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/** Keeps the uploaded archives on disk. */
@Component
public class ZipProjectStorage {
    private final Path root;

    public ZipProjectStorage(@Value("${harolaunch.storage-root:./data/projects}") String root) {
        this.root = Path.of(root).toAbsolutePath().normalize();
    }

    /** Stores an upload after checking that every project file in it can be read. A refused upload leaves nothing behind. */
    public Path store(MultipartFile upload, UUID id) throws IOException {
        String filename = upload.getOriginalFilename();
        if (upload.isEmpty() || filename == null || !filename.regionMatches(true, filename.length() - 4, ".zip", 0, 4))
            throw new IllegalArgumentException("Upload a non-empty ZIP archive.");
        Files.createDirectories(root);
        Path destination = root.resolve(id + ".zip");
        try {
            upload.transferTo(destination.toFile()); // moves the file the server already received instead of copying it
            try (ProjectArchive archive = ProjectArchive.open(destination)) { archive.verify(); }
            return destination;
        } catch (IOException | RuntimeException exception) {
            delete(destination);
            throw exception;
        }
    }

    public void delete(Path archive) throws IOException { Files.deleteIfExists(archive); }
}
