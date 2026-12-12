package app.morphed.extension.twitch.transcription;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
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

        TranscriptionState idle = TranscriptionState.idle();
        assertEquals(TranscriptionState.Phase.IDLE, idle.phase);
        assertEquals("Standby", idle.status);
        assertFalse(idle.error);
    }

    @Test
    public void diskSpaceAndContentLengthChecksRejectBadInputs() throws Exception {
        ModelAssets.checkAvailableSpace(500L * 1024 * 1024, 250L * 1024 * 1024);
        try {
            ModelAssets.checkAvailableSpace(100L * 1024 * 1024, 250L * 1024 * 1024);
            fail("Expected IOException for insufficient storage space");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("storage space"));
            assertEquals("Not enough storage", LiveTranscription.errorSummary(expected));
        }

        ModelAssets.validateContentLength("model.onnx", 1024L, 1024L);
        ModelAssets.validateContentLength("model.onnx", 1024L, -1L);
        try {
            ModelAssets.validateContentLength("model.onnx", 1024L, 2048L);
            fail("Expected IOException on Content-Length mismatch");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("Content-Length"));
        }
    }

    @Test
    public void copyBoundedAndHashEnforcesSizeLimitAndCancellation() throws Exception {
        File tmpDir = Files.createTempDirectory("live-transcribe-bound").toFile();
        try {
            byte[] payload = "0123456789abcdef".getBytes(StandardCharsets.UTF_8);
            File exactDest = new File(tmpDir, "exact.tmp");
            String hash = ModelAssets.copyBoundedAndHash(
                    new ByteArrayInputStream(payload), exactDest, payload.length, "test.bin",
                    new AtomicBoolean(false), null);
            assertEquals(ModelAssets.sha256Of(payload), hash);
            assertEquals(payload.length, exactDest.length());

            // Oversized stream must abort before writing excess bytes.
            byte[] oversized = new byte[128];
            File overDest = new File(tmpDir, "over.tmp");
            try {
                ModelAssets.copyBoundedAndHash(
                        new ByteArrayInputStream(oversized), overDest, 64L, "test.bin",
                        new AtomicBoolean(false), null);
                fail("Expected IOException when stream exceeds expected size");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("exceeded expected size"));
                assertTrue("must not write beyond cap", overDest.length() <= 64L);
            }

            // Truncated stream must also fail.
            File shortDest = new File(tmpDir, "short.tmp");
            try {
                ModelAssets.copyBoundedAndHash(
                        new ByteArrayInputStream(new byte[10]), shortDest, 64L, "test.bin",
                        new AtomicBoolean(false), null);
                fail("Expected IOException on truncated stream");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("Unexpected size"));
            }

            // Pre-cancelled signal must throw CancelledException.
            File cancelDest = new File(tmpDir, "cancel.tmp");
            try {
                ModelAssets.copyBoundedAndHash(
                        new ByteArrayInputStream(payload), cancelDest, payload.length, "test.bin",
                        new AtomicBoolean(true), null);
                fail("Expected CancelledException");
            } catch (ModelAssets.CancelledException expected) {
                // expected
            }
        } finally {
            deleteRecursively(tmpDir);
        }
    }

    @Test
    public void verifiedStampCachePersistsAndInvalidatesOnChange() throws Exception {
        File tmpDir = Files.createTempDirectory("live-transcribe-cache").toFile();
        try {
            byte[] data = "cached-model-content".getBytes(StandardCharsets.UTF_8);
            String sha = ModelAssets.sha256Of(data);
            File f = new File(tmpDir, "tokens.txt");
            Files.write(f.toPath(), data);

            // verifyFile must respect cancellation
            try {
                ModelAssets.verifyFile(f, data.length, sha, new AtomicBoolean(true));
                fail("Expected CancelledException from verifyFile");
            } catch (ModelAssets.CancelledException expected) {
                // expected
            }

            Map<String, ModelAssets.VerifiedStamp> cache = new LinkedHashMap<>();
            cache.put("tokens.txt", new ModelAssets.VerifiedStamp(f.length(), f.lastModified(), sha));
            ModelAssets.saveVerifiedCache(tmpDir, cache);

            Map<String, ModelAssets.VerifiedStamp> loaded = ModelAssets.loadVerifiedCache(tmpDir);
            assertTrue(ModelAssets.matchesStamp(loaded.get("tokens.txt"), f, data.length, sha));
            assertFalse("wrong sha must invalidate stamp",
                    ModelAssets.matchesStamp(loaded.get("tokens.txt"), f, data.length, "0000"));
            assertFalse("wrong size must invalidate stamp",
                    ModelAssets.matchesStamp(loaded.get("tokens.txt"), f, data.length + 1, sha));
            assertTrue(f.setLastModified(f.lastModified() + 5000L));
            assertFalse("mtime change must invalidate stamp",
                    ModelAssets.matchesStamp(loaded.get("tokens.txt"), f, data.length, sha));
        } finally {
            deleteRecursively(tmpDir);
        }
    }

    @Test
    public void decodeSegmentFailureThresholdAllowsTransientErrors() {
        RuntimeException transientErr = new RuntimeException("bad frame");
        assertFalse(LiveTranscription.shouldAbortDecode(transientErr, 1));
        assertFalse(LiveTranscription.shouldAbortDecode(transientErr, LiveTranscription.MAX_CONSECUTIVE_DECODE_FAILURES - 1));
        assertTrue(LiveTranscription.shouldAbortDecode(transientErr, LiveTranscription.MAX_CONSECUTIVE_DECODE_FAILURES));
        assertTrue(LiveTranscription.shouldAbortDecode(new OutOfMemoryError("oom"), 1));
        assertTrue(LiveTranscription.shouldAbortDecode(new UnsatisfiedLinkError("jni"), 1));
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
