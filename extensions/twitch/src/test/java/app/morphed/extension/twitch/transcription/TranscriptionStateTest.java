package app.morphed.extension.twitch.transcription;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class TranscriptionStateTest {
    @Test
    public void percentClampsProperly() {
        assertEquals(0, TranscriptionState.percentOf(0, 0));
        assertEquals(0, TranscriptionState.percentOf(-50, 100));
        assertEquals(0, TranscriptionState.percentOf(0, 100));
        assertEquals(42, TranscriptionState.percentOf(42, 100));
        assertEquals(100, TranscriptionState.percentOf(100, 100));
        assertEquals(100, TranscriptionState.percentOf(250, 100));
    }

    @Test
    public void stateFactoriesFormatExpectedText() {
        TranscriptionState dl = TranscriptionState.downloading(50L * 1024 * 1024, 200L * 1024 * 1024, "encoder");
        assertEquals(TranscriptionState.Phase.DOWNLOADING, dl.phase);
        assertEquals(25, dl.percent);
        assertEquals("Downloading 25%", dl.status);
        assertEquals("encoder (50 / 200 MB)", dl.detail);
        assertFalse(dl.error);

        TranscriptionState vod = TranscriptionState.waiting(true);
        assertEquals("Live streams only", vod.status);
        assertFalse(vod.error);

        TranscriptionState err = TranscriptionState.error("Native library load failed", "dlopen failed");
        assertEquals(TranscriptionState.Phase.ERROR, err.phase);
        assertEquals("Native library load failed", err.status);
        assertEquals("dlopen failed", err.detail);
        assertTrue(err.error);
    }

    @Test
    public void selectsFirstSupportedAbi() {
        assertEquals("arm64-v8a", ModelAssets.selectAbi(new String[]{"arm64-v8a", "armeabi-v7a"}));
        assertEquals("armeabi-v7a", ModelAssets.selectAbi(new String[]{"mips64", "armeabi-v7a"}));
        assertNull(ModelAssets.selectAbi(new String[]{"riscv64"}));
        assertNull(ModelAssets.selectAbi(new String[0]));
        assertNull(ModelAssets.selectAbi(null));
    }

    @Test
    public void extractsAndVerifiesNativeLibFromAarAndRejectsHashMismatch() throws Exception {
        File tmpDir = Files.createTempDirectory("live-transcribe-test").toFile();
        try {
            byte[] fakeSo = "ELF-fake-native-library-bytes".getBytes(StandardCharsets.UTF_8);
            String hash = ModelAssets.sha256Of(fakeSo);

            File aar = new File(tmpDir, "test.aar");
            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(aar))) {
                zos.putNextEntry(new ZipEntry("jni/arm64-v8a/libsherpa-onnx-jni.so"));
                zos.write(fakeSo);
                zos.closeEntry();
            }

            File outDir = new File(tmpDir, "out");
            ModelAssets.NativeLibSpec goodSpec = new ModelAssets.NativeLibSpec(
                    "libsherpa-onnx-jni.so",
                    "jni/arm64-v8a/libsherpa-onnx-jni.so",
                    fakeSo.length,
                    hash
            );
            ModelAssets.extractNativeLibsFromAar(aar, outDir, Collections.singletonList(goodSpec), new AtomicBoolean(false));

            File extracted = new File(outDir, "libsherpa-onnx-jni.so");
            assertTrue(extracted.isFile());
            assertTrue(ModelAssets.verifyFile(extracted, fakeSo.length, hash));
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(extracted.toPath());
            assertFalse("extracted .so should not have owner write permission",
                    perms.contains(PosixFilePermission.OWNER_WRITE));

            // Hash mismatch must throw and not leave a broken file in a fresh dir.
            File badDir = new File(tmpDir, "bad");
            ModelAssets.NativeLibSpec badSpec = new ModelAssets.NativeLibSpec(
                    "libsherpa-onnx-jni.so",
                    "jni/arm64-v8a/libsherpa-onnx-jni.so",
                    fakeSo.length,
                    "0000000000000000000000000000000000000000000000000000000000000000"
            );
            try {
                ModelAssets.extractNativeLibsFromAar(aar, badDir, Collections.singletonList(badSpec), new AtomicBoolean(false));
                fail("Expected IOException on SHA-256 mismatch");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("SHA-256 mismatch"));
            }
            assertFalse(new File(badDir, "libsherpa-onnx-jni.so").exists());
        } finally {
            deleteRecursively(tmpDir);
        }
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        f.setWritable(true);
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursively(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
