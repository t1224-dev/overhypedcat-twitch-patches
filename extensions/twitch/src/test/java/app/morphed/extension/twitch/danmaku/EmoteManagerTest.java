package app.morphed.extension.twitch.danmaku;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import app.morphed.extension.twitch.settings.PatchSettings;

public class EmoteManagerTest {
    private static final String SEVEN_TV_ONE =
            "{\"emote_set\":{\"emotes\":[{\"name\":\"Test7TV\",\"flags\":0,\"data\":{\"id\":\"7tv1\","
                    + "\"name\":\"Test7TV\",\"animated\":false,\"flags\":0,"
                    + "\"host\":{\"url\":\"//cdn.7tv.app/emote/7tv1\",\"files\":[{\"name\":\"2x.webp\",\"width\":64,\"height\":64}]}}}]}}";
    private static final String FFZ_ONE =
            "{\"room\":{\"set\":99},\"sets\":{\"99\":{\"emoticons\":[{\"id\":555,\"name\":\"TestFFZ\","
                    + "\"width\":32,\"height\":32,\"urls\":{\"2\":\"//cdn.frankerfacez.com/emote/555/2\"}}]}}}";
    private static final String EMPTY_7TV_GLOBAL = "{\"emotes\":[]}";
    private static final String EMPTY_BTTV_GLOBAL = "[]";
    private static final String EMPTY_FFZ_GLOBAL = "{\"default_sets\":[],\"sets\":{}}";

    private AtomicLong now;
    private Map<String, EmoteCache.FetchResult> responses;
    private Map<String, AtomicInteger> hits;

    @Before
    public void setUp() {
        PatchSettings.setForTest(true, false);
        DanmakuChat.setCurrentForTest(null, null);
        now = new AtomicLong(10_000L);
        responses = new HashMap<>();
        hits = new HashMap<>();
        responses.put(EmoteManager.SEVEN_TV_GLOBAL_URL, ok(EMPTY_7TV_GLOBAL));
        responses.put(EmoteManager.BTTV_GLOBAL_URL, ok(EMPTY_BTTV_GLOBAL));
        responses.put(EmoteManager.FFZ_GLOBAL_URL, ok(EMPTY_FFZ_GLOBAL));
        EmoteManager.resetForTest(
                (url, maxBytes) -> {
                    hits.computeIfAbsent(url, k -> new AtomicInteger()).incrementAndGet();
                    EmoteCache.FetchResult r = responses.get(url);
                    return r != null ? r : EmoteCache.FetchResult.notFound();
                },
                Runnable::run,
                now::get
        );
    }

    @After
    public void tearDown() {
        DanmakuChat.setCurrentForTest(null, null);
        EmoteManager.resetForTest(null, null, null);
    }

    @Test
    public void channel404IsCachedForTtl() {
        String room = "1001";
        responses.put(EmoteManager.SEVEN_TV_CHANNEL_URL + room, ok(SEVEN_TV_ONE));
        responses.put(EmoteManager.BTTV_CHANNEL_URL + room, EmoteCache.FetchResult.notFound());
        responses.put(EmoteManager.FFZ_CHANNEL_URL + room, EmoteCache.FetchResult.notFound());

        EmoteManager.onChannelChanged("ch1");
        EmoteManager.onRoomId("ch1", room);

        assertNotNull(EmoteManager.catalog().lookup("Test7TV"));
        assertTrue("404 providers count as complete and cacheable", EmoteManager.isChannelCachedForTest(room));
        assertTrue(EmoteManager.activeChannelFetchedAtForTest() > 0);
        int sevenTvHits = hits.get(EmoteManager.SEVEN_TV_CHANNEL_URL + room).get();
        assertEquals(1, sevenTvHits);

        // Switching away and returning within TTL reuses CHANNEL_CACHE without refetching.
        now.addAndGet(60_000L);
        EmoteManager.onChannelChanged("other");
        EmoteManager.onChannelChanged("ch1");
        EmoteManager.onRoomId("ch1", room);

        assertEquals("cached channel should not be refetched within TTL",
                1, hits.get(EmoteManager.SEVEN_TV_CHANNEL_URL + room).get());
        assertNotNull(EmoteManager.catalog().lookup("Test7TV"));
    }

    @Test
    public void channelNetworkErrorIsNotCachedAndRecoversOnSameChannelAfterCooldown() {
        String room = "2002";
        responses.put(EmoteManager.SEVEN_TV_CHANNEL_URL + room, ok(SEVEN_TV_ONE));
        responses.put(EmoteManager.BTTV_CHANNEL_URL + room, EmoteCache.FetchResult.notFound());
        responses.put(EmoteManager.FFZ_CHANNEL_URL + room, EmoteCache.FetchResult.error(0, new IOException("timeout")));

        EmoteManager.onChannelChanged("ch2");
        EmoteManager.onRoomId("ch2", room);

        assertNotNull("successful 7TV emotes are still usable", EmoteManager.catalog().lookup("Test7TV"));
        assertNull("failed FFZ not loaded yet", EmoteManager.catalog().lookup("TestFFZ"));
        assertFalse("error must NOT be put into CHANNEL_CACHE", EmoteManager.isChannelCachedForTest(room));
        assertEquals("fetchedAt must remain 0 on error", 0L, EmoteManager.activeChannelFetchedAtForTest());
        assertEquals(1, hits.get(EmoteManager.FFZ_CHANNEL_URL + room).get());

        // Before cooldown elapses, retry does not fire.
        now.addAndGet(EmoteManager.CHANNEL_RETRY_COOLDOWN_MS - 1_000L);
        EmoteManager.maybeRetry();
        EmoteManager.catalog();
        assertEquals(1, hits.get(EmoteManager.FFZ_CHANNEL_URL + room).get());

        // Network recovers; after cooldown elapses while staying on the SAME channel, retry loads FFZ and caches.
        responses.put(EmoteManager.FFZ_CHANNEL_URL + room, ok(FFZ_ONE));
        now.addAndGet(2_000L);
        EmoteManager.maybeRetry();

        assertEquals("only failed provider retried", 1, hits.get(EmoteManager.SEVEN_TV_CHANNEL_URL + room).get());
        assertEquals("FFZ retried once", 2, hits.get(EmoteManager.FFZ_CHANNEL_URL + room).get());
        assertNotNull(EmoteManager.catalog().lookup("Test7TV"));
        assertNotNull("FFZ recovered while staying in same channel", EmoteManager.catalog().lookup("TestFFZ"));
        assertTrue("now complete and cached", EmoteManager.isChannelCachedForTest(room));
        assertTrue(EmoteManager.activeChannelFetchedAtForTest() > 0);
    }

    @Test
    public void onChannelChangedPicksUpRoomIdThatArrivedBeforeSwitchFinished() {
        String room = "3003";
        responses.put(EmoteManager.SEVEN_TV_CHANNEL_URL + room, ok(SEVEN_TV_ONE));

        // EmoteManager still thinks we are on "oldch".
        EmoteManager.onChannelChanged("oldch");
        // Chat thread switches to "newch" and receives ROOMSTATE before onChannelChanged("newch") runs.
        DanmakuChat.setCurrentForTest("newch", room);
        EmoteManager.onRoomId("newch", room); // rejected due to channel mismatch
        assertNull(EmoteManager.catalog().lookup("Test7TV"));

        // Now sync() calls onChannelChanged("newch"): it must pick up DanmakuChat.currentRoomId().
        EmoteManager.onChannelChanged("newch");
        assertNotNull("room-id that arrived early must be picked up", EmoteManager.catalog().lookup("Test7TV"));
        assertTrue(EmoteManager.isChannelCachedForTest(room));
    }

    @Test
    public void fatalErrorsDisableEmotesAndPatchSettingsToggleReenablesWithoutOverlay() {
        String room = "4004";
        responses.put(EmoteManager.SEVEN_TV_CHANNEL_URL + room, ok(SEVEN_TV_ONE));
        DanmakuChat.setCurrentForTest("ch4", room);
        EmoteManager.onChannelChanged("ch4");
        assertNotNull(EmoteManager.catalog().lookup("Test7TV"));

        for (int i = 0; i < EmoteManager.MAX_FATAL_ERRORS - 1; i++) {
            EmoteManager.recordFatalError();
            assertFalse("not disabled before threshold", EmoteManager.isDisabled());
        }
        EmoteManager.recordFatalError();
        assertTrue("disabled once threshold reached", EmoteManager.isDisabled());
        assertTrue("catalog empty when disabled", EmoteManager.catalog().isEmpty());
        assertEquals("Emotes unavailable", EmoteManager.status());

        // No DanmakuOverlay is registered; EmoteManager's own PatchSettings listener must clear disabled.
        PatchSettings.set(PatchSettings.DANMAKU_EMOTES, false);
        assertTrue("turning off does not clear disabled yet", EmoteManager.isDisabled());
        PatchSettings.set(PatchSettings.DANMAKU_EMOTES, true);
        assertFalse("turning on clears disabled via EmoteManager's own listener", EmoteManager.isDisabled());
        assertNotNull("catalog restored after re-enabling", EmoteManager.catalog().lookup("Test7TV"));
    }

    private static EmoteCache.FetchResult ok(String json) {
        return EmoteCache.FetchResult.ok(json.getBytes(StandardCharsets.UTF_8));
    }
}
