package app.morphed.extension.twitch.transcription;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Pinned model and native library assets for Live transcription, plus streaming HTTPS download,
 * SHA-256 verification, and AAR {@code .so} extraction.
 *
 * <p>Every downloaded artifact is pinned by exact URL and SHA-256. Files are written to a temporary
 * path, hashed incrementally, and atomically promoted only on an exact hash match.
 */
public final class ModelAssets {
    public static final String ASSET_DIR_NAME = "live_transcription_v1";

    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_REDIRECTS = 8;
    private static final int IO_BUFFER_BYTES = 65_536;

    // Official sherpa-onnx v2.0.4 Android AAR (static-linked ONNX Runtime: single self-contained .so for arm64/armv7/x86_64).
    public static final Artifact SHERPA_AAR = new Artifact(
            "sherpa-onnx-static-link-onnxruntime-2.0.4.aar",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar",
            42_083_962L,
            "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087"
    );

    // Official sherpa-onnx Silero VAD model.
    public static final Artifact SILERO_VAD = new Artifact(
            "silero_vad.onnx",
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
            643_537L,
            "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"
    );

    // ReazonSpeech Japanese Zipformer (35k hours, int8 encoder + fp32 decoder/joiner + tokens),
    // commit-pinned HuggingFace mirror for direct per-file HTTPS download (avoids 680 MB tar.bz2).
    private static final String REAZON_BASE =
            "https://huggingface.co/DeL-TaiseiOzaki/sherpa-onnx-zipformer-ja-reazonspeech-2024-08-01/resolve/"
                    + "13b45961a89ff3633ea9028d7701054268921d50/";

    public static final Artifact ENCODER = new Artifact(
            "encoder-epoch-99-avg-1.int8.onnx",
            REAZON_BASE + "encoder-epoch-99-avg-1.int8.onnx",
            154_670_139L,
            "2c7bd08a8a99f9ddd0d9e458456577b1f6279214e51426f114f9eced44c54e1d"
    );

    public static final Artifact DECODER = new Artifact(
            "decoder-epoch-99-avg-1.onnx",
            REAZON_BASE + "decoder-epoch-99-avg-1.onnx",
            11_767_836L,
            "58b18211ae06265466bfa17172dab574df94f76c8bcb61a3640c28ba860e4124"
    );

    public static final Artifact JOINER = new Artifact(
            "joiner-epoch-99-avg-1.onnx",
            REAZON_BASE + "joiner-epoch-99-avg-1.onnx",
            10_720_115L,
            "d38a81d1191c9ed6de6a1719503692e07e3e973e2364adde0abae5eaaded1174"
    );

    public static final Artifact TOKENS = new Artifact(
            "tokens.txt",
            REAZON_BASE + "tokens.txt",
            45_754L,
            "2c3ac659818a48a0c04010e0593bbc4d7c8a24a054340b01131499c05fd52def"
    );

    public static final Artifact[] MODEL_ARTIFACTS = {
            TOKENS, SILERO_VAD, DECODER, JOINER, ENCODER
    };

    /** Pinned native library entries inside {@link #SHERPA_AAR} per Android ABI. */
    public static final Map<String, List<NativeLibSpec>> ABI_LIBS = buildAbiLibs();

    private static Map<String, List<NativeLibSpec>> buildAbiLibs() {
        Map<String, List<NativeLibSpec>> map = new LinkedHashMap<>();
        map.put("arm64-v8a", Collections.singletonList(new NativeLibSpec(
                "libsherpa-onnx-jni.so",
                "jni/arm64-v8a/libsherpa-onnx-jni.so",
                26_528_000L,
                "98d8000a40d5593fe0d1d9f513d6ef383c10a912a000a2158fd0869058d981bd"
        )));
        map.put("armeabi-v7a", Collections.singletonList(new NativeLibSpec(
                "libsherpa-onnx-jni.so",
                "jni/armeabi-v7a/libsherpa-onnx-jni.so",
                18_062_344L,
                "b0a7362fcb2b2f79a039ec2a772d15de560ba164012d9a550352864b3e1cea5f"
        )));
        map.put("x86_64", Collections.singletonList(new NativeLibSpec(
                "libsherpa-onnx-jni.so",
                "jni/x86_64/libsherpa-onnx-jni.so",
                29_830_352L,
                "65f8f33f2631888a35a740fed1fb7f1ef561eca5e40288d0fcc799f77be91a61"
        )));
        // x86 in the static AAR still links libonnxruntime.so dynamically: load libonnxruntime.so first.
        List<NativeLibSpec> x86 = new ArrayList<>();
        x86.add(new NativeLibSpec(
                "libonnxruntime.so",
                "jni/x86/libonnxruntime.so",
                26_491_148L,
                "fcb6cd80415f7951e58fdd8158a238946dce3710d5fee492b67174d5131f9eee"
        ));
        x86.add(new NativeLibSpec(
                "libsherpa-onnx-jni.so",
                "jni/x86/libsherpa-onnx-jni.so",
                7_930_140L,
                "139e494f116d65b691d628c6a618c2f531caffe74dddd70693d0bfd506f9e54d"
        ));
        map.put("x86", Collections.unmodifiableList(x86));
        return Collections.unmodifiableMap(map);
    }

    public static final class Artifact {
        public final String fileName;
        public final String url;
        public final long sizeBytes;
        public final String sha256;

        public Artifact(String fileName, String url, long sizeBytes, String sha256) {
            this.fileName = fileName;
            this.url = url;
            this.sizeBytes = sizeBytes;
            this.sha256 = sha256.toLowerCase(Locale.ROOT);
        }
    }

    public static final class NativeLibSpec {
        public final String fileName;
        public final String zipEntry;
        public final long sizeBytes;
        public final String sha256;

        public NativeLibSpec(String fileName, String zipEntry, long sizeBytes, String sha256) {
            this.fileName = fileName;
            this.zipEntry = zipEntry;
            this.sizeBytes = sizeBytes;
            this.sha256 = sha256.toLowerCase(Locale.ROOT);
        }
    }

    public interface ProgressListener {
        void onProgress(long doneBytes, long totalBytes, String currentFile);
    }

    public static final class CancelledException extends IOException {
        public CancelledException() {
            super("Download cancelled");
        }
    }

    private ModelAssets() {
    }

    /** Picks the highest-priority ABI supported by both this device and {@link #SHERPA_AAR}. */
    public static String selectAbi(String[] supportedAbis) {
        if (supportedAbis == null) return null;
        for (String abi : supportedAbis) {
            if (abi != null && ABI_LIBS.containsKey(abi)) return abi;
        }
        return null;
    }

    /** Total bytes across all model files (plus the AAR when native libs are not pre-installed). */
    public static long totalDownloadBytes(boolean includeNativeAar) {
        long total = includeNativeAar ? SHERPA_AAR.sizeBytes : 0L;
        for (Artifact artifact : MODEL_ARTIFACTS) {
            total += artifact.sizeBytes;
        }
        return total;
    }

    public static File nativeLibDir(File baseDir, String abi) {
        return new File(new File(baseDir, "jni"), abi);
    }

    /** Quick file-size existence check (non-blocking, suitable for UI status before starting a download). */
    public static boolean looksReady(File baseDir, String abi, boolean nativePreloaded) {
        if (baseDir == null || !baseDir.isDirectory()) return false;
        for (Artifact artifact : MODEL_ARTIFACTS) {
            File f = new File(baseDir, artifact.fileName);
            if (!f.isFile() || f.length() != artifact.sizeBytes) return false;
        }
        if (!nativePreloaded) {
            if (abi == null || !ABI_LIBS.containsKey(abi)) return false;
            File libDir = nativeLibDir(baseDir, abi);
            for (NativeLibSpec lib : ABI_LIBS.get(abi)) {
                File f = new File(libDir, lib.fileName);
                if (!f.isFile() || f.length() != lib.sizeBytes) return false;
            }
        }
        return true;
    }

    /** Verifies every model file (and extracted native libs if needed) with SHA-256. */
    public static boolean allVerified(File baseDir, String abi, boolean nativePreloaded) throws IOException {
        if (!looksReady(baseDir, abi, nativePreloaded)) return false;
        for (Artifact artifact : MODEL_ARTIFACTS) {
            if (!verifyFile(new File(baseDir, artifact.fileName), artifact.sizeBytes, artifact.sha256)) {
                return false;
            }
        }
        if (!nativePreloaded) {
            File libDir = nativeLibDir(baseDir, abi);
            for (NativeLibSpec lib : ABI_LIBS.get(abi)) {
                if (!verifyFile(new File(libDir, lib.fileName), lib.sizeBytes, lib.sha256)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Ensures all pinned model files and (unless {@code nativePreloaded}) the ABI's native library
     * files are downloaded, SHA-256 verified, and ready on disk. Already-verified files are skipped.
     */
    public static void ensureReady(
            File baseDir,
            String abi,
            boolean nativePreloaded,
            AtomicBoolean cancelled,
            ProgressListener progress) throws IOException {
        if (!baseDir.isDirectory() && !baseDir.mkdirs()) {
            throw new IOException("Cannot create storage directory: " + baseDir);
        }
        if (!nativePreloaded && (abi == null || !ABI_LIBS.containsKey(abi))) {
            throw new IOException("Unsupported device CPU architecture (ABI: " + abi + ")");
        }

        boolean needNative = !nativePreloaded && !nativeLibsVerified(baseDir, abi);
        long totalBytes = 0L;
        if (needNative) totalBytes += SHERPA_AAR.sizeBytes;
        List<Artifact> missingModels = new ArrayList<>();
        for (Artifact artifact : MODEL_ARTIFACTS) {
            File target = new File(baseDir, artifact.fileName);
            if (!verifyFile(target, artifact.sizeBytes, artifact.sha256)) {
                missingModels.add(artifact);
                totalBytes += artifact.sizeBytes;
            }
        }

        long completedBefore = 0L;

        if (needNative) {
            checkCancelled(cancelled);
            File aarTmp = new File(baseDir, SHERPA_AAR.fileName + ".tmp");
            try {
                final long baseDone = completedBefore;
                final long grandTotal = totalBytes;
                downloadAndVerify(SHERPA_AAR, aarTmp, cancelled, written -> {
                    if (progress != null) progress.onProgress(baseDone + written, grandTotal, "sherpa-onnx runtime");
                });
                extractNativeLibsFromAar(aarTmp, nativeLibDir(baseDir, abi), ABI_LIBS.get(abi), cancelled);
                completedBefore += SHERPA_AAR.sizeBytes;
            } finally {
                // Remove the temporary AAR once the ABI's .so has been extracted & verified.
                deleteQuietly(aarTmp);
            }
        }

        for (Artifact artifact : missingModels) {
            checkCancelled(cancelled);
            File target = new File(baseDir, artifact.fileName);
            File tmp = new File(baseDir, artifact.fileName + ".tmp");
            final long baseDone = completedBefore;
            final long grandTotal = totalBytes;
            try {
                downloadAndVerify(artifact, tmp, cancelled, written -> {
                    if (progress != null) progress.onProgress(baseDone + written, grandTotal, artifact.fileName);
                });
                promoteFile(tmp, target);
                completedBefore += artifact.sizeBytes;
            } finally {
                deleteQuietly(tmp);
            }
        }

        if (progress != null && totalBytes > 0) {
            progress.onProgress(totalBytes, totalBytes, "");
        }
    }

    /** Returns the verified native library files in load order (dependencies first). */
    public static List<File> verifiedNativeLibs(File baseDir, String abi) throws IOException {
        List<NativeLibSpec> specs = abi == null ? null : ABI_LIBS.get(abi);
        if (specs == null) throw new IOException("Unsupported ABI: " + abi);
        File libDir = nativeLibDir(baseDir, abi);
        List<File> files = new ArrayList<>(specs.size());
        for (NativeLibSpec spec : specs) {
            File file = new File(libDir, spec.fileName);
            if (!verifyFile(file, spec.sizeBytes, spec.sha256)) {
                throw new IOException("Native library verification failed: " + spec.fileName);
            }
            // Mark read-only before System.load() for Android Safer Dynamic Code Loading compliance.
            file.setReadOnly();
            files.add(file);
        }
        return files;
    }

    static boolean nativeLibsVerified(File baseDir, String abi) throws IOException {
        List<NativeLibSpec> specs = abi == null ? null : ABI_LIBS.get(abi);
        if (specs == null) return false;
        File libDir = nativeLibDir(baseDir, abi);
        for (NativeLibSpec spec : specs) {
            if (!verifyFile(new File(libDir, spec.fileName), spec.sizeBytes, spec.sha256)) return false;
        }
        return true;
    }

    /**
     * Extracts the pinned {@code .so} entries for one ABI from a verified AAR archive, verifying each
     * extracted library's size and SHA-256 before atomically installing and marking read-only.
     */
    public static void extractNativeLibsFromAar(
            File aarFile,
            File targetDir,
            List<NativeLibSpec> specs,
            AtomicBoolean cancelled) throws IOException {
        if (!targetDir.isDirectory() && !targetDir.mkdirs()) {
            throw new IOException("Cannot create native library directory: " + targetDir);
        }
        Map<String, NativeLibSpec> byEntry = new LinkedHashMap<>();
        for (NativeLibSpec spec : specs) {
            byEntry.put(spec.zipEntry, spec);
        }
        int extracted = 0;
        byte[] buf = new byte[IO_BUFFER_BYTES];
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(aarFile)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                checkCancelled(cancelled);
                NativeLibSpec spec = byEntry.get(entry.getName());
                if (spec == null) {
                    zis.closeEntry();
                    continue;
                }
                File finalFile = new File(targetDir, spec.fileName);
                File tmpFile = new File(targetDir, spec.fileName + ".tmp");
                // If an earlier copy was marked read-only, allow replacement.
                if (finalFile.exists()) finalFile.setWritable(true);
                try {
                    MessageDigest sha = sha256Digest();
                    long written = 0L;
                    try (FileOutputStream out = new FileOutputStream(tmpFile)) {
                        int n;
                        while ((n = zis.read(buf)) != -1) {
                            checkCancelled(cancelled);
                            out.write(buf, 0, n);
                            sha.update(buf, 0, n);
                            written += n;
                        }
                    }
                    String actualHash = toHex(sha.digest());
                    if (written != spec.sizeBytes || !spec.sha256.equals(actualHash)) {
                        throw new IOException("SHA-256 mismatch extracting " + spec.zipEntry
                                + " (expected " + spec.sha256 + ", got " + actualHash + ")");
                    }
                    promoteFile(tmpFile, finalFile);
                    finalFile.setReadOnly();
                    extracted++;
                } finally {
                    deleteQuietly(tmpFile);
                }
                zis.closeEntry();
            }
        }
        if (extracted != specs.size()) {
            throw new IOException("Missing native libraries in AAR (extracted " + extracted + "/" + specs.size() + ")");
        }
    }

    private interface BytesCallback {
        void onBytes(long written);
    }

    private static void downloadAndVerify(
            Artifact artifact,
            File destTmp,
            AtomicBoolean cancelled,
            BytesCallback callback) throws IOException {
        HttpURLConnection conn = openFollowingRedirects(artifact.url, cancelled);
        try {
            int status = conn.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + status + " downloading " + artifact.fileName);
            }
            MessageDigest sha = sha256Digest();
            byte[] buf = new byte[IO_BUFFER_BYTES];
            long written = 0L;
            long lastReport = 0L;
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream out = new FileOutputStream(destTmp)) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (cancelled != null && cancelled.get()) {
                        conn.disconnect();
                        throw new CancelledException();
                    }
                    out.write(buf, 0, n);
                    sha.update(buf, 0, n);
                    written += n;
                    if (callback != null && (written - lastReport >= 262_144L || written == artifact.sizeBytes)) {
                        lastReport = written;
                        callback.onBytes(written);
                    }
                }
            }
            String actualHash = toHex(sha.digest());
            if (!artifact.sha256.equals(actualHash)) {
                throw new IOException("SHA-256 mismatch for " + artifact.fileName
                        + " (expected " + artifact.sha256 + ", got " + actualHash + ")");
            }
            if (artifact.sizeBytes > 0 && written != artifact.sizeBytes) {
                throw new IOException("Unexpected size for " + artifact.fileName
                        + " (expected " + artifact.sizeBytes + ", got " + written + ")");
            }
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openFollowingRedirects(String urlStr, AtomicBoolean cancelled) throws IOException {
        String current = urlStr;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            checkCancelled(cancelled);
            URL url = new URL(current);
            if (!"https".equalsIgnoreCase(url.getProtocol())) {
                throw new IOException("Refusing non-HTTPS download URL: " + url.getProtocol());
            }
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", "TwitchMorphed-LiveTranscription/1.0");
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307 || code == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.isEmpty()) {
                    throw new IOException("Redirect without Location header from " + current);
                }
                current = new URL(url, location).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects downloading " + urlStr);
    }

    public static boolean verifyFile(File file, long expectedSize, String expectedSha256) throws IOException {
        if (file == null || !file.isFile()) return false;
        if (expectedSize > 0 && file.length() != expectedSize) return false;
        String actual = sha256Of(file);
        return expectedSha256.equalsIgnoreCase(actual);
    }

    public static String sha256Of(File file) throws IOException {
        MessageDigest sha = sha256Digest();
        byte[] buf = new byte[IO_BUFFER_BYTES];
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            int n;
            while ((n = in.read(buf)) != -1) {
                sha.update(buf, 0, n);
            }
        }
        return toHex(sha.digest());
    }

    static String sha256Of(byte[] bytes) {
        MessageDigest sha = sha256Digest();
        sha.update(bytes);
        return toHex(sha.digest());
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String toHex(byte[] digest) {
        char[] hex = new char[digest.length * 2];
        final char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < digest.length; i++) {
            int v = digest[i] & 0xFF;
            hex[i * 2] = digits[v >>> 4];
            hex[i * 2 + 1] = digits[v & 0x0F];
        }
        return new String(hex);
    }

    private static void promoteFile(File tmp, File target) throws IOException {
        if (target.exists()) {
            target.setWritable(true);
            if (!target.delete()) {
                throw new IOException("Cannot replace existing file: " + target);
            }
        }
        if (!tmp.renameTo(target)) {
            throw new IOException("Cannot rename " + tmp + " to " + target);
        }
    }

    private static void checkCancelled(AtomicBoolean cancelled) throws CancelledException {
        if (cancelled != null && cancelled.get()) throw new CancelledException();
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            file.setWritable(true);
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
