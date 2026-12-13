package app.morphed.extension.twitch.danmaku;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable lookup table of active emotes for the current channel.
 *
 * <p>Collision priority (highest to lowest):
 * <ol>
 *   <li>Channel emotes always override global emotes across all providers.</li>
 *   <li>Within the same scope (channel or global): 7TV &gt; BTTV &gt; FFZ.</li>
 * </ol>
 */
public final class EmoteCatalog {
    public static final EmoteCatalog EMPTY = new EmoteCatalog(Collections.emptyMap());

    private final Map<String, Emote> byName;

    private EmoteCatalog(Map<String, Emote> byName) {
        this.byName = byName;
    }

    public static EmoteCatalog merge(List<Emote> ffzGlobal,
                                     List<Emote> bttvGlobal,
                                     List<Emote> sevenTvGlobal,
                                     List<Emote> ffzChannel,
                                     List<Emote> bttvChannel,
                                     List<Emote> sevenTvChannel) {
        int estimate = sizeOf(ffzGlobal) + sizeOf(bttvGlobal) + sizeOf(sevenTvGlobal)
                + sizeOf(ffzChannel) + sizeOf(bttvChannel) + sizeOf(sevenTvChannel);
        if (estimate == 0) return EMPTY;
        Map<String, Emote> merged = new HashMap<>(Math.max(16, estimate * 4 / 3 + 1));
        putAll(merged, ffzGlobal);
        putAll(merged, bttvGlobal);
        putAll(merged, sevenTvGlobal);
        putAll(merged, ffzChannel);
        putAll(merged, bttvChannel);
        putAll(merged, sevenTvChannel);
        return merged.isEmpty() ? EMPTY : new EmoteCatalog(Collections.unmodifiableMap(merged));
    }

    private static int sizeOf(List<Emote> list) {
        return list == null ? 0 : list.size();
    }

    private static void putAll(Map<String, Emote> into, List<Emote> emotes) {
        if (emotes == null || emotes.isEmpty()) return;
        for (Emote emote : emotes) {
            if (emote != null && emote.name != null && !emote.name.isEmpty()) {
                into.put(emote.name, emote);
            }
        }
    }

    public Emote lookup(String token) {
        if (token == null || token.isEmpty()) return null;
        return byName.get(token);
    }

    public int size() {
        return byName.size();
    }

    public boolean isEmpty() {
        return byName.isEmpty();
    }
}
