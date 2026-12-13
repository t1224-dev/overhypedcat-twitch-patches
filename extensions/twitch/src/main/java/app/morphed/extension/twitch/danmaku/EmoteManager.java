package app.morphed.extension.twitch.danmaku;

import android.os.SystemClock;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphed.extension.twitch.App;
import app.morphed.extension.twitch.patches.DebugLog;
import app.morphed.extension.twitch.settings.PatchSettings;

/**
 * Coordinates global and per-channel 7TV / BTTV / FFZ emote catalogs and image caching for
 * {@link DanmakuView}.
 *
 * <p>All network fetching and decoding runs on background daemon threads. Any failure in one
 * provider leaves the other providers working; repeated fatal errors disable emotes cleanly for
 * the session so text danmaku keeps flowing without ever crashing Twitch.
 */
public final class EmoteManager {
    static final String SEVEN_TV_GLOBAL_URL = "https://7tv.io/v3/emote-sets/global";
    static final String SEVEN_TV_CHANNEL_URL = "https://7tv.io/v3/users/twitch/";
    static final String BTTV_GLOBAL_URL = "https://api.betterttv.net/3/cached/emotes/global";
    static final String BTTV_CHANNEL_URL = "https://api.betterttv.net/3/cached/users/twitch/";
    static final String FFZ_GLOBAL_URL = "https://api.frankerfacez.com/v1/set/global";
    static final String FFZ_CHANNEL_URL = "https://api.frankerfacez.com/v1/room/id/";

    private static final int MAX_JSON_BYTES = 6 * 1024 * 1024;
    static final long CHANNEL_CACHE_TTL_MS = 15L * 60 * 1000;
    private static final int CHANNEL_CACHE_MAX = 8;
    static final long CHANNEL_RETRY_COOLDOWN_MS = 15_000L;
    static final long GLOBAL_RETRY_COOLDOWN_MS = 60_000L;
    static final int MAX_FATAL_ERRORS = 5;

    interface JsonFetcher {
        EmoteCache.FetchResult fetch(String url, int maxBytes);
    }

    interface Clock {
        long uptimeMillis();
    }

    private static final class JsonResult {
        final EmoteCache.FetchResult.Status status;
        final String body;

        JsonResult(EmoteCache.FetchResult.Status status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    private static final class ChannelSet {
        List<Emote> sevenTv = Collections.emptyList();
        List<Emote> bttv = Collections.emptyList();
        List<Emote> ffz = Collections.emptyList();
        boolean sevenTvDone;
        boolean bttvDone;
        boolean ffzDone;
        boolean complete;
        long fetchedAt;

        boolean allDone() {
            return sevenTvDone && bttvDone && ffzDone;
        }
    }

    private static final Object LOCK = new Object();
    private static final EmoteCache IMAGE_CACHE = new EmoteCache();
    private static final ExecutorService API_POOL = Executors.newFixedThreadPool(3, new ThreadFactory() {
        private final AtomicInteger n = new AtomicInteger(1);

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "TwitchMorphed-emote-api-" + n.getAndIncrement());
            t.setDaemon(true);
            return t;
        }
    });

    private static volatile JsonFetcher fetcher = EmoteCache::download;
    private static volatile Executor apiExecutor = API_POOL;
    private static volatile Clock clock = SystemClock::uptimeMillis;

    private static final LinkedHashMap<String, ChannelSet> CHANNEL_CACHE =
            new LinkedHashMap<String, ChannelSet>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ChannelSet> eldest) {
                    return size() > CHANNEL_CACHE_MAX;
                }
            };

    private static List<Emote> global7tv = Collections.emptyList();
    private static List<Emote> globalBttv = Collections.emptyList();
    private static List<Emote> globalFfz = Collections.emptyList();
    private static boolean globalsLoaded;
    private static boolean globalsLoading;
    private static long globalsLastAttemptAt;

    private static String activeChannel;
    private static String activeRoomId;
    private static ChannelSet activeChannelSet = new ChannelSet();
    private static int channelGeneration;
    private static int pendingChannelCalls;
    private static volatile long channelRetryAfter;

    private static volatile EmoteCatalog catalog = EmoteCatalog.EMPTY;
    private static volatile boolean disabled;
    private static int fatalErrors;

    private static final PatchSettings.Listener SETTINGS_LISTENER = (key, on) -> {
        if (PatchSettings.DANMAKU_EMOTES.equals(key)) {
            onEmotesToggled(on);
        }
    };

    static {
        PatchSettings.addListener(SETTINGS_LISTENER);
    }

    private EmoteManager() {
    }

    /** Active merged catalog (empty when emotes are off or disabled). */
    public static EmoteCatalog catalog() {
        if (disabled || !PatchSettings.danmakuEmotes()) return EmoteCatalog.EMPTY;
        long due = channelRetryAfter;
        if (due != 0L && clock.uptimeMillis() >= due) {
            maybeRetry();
        }
        return catalog;
    }

    /** Whether emotes have been automatically disabled due to repeated fatal errors. */
    static boolean isDisabled() {
        return disabled;
    }

    /** Non-blocking memory lookup for {@link DanmakuView#onDraw}. */
    public static EmoteAsset getIfLoaded(Emote emote) {
        if (disabled || !PatchSettings.danmakuEmotes()) return null;
        return IMAGE_CACHE.getIfLoaded(emote);
    }

    /** Triggers background disk/network load if needed; never blocks. */
    public static void prefetch(Emote emote) {
        if (disabled || !PatchSettings.danmakuEmotes()) return;
        IMAGE_CACHE.prefetch(emote, EmoteManager::recordFatalError);
    }

    /** Stops animated drawables when the overlay detaches or the activity pauses. */
    public static void pauseAnimations() {
        try {
            IMAGE_CACHE.pauseAnimations();
        } catch (Throwable ignored) {
        }
    }

    /** Concise status line for the Options switch. */
    public static String status() {
        if (!PatchSettings.danmakuEmotes()) return "";
        if (disabled) return "Emotes unavailable";
        EmoteCatalog current = catalog;
        int count = current.size();
        boolean loading;
        synchronized (LOCK) {
            loading = globalsLoading || pendingChannelCalls > 0;
        }
        if (count > 0) {
            return loading ? count + " emotes (loading…)" : count + " emotes ready";
        }
        return loading ? "Loading emotes…" : "";
    }

    /** Called when the watched channel changes or chat stops. */
    public static void onChannelChanged(String channel) {
        synchronized (LOCK) {
            if (channel == null ? activeChannel == null : channel.equals(activeChannel)) return;
            activeChannel = channel;
            activeRoomId = null;
            activeChannelSet = new ChannelSet();
            channelGeneration++;
            pendingChannelCalls = 0;
            channelRetryAfter = 0L;
            rebuildCatalogLocked();
        }
        if (channel != null) {
            if (PatchSettings.danmakuEmotes() && !disabled) {
                ensureGlobals();
            }
            // Pick up a room-id that may have already arrived from IRC while switching channels.
            String currentCh = DanmakuChat.currentChannel();
            String currentRid = DanmakuChat.currentRoomId();
            if (channel.equalsIgnoreCase(currentCh) && currentRid != null && !currentRid.isEmpty()) {
                onRoomId(channel, currentRid);
            }
        }
    }

    /** Called when IRC learns the numeric {@code room-id} for {@code channel}. */
    public static void onRoomId(String channel, String roomId) {
        if (channel == null || roomId == null || roomId.isEmpty()) return;
        boolean fetch7tv = false;
        boolean fetchBttv = false;
        boolean fetchFfz = false;
        int gen = 0;
        long now = clock.uptimeMillis();
        synchronized (LOCK) {
            if (activeChannel != null && !activeChannel.equalsIgnoreCase(channel)) return;
            activeChannel = channel;
            boolean sameRoom = roomId.equals(activeRoomId);
            activeRoomId = roomId;
            if (disabled || !PatchSettings.danmakuEmotes()) return;

            if (sameRoom) {
                if (activeChannelSet.complete || pendingChannelCalls > 0) return;
                long due = channelRetryAfter;
                if (due != 0L && now < due) return;
                ChannelSet cached = CHANNEL_CACHE.get(roomId);
                if (cached != null && cached.complete && now - cached.fetchedAt < CHANNEL_CACHE_TTL_MS) {
                    activeChannelSet = cached;
                    channelRetryAfter = 0L;
                    rebuildCatalogLocked();
                } else {
                    fetch7tv = !activeChannelSet.sevenTvDone;
                    fetchBttv = !activeChannelSet.bttvDone;
                    fetchFfz = !activeChannelSet.ffzDone;
                    int count = (fetch7tv ? 1 : 0) + (fetchBttv ? 1 : 0) + (fetchFfz ? 1 : 0);
                    if (count > 0) {
                        channelGeneration++;
                        gen = channelGeneration;
                        pendingChannelCalls = count;
                        channelRetryAfter = 0L;
                    }
                }
            } else {
                ChannelSet cached = CHANNEL_CACHE.get(roomId);
                if (cached != null && cached.complete && now - cached.fetchedAt < CHANNEL_CACHE_TTL_MS) {
                    activeChannelSet = cached;
                    channelRetryAfter = 0L;
                    rebuildCatalogLocked();
                } else {
                    activeChannelSet = new ChannelSet();
                    channelGeneration++;
                    gen = channelGeneration;
                    pendingChannelCalls = 3;
                    channelRetryAfter = 0L;
                    rebuildCatalogLocked();
                    fetch7tv = true;
                    fetchBttv = true;
                    fetchFfz = true;
                }
            }
        }
        ensureGlobals();
        if (fetch7tv || fetchBttv || fetchFfz) {
            fetchChannelProviders(channel, roomId, gen, fetch7tv, fetchBttv, fetchFfz);
        }
    }

    /** Retries incomplete channel/global fetches once their cooldown elapses while on the same channel. */
    public static void maybeRetry() {
        if (disabled || !PatchSettings.danmakuEmotes()) return;
        long now = clock.uptimeMillis();
        String ch = null;
        String rid = null;
        int gen = 0;
        boolean fetch7tv = false;
        boolean fetchBttv = false;
        boolean fetchFfz = false;
        boolean retryGlobals = false;
        synchronized (LOCK) {
            if (disabled || !PatchSettings.danmakuEmotes()) return;
            if (activeChannel != null && !globalsLoaded && !globalsLoading
                    && (globalsLastAttemptAt == 0L || now - globalsLastAttemptAt >= GLOBAL_RETRY_COOLDOWN_MS)) {
                retryGlobals = true;
            }
            long due = channelRetryAfter;
            if (due != 0L && now >= due
                    && activeChannel != null && activeRoomId != null
                    && !activeChannelSet.complete && pendingChannelCalls == 0) {
                fetch7tv = !activeChannelSet.sevenTvDone;
                fetchBttv = !activeChannelSet.bttvDone;
                fetchFfz = !activeChannelSet.ffzDone;
                int count = (fetch7tv ? 1 : 0) + (fetchBttv ? 1 : 0) + (fetchFfz ? 1 : 0);
                if (count > 0) {
                    ch = activeChannel;
                    rid = activeRoomId;
                    channelGeneration++;
                    gen = channelGeneration;
                    pendingChannelCalls = count;
                    channelRetryAfter = 0L;
                } else {
                    channelRetryAfter = 0L;
                }
            }
        }
        if (retryGlobals) ensureGlobals();
        if (ch != null) {
            fetchChannelProviders(ch, rid, gen, fetch7tv, fetchBttv, fetchFfz);
        }
    }

    /** Called when the user toggles the Emotes switch in Options. */
    public static void onEmotesToggled(boolean enabled) {
        if (!enabled) {
            pauseAnimations();
            return;
        }
        String ch;
        String rid;
        synchronized (LOCK) {
            // Re-enabling explicitly clears a previous fatal disable so the user can retry.
            disabled = false;
            fatalErrors = 0;
            rebuildCatalogLocked();
            ch = DanmakuChat.currentChannel();
            if (ch == null) ch = activeChannel;
            rid = DanmakuChat.currentRoomId();
            if (rid == null && ch != null && ch.equalsIgnoreCase(activeChannel)) {
                rid = activeRoomId;
            }
            if (ch != null && rid != null) {
                channelRetryAfter = 0L;
            }
        }
        if (ch != null) {
            ensureGlobals();
            if (rid != null) {
                onRoomId(ch, rid);
            }
        }
    }

    private static void ensureGlobals() {
        long now = clock.uptimeMillis();
        synchronized (LOCK) {
            if (disabled || globalsLoaded || globalsLoading) return;
            if (globalsLastAttemptAt > 0 && now - globalsLastAttemptAt < GLOBAL_RETRY_COOLDOWN_MS) return;
            globalsLoading = true;
            globalsLastAttemptAt = Math.max(1L, now);
        }
        AtomicInteger remaining = new AtomicInteger(3);
        AtomicInteger successes = new AtomicInteger(0);
        submitGlobalFetch("7TV", SEVEN_TV_GLOBAL_URL, EmoteParser::parse7tvGlobal, Emote.Provider.SEVEN_TV,
                remaining, successes);
        submitGlobalFetch("BTTV", BTTV_GLOBAL_URL, EmoteParser::parseBttvGlobal, Emote.Provider.BTTV,
                remaining, successes);
        submitGlobalFetch("FFZ", FFZ_GLOBAL_URL, EmoteParser::parseFfzGlobal, Emote.Provider.FFZ,
                remaining, successes);
    }

    private interface Parser {
        List<Emote> parse(String json);
    }

    private static void submitGlobalFetch(String label, String url, Parser parser, Emote.Provider provider,
                                          AtomicInteger remaining, AtomicInteger successes) {
        try {
            apiExecutor.execute(() -> {
                try {
                    JsonResult res = fetchJson(url);
                    if (res.status == EmoteCache.FetchResult.Status.OK && res.body != null) {
                        List<Emote> parsed = parser.parse(res.body);
                        synchronized (LOCK) {
                            if (provider == Emote.Provider.SEVEN_TV) global7tv = parsed;
                            else if (provider == Emote.Provider.BTTV) globalBttv = parsed;
                            else globalFfz = parsed;
                            rebuildCatalogLocked();
                        }
                        successes.incrementAndGet();
                        if (DebugLog.isOn()) {
                            DebugLog.log("Danmaku emotes: " + label + " global loaded (" + parsed.size() + ")");
                        }
                    }
                } catch (Throwable t) {
                    DebugLog.log("Danmaku emotes: " + label + " global failed: " + t);
                } finally {
                    if (remaining.decrementAndGet() == 0) {
                        synchronized (LOCK) {
                            globalsLoading = false;
                            if (successes.get() > 0) globalsLoaded = true;
                        }
                    }
                }
            });
        } catch (Throwable t) {
            if (remaining.decrementAndGet() == 0) {
                synchronized (LOCK) {
                    globalsLoading = false;
                }
            }
        }
    }

    private static void fetchChannelProviders(String channel, String roomId, int gen,
                                              boolean fetch7tv, boolean fetchBttv, boolean fetchFfz) {
        if (fetch7tv) {
            submitChannelFetch("7TV", SEVEN_TV_CHANNEL_URL + roomId, EmoteParser::parse7tvChannel,
                    Emote.Provider.SEVEN_TV, channel, roomId, gen);
        }
        if (fetchBttv) {
            submitChannelFetch("BTTV", BTTV_CHANNEL_URL + roomId, EmoteParser::parseBttvChannel,
                    Emote.Provider.BTTV, channel, roomId, gen);
        }
        if (fetchFfz) {
            submitChannelFetch("FFZ", FFZ_CHANNEL_URL + roomId, EmoteParser::parseFfzChannel,
                    Emote.Provider.FFZ, channel, roomId, gen);
        }
    }

    private static void submitChannelFetch(String label, String url, Parser parser, Emote.Provider provider,
                                           String channel, String roomId, int gen) {
        try {
            apiExecutor.execute(() -> {
                List<Emote> parsed = Collections.emptyList();
                boolean providerDone = false;
                try {
                    JsonResult res = fetchJson(url);
                    if (res.status == EmoteCache.FetchResult.Status.OK && res.body != null) {
                        parsed = parser.parse(res.body);
                        providerDone = true;
                        if (DebugLog.isOn()) {
                            DebugLog.log("Danmaku emotes: " + label + " #" + channel
                                    + " (" + roomId + ") loaded (" + parsed.size() + ")");
                        }
                    } else if (res.status == EmoteCache.FetchResult.Status.NOT_FOUND) {
                        // HTTP 404 means this streamer is simply not registered on this provider.
                        providerDone = true;
                    }
                } catch (Throwable t) {
                    DebugLog.log("Danmaku emotes: " + label + " #" + channel + " failed: " + t);
                } finally {
                    synchronized (LOCK) {
                        if (gen == channelGeneration && roomId.equals(activeRoomId)) {
                            if (providerDone) {
                                if (provider == Emote.Provider.SEVEN_TV) {
                                    activeChannelSet.sevenTv = parsed;
                                    activeChannelSet.sevenTvDone = true;
                                } else if (provider == Emote.Provider.BTTV) {
                                    activeChannelSet.bttv = parsed;
                                    activeChannelSet.bttvDone = true;
                                } else {
                                    activeChannelSet.ffz = parsed;
                                    activeChannelSet.ffzDone = true;
                                }
                            }
                            if (pendingChannelCalls > 0) pendingChannelCalls--;
                            if (pendingChannelCalls == 0) {
                                if (activeChannelSet.allDone()) {
                                    activeChannelSet.complete = true;
                                    activeChannelSet.fetchedAt = clock.uptimeMillis();
                                    channelRetryAfter = 0L;
                                    CHANNEL_CACHE.put(roomId, activeChannelSet);
                                } else {
                                    activeChannelSet.complete = false;
                                    activeChannelSet.fetchedAt = 0L;
                                    channelRetryAfter = Math.max(1L, clock.uptimeMillis() + CHANNEL_RETRY_COOLDOWN_MS);
                                }
                            }
                            rebuildCatalogLocked();
                        }
                    }
                }
            });
        } catch (Throwable t) {
            synchronized (LOCK) {
                if (gen == channelGeneration && roomId.equals(activeRoomId)) {
                    if (pendingChannelCalls > 0) pendingChannelCalls--;
                    if (pendingChannelCalls == 0 && !activeChannelSet.allDone()) {
                        activeChannelSet.complete = false;
                        activeChannelSet.fetchedAt = 0L;
                        channelRetryAfter = Math.max(1L, clock.uptimeMillis() + CHANNEL_RETRY_COOLDOWN_MS);
                    }
                }
            }
        }
    }

    private static void rebuildCatalogLocked() {
        catalog = EmoteCatalog.merge(
                globalFfz, globalBttv, global7tv,
                activeChannelSet.ffz, activeChannelSet.bttv, activeChannelSet.sevenTv);
    }

    private static JsonResult fetchJson(String url) {
        try {
            EmoteCache.FetchResult res = fetcher.fetch(url, MAX_JSON_BYTES);
            if (res == null) return new JsonResult(EmoteCache.FetchResult.Status.ERROR, null);
            if (res.status == EmoteCache.FetchResult.Status.NOT_FOUND) {
                return new JsonResult(EmoteCache.FetchResult.Status.NOT_FOUND, null);
            }
            if (res.status != EmoteCache.FetchResult.Status.OK || res.body == null || res.body.length == 0) {
                if (DebugLog.isOn()) {
                    DebugLog.log("Danmaku emote API fetch failed (" + url + "): HTTP "
                            + res.httpCode + (res.error != null ? " " + res.error : ""));
                }
                return new JsonResult(EmoteCache.FetchResult.Status.ERROR, null);
            }
            return new JsonResult(EmoteCache.FetchResult.Status.OK,
                    new String(res.body, StandardCharsets.UTF_8));
        } catch (OutOfMemoryError oom) {
            recordFatalError();
            Log.e(App.TAG, "Danmaku emote catalog OOM: " + url, oom);
            DebugLog.log("PROBLEM Danmaku emote catalog OOM: " + oom);
            return new JsonResult(EmoteCache.FetchResult.Status.ERROR, null);
        } catch (Throwable t) {
            if (DebugLog.isOn()) {
                DebugLog.log("Danmaku emote API fetch failed (" + url + "): " + t);
            }
            return new JsonResult(EmoteCache.FetchResult.Status.ERROR, null);
        }
    }

    static void recordFatalError() {
        boolean justDisabled = false;
        synchronized (LOCK) {
            fatalErrors++;
            if (fatalErrors >= MAX_FATAL_ERRORS && !disabled) {
                disabled = true;
                catalog = EmoteCatalog.EMPTY;
                justDisabled = true;
                DebugLog.log("PROBLEM Danmaku emotes disabled after " + fatalErrors + " fatal errors");
            }
        }
        if (justDisabled) {
            pauseAnimations();
        }
    }

    // --- Test hooks (package-private) ---

    static void resetForTest(JsonFetcher testFetcher, Executor testExecutor, Clock testClock) {
        synchronized (LOCK) {
            CHANNEL_CACHE.clear();
            global7tv = Collections.emptyList();
            globalBttv = Collections.emptyList();
            globalFfz = Collections.emptyList();
            globalsLoaded = false;
            globalsLoading = false;
            globalsLastAttemptAt = 0L;
            activeChannel = null;
            activeRoomId = null;
            activeChannelSet = new ChannelSet();
            channelGeneration++;
            pendingChannelCalls = 0;
            channelRetryAfter = 0L;
            catalog = EmoteCatalog.EMPTY;
            disabled = false;
            fatalErrors = 0;
        }
        fetcher = testFetcher != null ? testFetcher : EmoteCache::download;
        apiExecutor = testExecutor != null ? testExecutor : API_POOL;
        clock = testClock != null ? testClock : SystemClock::uptimeMillis;
    }

    static boolean isChannelCachedForTest(String roomId) {
        synchronized (LOCK) {
            ChannelSet set = CHANNEL_CACHE.get(roomId);
            return set != null && set.complete;
        }
    }

    static long activeChannelFetchedAtForTest() {
        synchronized (LOCK) {
            return activeChannelSet.fetchedAt;
        }
    }
}
