package app.morphed.extension.twitch.danmaku;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

public class EmoteCacheTest {

    @Test
    public void evictionDoesNotStopAnimationWhileDisplayedAndStopsOnRelease() {
        EmoteCache cache = new EmoteCache();
        Emote e1 = new Emote("e1", "id1", Emote.Provider.SEVEN_TV, "https://example.com/1", true, false, 64, 64);
        Emote e2 = new Emote("e2", "id2", Emote.Provider.SEVEN_TV, "https://example.com/2", true, false, 64, 64);
        Emote e3 = new Emote("e3", "id3", Emote.Provider.SEVEN_TV, "https://example.com/3", true, false, 64, 64);

        AtomicInteger stop1 = new AtomicInteger();
        AtomicInteger stop2 = new AtomicInteger();
        AtomicInteger stop3 = new AtomicInteger();
        int nineMb = 9 * 1024 * 1024;
        EmoteAsset a1 = EmoteAsset.createForTest(64, 64, true, nineMb, stop1::incrementAndGet);
        EmoteAsset a2 = EmoteAsset.createForTest(64, 64, true, nineMb, stop2::incrementAndGet);
        EmoteAsset a3 = EmoteAsset.createForTest(64, 64, true, nineMb, stop3::incrementAndGet);

        cache.putMemory(e1.cacheKey(), a1);
        assertSame(a1, cache.getIfLoaded(e1));
        a1.retainDisplay();

        // Putting a2 exceeds MEMORY_MAX_BYTES (16 MB), evicting a1.
        cache.putMemory(e2.cacheKey(), a2);
        assertNull("a1 evicted from LRU", cache.getIfLoaded(e1));
        assertSame(a2, cache.getIfLoaded(e2));
        assertEquals("a1 is still displayed so eviction must not stop its animation", 0, stop1.get());

        // Putting a3 evicts unretained a2; a2's animation should stop immediately.
        cache.putMemory(e3.cacheKey(), a3);
        assertNull("a2 evicted from LRU", cache.getIfLoaded(e2));
        assertEquals("unretained a2 stops on eviction", 1, stop2.get());
        assertEquals("a1 still displayed", 0, stop1.get());

        // Once the flowing comment finishes and releases a1, its animation stops.
        a1.releaseDisplay();
        assertEquals(0, a1.displayRefCount());
        assertEquals("a1 stops once no flowing comment holds it", 1, stop1.get());
    }

    @Test
    public void readBoundedEnforcesTotalDeadlineAndMaxBytes() throws Exception {
        byte[] payload = "hello-emote-bytes".getBytes();
        byte[] ok = EmoteCache.readBounded(new ByteArrayInputStream(payload), 64, 5_000L);
        assertArrayEquals(payload, ok);

        assertNull("oversize payload returns null",
                EmoteCache.readBounded(new ByteArrayInputStream(payload), 5, 5_000L));

        InputStream trickling = new InputStream() {
            int remaining = 20;

            @Override
            public int read() throws IOException {
                if (remaining-- <= 0) return -1;
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return 'x';
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int v = read();
                if (v < 0) return -1;
                b[off] = (byte) v;
                return 1;
            }
        };
        try {
            EmoteCache.readBounded(trickling, 1024, 55L);
            fail("Expected SocketTimeoutException when total deadline is exceeded");
        } catch (SocketTimeoutException expected) {
            // expected
        }
    }

    @Test
    public void diskCachePrunesOnFirstAccess() throws Exception {
        File dir = Files.createTempDirectory("emote-cache-test").toFile();
        try {
            File old1 = writeFile(dir, "old1", 400, 1_000L);
            File old2 = writeFile(dir, "old2", 400, 2_000L);
            File newest = writeFile(dir, "newest", 400, 3_000L);
            // Total = 1200 > max 1000, prune target = 600.

            EmoteCache cache = new EmoteCache(dir, 1000L, 600L);
            // First disk access triggers prune even on a miss.
            assertNull(cache.readDisk("nonexistent"));

            assertFalse("oldest file pruned on first access", old1.exists());
            assertFalse("second oldest pruned to reach target", old2.exists());
            assertTrue("newest file retained", newest.exists());
        } finally {
            deleteRecursive(dir);
        }
    }

    @Test
    public void diskCacheFirstReadTouchesFileBeforePruning() throws Exception {
        File dir = Files.createTempDirectory("emote-cache-hit-test").toFile();
        try {
            File hit = writeFile(dir, "hit_key", 400, 1_000L);
            File older = writeFile(dir, "other1", 400, 2_000L);
            File other2 = writeFile(dir, "other2", 400, 3_000L);

            EmoteCache cache = new EmoteCache(dir, 1000L, 600L);
            byte[] data = cache.readDisk("hit_key");
            assertNotNull(data);
            assertEquals(400, data.length);
            assertTrue("just-read file was touched and kept", hit.exists());
            assertFalse("older untouched file was pruned", older.exists());
            assertFalse("second untouched file was pruned to meet target", other2.exists());
        } finally {
            deleteRecursive(dir);
        }
    }

    private static File writeFile(File dir, String name, int size, long lastModified) throws IOException {
        File f = new File(dir, name);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(new byte[size]);
        }
        assertTrue(f.setLastModified(lastModified));
        return f;
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursive(c);
        }
        f.delete();
    }
}
