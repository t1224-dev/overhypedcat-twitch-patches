package app.morphed.extension.twitch.danmaku;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphed.extension.twitch.App;
import app.morphed.extension.twitch.patches.DebugLog;

/**
 * Memory + disk cache and bounded background image fetcher for danmaku emotes.
 *
 * <p>Limits:
 * <ul>
 *   <li>Memory LRU: up to 128 emotes and 16 MB estimated decoded memory.</li>
 *   <li>Disk cache: up to 30 MB under {@code cacheDir/twitch_morphed_emotes}, pruned LRU to 24 MB.</li>
 *   <li>Downloads: max 4 concurrent threads, max 64 in-flight requests, max 2 MB per image,
 *       5 s connect / 8 s read timeout, 5 min negative cache on failure.</li>
 * </ul>
 * Never performs network or disk I/O on the UI thread.
 */
final class EmoteCache {
    static final int MEMORY_MAX_ENTRIES = 128;
    static final long MEMORY_MAX_BYTES = 16L * 1024 * 1024;
    static final long DISK_MAX_BYTES = 30L * 1024 * 1024;
    static final long DISK_PRUNE_TARGET_BYTES = 24L * 1024 * 1024;
    static final int MAX_IMAGE_BYTES = 2 * 1024 * 1024;
    static final int MAX_CONCURRENT_DOWNLOADS = 4;
    static final int MAX_PENDING_REQUESTS = 64;
    static final int CONNECT_TIMEOUT_MS = 5_000;
    static final int READ_TIMEOUT_MS = 8_000;
    static final long TOTAL_READ_DEADLINE_MS = 15_000L;
    static final long FAILURE_COOLDOWN_MS = 5L * 60 * 1000;
    static final int FAILURE_MAP_MAX = 512;
    private static final String DISK_DIR_NAME = "twitch_morphed_emotes";

    static final class FetchResult {
        enum Status { OK, NOT_FOUND, ERROR }

        final Status status;
        final byte[] body;
        final int httpCode;
        final Throwable error;

        private FetchResult(Status status, byte[] body, int httpCode, Throwable error) {
            this.status = status;
            this.body = body;
            this.httpCode = httpCode;
            this.error = error;
        }

        static FetchResult ok(byte[] body) {
            return new FetchResult(Status.OK, body, 200, null);
        }

        static FetchResult notFound() {
            return new FetchResult(Status.NOT_FOUND, null, 404, null);
        }

        static FetchResult error(int httpCode, Throwable error) {
            return new FetchResult(Status.ERROR, null, httpCode, error);
        }
    }

    private final File diskDirOverride;
    private final long diskMaxBytes;
    private final long diskPruneTargetBytes;

    private final Object memLock = new Object();
    private final LinkedHashMap<String, EmoteAsset> memory = new LinkedHashMap<>(64, 0.75f, true);
    private long memoryBytes;

    private final Object requestLock = new Object();
    private final Set<String> inFlight = new HashSet<>();
    private final Map<String, Long> failedUntil = new HashMap<>();

    private final Object diskLock = new Object();
    private final AtomicBoolean initialPruneDone = new AtomicBoolean(false);
    private final AtomicInteger diskWritesSincePrune = new AtomicInteger();

    EmoteCache() {
        this(null, DISK_MAX_BYTES, DISK_PRUNE_TARGET_BYTES);
    }

    EmoteCache(File diskDirOverride, long diskMaxBytes, long diskPruneTargetBytes) {
        this.diskDirOverride = diskDirOverride;
        this.diskMaxBytes = diskMaxBytes;
        this.diskPruneTargetBytes = diskPruneTargetBytes;
    }

    private final ExecutorService pool = Executors.newFixedThreadPool(MAX_CONCURRENT_DOWNLOADS, new ThreadFactory() {
        private final AtomicInteger n = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "TwitchMorphed-emote-" + n.getAndIncrement());
            t.setDaemon(true);
            return t;
        }
    });

    /** Non-blocking memory lookup for the UI thread; returns null if not yet decoded in memory. */
    EmoteAsset getIfLoaded(Emote emote) {
        if (emote == null) return null;
        synchronized (memLock) {
            return memory.get(emote.cacheKey());
        }
    }

    /**
     * Schedules an asynchronous disk lookup or HTTPS download + decode if the emote is not already
     * in memory, in flight, or in negative failure cooldown.
     */
    void prefetch(Emote emote, Runnable onFatalError) {
        if (emote == null || emote.imageUrl == null) return;
        String key = emote.cacheKey();
        synchronized (memLock) {
            if (memory.containsKey(key)) return;
        }
        long now = SystemClock.uptimeMillis();
        synchronized (requestLock) {
            if (inFlight.contains(key)) return;
            if (inFlight.size() >= MAX_PENDING_REQUESTS) return;
            Long retryAfter = failedUntil.get(key);
            if (retryAfter != null) {
                if (now < retryAfter) return;
                failedUntil.remove(key);
            }
            inFlight.add(key);
        }
        try {
            pool.execute(() -> loadInBackground(emote, key, onFatalError));
        } catch (Throwable t) {
            synchronized (requestLock) {
                inFlight.remove(key);
            }
        }
    }

    /** Stops all active animated drawables currently in memory (called when player pauses/detaches). */
    void pauseAnimations() {
        List<EmoteAsset> snapshot;
        synchronized (memLock) {
            if (memory.isEmpty()) return;
            snapshot = new ArrayList<>(memory.values());
        }
        for (EmoteAsset asset : snapshot) {
            asset.stopAnimation();
        }
    }

    private void loadInBackground(Emote emote, String key, Runnable onFatalError) {
        try {
            byte[] bytes = readDisk(key);
            boolean fromDisk = bytes != null;
            if (bytes == null) {
                bytes = downloadBytes(emote.imageUrl, MAX_IMAGE_BYTES);
            }
            if (bytes == null || bytes.length == 0) {
                markFailed(key);
                return;
            }
            EmoteAsset asset = EmoteAsset.decode(bytes);
            if (asset == null) {
                if (fromDisk) deleteDiskFile(key);
                markFailed(key);
                return;
            }
            if (!fromDisk) {
                writeDisk(key, bytes);
            }
            putMemory(key, asset);
        } catch (OutOfMemoryError oom) {
            clearMemory();
            markFailed(key);
            Log.e(App.TAG, "Danmaku emote decode OOM", oom);
            DebugLog.log("PROBLEM Danmaku emote OOM: " + oom);
            if (onFatalError != null) onFatalError.run();
        } catch (Throwable t) {
            markFailed(key);
            if (DebugLog.isOn()) {
                DebugLog.log("Danmaku emote load failed (" + emote.name + "): " + t);
            }
        } finally {
            synchronized (requestLock) {
                inFlight.remove(key);
            }
        }
    }

    void putMemory(String key, EmoteAsset asset) {
        List<EmoteAsset> evicted = null;
        synchronized (memLock) {
            EmoteAsset prev = memory.put(key, asset);
            if (prev != null) {
                memoryBytes -= prev.estimatedBytes;
                if (prev != asset) {
                    evicted = new ArrayList<>(2);
                    evicted.add(prev);
                }
            }
            memoryBytes += asset.estimatedBytes;
            Iterator<Map.Entry<String, EmoteAsset>> it = memory.entrySet().iterator();
            while (it.hasNext() && (memory.size() > MEMORY_MAX_ENTRIES || memoryBytes > MEMORY_MAX_BYTES)) {
                Map.Entry<String, EmoteAsset> oldest = it.next();
                if (oldest.getKey().equals(key) && memory.size() == 1) break;
                it.remove();
                memoryBytes -= oldest.getValue().estimatedBytes;
                if (evicted == null) evicted = new ArrayList<>(4);
                evicted.add(oldest.getValue());
            }
            if (memoryBytes < 0) memoryBytes = 0;
        }
        if (evicted != null) {
            for (EmoteAsset e : evicted) e.stopAnimationIfUnused();
        }
    }

    private void clearMemory() {
        List<EmoteAsset> all;
        synchronized (memLock) {
            all = new ArrayList<>(memory.values());
            memory.clear();
            memoryBytes = 0;
        }
        for (EmoteAsset asset : all) asset.stopAnimationIfUnused();
    }

    private void markFailed(String key) {
        long until = SystemClock.uptimeMillis() + FAILURE_COOLDOWN_MS;
        synchronized (requestLock) {
            if (failedUntil.size() >= FAILURE_MAP_MAX) {
                failedUntil.clear();
            }
            failedUntil.put(key, until);
        }
    }

    private File cacheDir() {
        if (diskDirOverride != null) {
            if (!diskDirOverride.exists() && !diskDirOverride.mkdirs() && !diskDirOverride.isDirectory()) {
                return null;
            }
            return diskDirOverride;
        }
        Context context = App.application();
        if (context == null) return null;
        File base = context.getCacheDir();
        if (base == null) return null;
        File dir = new File(base, DISK_DIR_NAME);
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) return null;
        return dir;
    }

    private void maybePruneOnFirstAccess(File dir) {
        if (initialPruneDone.compareAndSet(false, true)) {
            pruneDisk(dir);
        }
    }

    byte[] readDisk(String key) {
        try {
            File dir = cacheDir();
            if (dir == null) return null;
            File file = new File(dir, key);
            if (!file.isFile()) {
                maybePruneOnFirstAccess(dir);
                return null;
            }
            long len = file.length();
            if (len <= 0 || len > MAX_IMAGE_BYTES) {
                file.delete();
                maybePruneOnFirstAccess(dir);
                return null;
            }
            byte[] data = new byte[(int) len];
            try (FileInputStream in = new FileInputStream(file)) {
                int offset = 0;
                while (offset < data.length) {
                    int read = in.read(data, offset, data.length - offset);
                    if (read < 0) break;
                    offset += read;
                }
                if (offset != data.length) {
                    maybePruneOnFirstAccess(dir);
                    return null;
                }
            }
            file.setLastModified(System.currentTimeMillis());
            maybePruneOnFirstAccess(dir);
            return data;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void deleteDiskFile(String key) {
        try {
            File dir = cacheDir();
            if (dir != null) new File(dir, key).delete();
        } catch (Throwable ignored) {
        }
    }

    void writeDisk(String key, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) return;
        try {
            File dir = cacheDir();
            if (dir == null) return;
            File tmp = new File(dir, key + "." + Thread.currentThread().getId() + ".tmp");
            File dst = new File(dir, key);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
            }
            if (!tmp.renameTo(dst)) {
                // On some filesystems renameTo fails when destination exists; replace atomically.
                dst.delete();
                if (!tmp.renameTo(dst)) {
                    tmp.delete();
                    return;
                }
            }
            if (initialPruneDone.compareAndSet(false, true)) {
                diskWritesSincePrune.set(0);
                pruneDisk(dir);
            } else if (diskWritesSincePrune.incrementAndGet() >= 20) {
                diskWritesSincePrune.set(0);
                pruneDisk(dir);
            }
        } catch (Throwable ignored) {
        }
    }

    private void pruneDisk(File dir) {
        synchronized (diskLock) {
            try {
                File[] files = dir.listFiles();
                if (files == null || files.length == 0) return;
                long total = 0;
                for (File f : files) {
                    if (f.isFile()) {
                        if (f.getName().endsWith(".tmp")) {
                            if (System.currentTimeMillis() - f.lastModified() > 60_000L) f.delete();
                        } else {
                            total += f.length();
                        }
                    }
                }
                if (total <= diskMaxBytes) return;
                Arrays.sort(files, Comparator.comparingLong(File::lastModified));
                for (File f : files) {
                    if (total <= diskPruneTargetBytes) break;
                    if (f.isFile() && !f.getName().endsWith(".tmp")) {
                        long len = f.length();
                        if (f.delete()) total -= len;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /** Downloads bounded bytes over HTTPS, following up to 3 HTTPS redirects. */
    static byte[] downloadBytes(String urlStr, int maxBytes) throws IOException {
        FetchResult res = download(urlStr, maxBytes);
        if (res.status == FetchResult.Status.OK) return res.body;
        if (res.error instanceof IOException) throw (IOException) res.error;
        return null;
    }

    /**
     * Downloads bounded bytes over HTTPS (up to 3 HTTPS redirects), distinguishing HTTP 404
     * (channel not registered with a provider) from network/timeout/5xx errors.
     */
    static FetchResult download(String urlStr, int maxBytes) {
        long deadlineNanos = System.nanoTime() + TOTAL_READ_DEADLINE_MS * 1_000_000L;
        String current = urlStr;
        for (int hops = 0; hops < 4; hops++) {
            if (current == null || !current.startsWith("https://")) {
                return FetchResult.error(0, null);
            }
            long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L;
            if (remainingMs <= 0) {
                return FetchResult.error(0, new SocketTimeoutException("Emote download exceeded deadline"));
            }
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout((int) Math.min(CONNECT_TIMEOUT_MS, Math.max(1L, remainingMs)));
                conn.setReadTimeout((int) Math.min(READ_TIMEOUT_MS, Math.max(1L, remainingMs)));
                conn.setRequestProperty("User-Agent", "TwitchMorphed/1.0");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) return FetchResult.error(code, null);
                    if (loc.startsWith("//")) loc = "https:" + loc;
                    current = loc;
                    continue;
                }
                if (code == 404) return FetchResult.notFound();
                if (code != 200) return FetchResult.error(code, null);
                long contentLen = conn.getContentLengthLong();
                if (contentLen > maxBytes) return FetchResult.error(code, null);
                long readRemainingMs = Math.max(1L, (deadlineNanos - System.nanoTime()) / 1_000_000L);
                try (InputStream in = conn.getInputStream()) {
                    byte[] data = readBounded(in, maxBytes, readRemainingMs);
                    if (data == null) return FetchResult.error(code, null);
                    return FetchResult.ok(data);
                }
            } catch (IOException ioe) {
                return FetchResult.error(0, ioe);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return FetchResult.error(0, null);
    }

    static byte[] readBounded(InputStream in, int maxBytes) throws IOException {
        return readBounded(in, maxBytes, TOTAL_READ_DEADLINE_MS);
    }

    static byte[] readBounded(InputStream in, int maxBytes, long maxDurationMs) throws IOException {
        long deadlineNanos = System.nanoTime() + maxDurationMs * 1_000_000L;
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 16 * 1024));
        byte[] buf = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buf)) >= 0) {
            if (System.nanoTime() - deadlineNanos > 0L) {
                throw new SocketTimeoutException("Emote download exceeded " + maxDurationMs + " ms deadline");
            }
            total += read;
            if (total > maxBytes) return null;
            out.write(buf, 0, read);
        }
        return out.toByteArray();
    }
}
