package com.harolaunch.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import com.harolaunch.support.Zips;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

class ZipProjectStorageTest {
    @TempDir Path root;
    private ZipProjectStorage storage;

    @BeforeEach
    void setUp() { storage = new ZipProjectStorage(root.toString()); }

    private static MockMultipartFile upload(String filename, byte[] content) {
        return new MockMultipartFile("file", filename, "application/zip", content);
    }

    @Test
    void storesTheUploadUnchanged() throws Exception {
        byte[] zip = Zips.of("myapp/pom.xml", "<project/>", "myapp/node_modules/x.js", "x");
        Path stored = storage.store(upload("myapp.zip", zip), UUID.randomUUID());
        assertThat(stored).startsWith(root).hasBinaryContent(zip);
    }

    @Test
    void refusedUploadLeavesNothingBehind() {
        for (byte[] zip : new byte[][]{"not a zip".getBytes(), Zips.of("../evil", "x"), new Zips.Raw().unreadable("index.html").build()})
            assertThatThrownBy(() -> storage.store(upload("x.zip", zip), UUID.randomUUID())).isInstanceOf(IllegalArgumentException.class);
        assertThat(root).isEmptyDirectory();
    }

    @Test
    void refusesEmptyAndNonZipFiles() {
        byte[] zip = Zips.of("index.html", "x");
        assertThatThrownBy(() -> storage.store(upload("x.zip", new byte[0]), UUID.randomUUID())).hasMessageContaining("ZIP");
        assertThatThrownBy(() -> storage.store(upload("x.rar", zip), UUID.randomUUID())).hasMessageContaining("ZIP");
        assertThatThrownBy(() -> storage.store(upload(null, zip), UUID.randomUUID())).hasMessageContaining("ZIP");
    }

    @Test
    void acceptsAnUpperCaseExtensionInEveryLocale() throws Exception {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr")); // "ZIP" in lower case is "zıp" in Turkish
            assertThat(storage.store(upload("PROJECT.ZIP", Zips.of("index.html", "x")), UUID.randomUUID())).exists();
        } finally { Locale.setDefault(before); }
    }

    @Test
    void deletesAnArchive() throws Exception {
        Path stored = storage.store(upload("x.zip", Zips.of("index.html", "x")), UUID.randomUUID());
        storage.delete(stored);
        assertThat(stored).doesNotExist();
        storage.delete(stored); // already gone: nothing to do
    }
}
