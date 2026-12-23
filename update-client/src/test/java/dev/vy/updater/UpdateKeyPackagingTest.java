package dev.vy.updater;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

class UpdateKeyPackagingTest {
    private static final String KEY_PATH = "dev/vy/updater/update-public-key.txt";
    private static final String PRODUCTION_FINGERPRINT = "afc5da775577b1258772a0d7e4005a459c385e987737f7a81f89326db856d977";

    @Test
    void libraryAndInstallationWorkerUseTheProductionKey() throws Exception {
        byte[] expected = UpdateManifest.trustedKey().getEncoded();
        assertEquals(PRODUCTION_FINGERPRINT,
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(expected)));

        Path libraryPath = Path.of(System.getProperty("updaterLibraryJar"));
        try (var library = new ZipFile(libraryPath.toFile())) {
            var libraryKey = library.getEntry(KEY_PATH);
            assertNotNull(libraryKey, "Bundled updater key is missing");
            try (var in = library.getInputStream(libraryKey)) {
                assertArrayEquals(expected, decodeKey(in.readAllBytes()));
            }

            var workerJar = library.getEntry("dev/vy/updater/worker.jar");
            assertNotNull(workerJar, "Installation worker is missing");
            byte[] workerKey = null;
            try (var worker = new ZipInputStream(library.getInputStream(workerJar))) {
                for (var entry = worker.getNextEntry(); entry != null; entry = worker.getNextEntry()) {
                    if (KEY_PATH.equals(entry.getName())) {
                        assertNull(workerKey, "Duplicate installation worker key");
                        workerKey = decodeKey(worker.readAllBytes());
                    }
                }
            }
            assertNotNull(workerKey, "Installation worker key is missing");
            assertArrayEquals(expected, workerKey);
        }
    }

    private static byte[] decodeKey(byte[] contents) {
        return Base64.getDecoder().decode(new String(contents, StandardCharsets.UTF_8).trim());
    }
}
