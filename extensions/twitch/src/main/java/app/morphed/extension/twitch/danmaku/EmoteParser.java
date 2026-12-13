package app.morphed.extension.twitch.danmaku;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphed.extension.twitch.net.JsonParser;

/**
 * Pure-Java parsers for the public, unauthenticated 7TV v3, BetterTTV v3, and FrankerFaceZ v1
 * emote API responses. Malformed or unexpected JSON payloads return an empty list instead of
 * throwing, so one broken provider never disrupts chat or the other providers.
 */
public final class EmoteParser {
    private static final String[] SEVEN_TV_PREFERRED_FILES = {
            "2x.webp", "1x.webp", "3x.webp", "4x.webp",
            "2x.gif", "2x.png", "1x.gif", "1x.png"
    };
    private static final String[] FFZ_PREFERRED_SCALES = {"2", "1", "4"};

    private static final int SEVEN_TV_ACTIVE_ZERO_WIDTH_FLAG = 1;
    private static final int SEVEN_TV_DATA_ZERO_WIDTH_FLAG = 256;

    private EmoteParser() {
    }

    /** Parses {@code https://7tv.io/v3/users/twitch/{channelId}}. */
    public static List<Emote> parse7tvChannel(String json) {
        Object root = safeParse(json);
        if (root == null) return Collections.emptyList();
        return parse7tvEmotes(JsonParser.list(root, "emote_set", "emotes"));
    }

    /** Parses {@code https://7tv.io/v3/emote-sets/global}. */
    public static List<Emote> parse7tvGlobal(String json) {
        Object root = safeParse(json);
        if (root == null) return Collections.emptyList();
        return parse7tvEmotes(JsonParser.list(root, "emotes"));
    }

    private static List<Emote> parse7tvEmotes(List<?> rawList) {
        if (rawList == null || rawList.isEmpty()) return Collections.emptyList();
        List<Emote> out = new ArrayList<>(rawList.size());
        for (Object item : rawList) {
            if (!(item instanceof Map)) continue;
            Object data = JsonParser.at(item, "data");
            String name = nonEmpty(JsonParser.string(item, "name"));
            if (name == null) name = nonEmpty(JsonParser.string(data, "name"));
            String id = nonEmpty(idString(JsonParser.at(item, "id")));
            if (id == null) id = nonEmpty(idString(JsonParser.at(data, "id")));
            if (name == null || id == null) continue;

            String hostUrl = normalizeUrl(JsonParser.string(data, "host", "url"));
            if (hostUrl == null) continue;
            if (hostUrl.endsWith("/")) hostUrl = hostUrl.substring(0, hostUrl.length() - 1);

            List<?> files = JsonParser.list(data, "host", "files");
            Object chosenFile = pick7tvFile(files);
            String fileName = chosenFile != null ? nonEmpty(JsonParser.string(chosenFile, "name")) : null;
            if (fileName == null) continue;
            if (fileName.startsWith("/")) fileName = fileName.substring(1);

            int entryFlags = intValue(JsonParser.at(item, "flags"));
            int dataFlags = intValue(JsonParser.at(data, "flags"));
            boolean zeroWidth = (entryFlags & SEVEN_TV_ACTIVE_ZERO_WIDTH_FLAG) != 0
                    || (dataFlags & SEVEN_TV_DATA_ZERO_WIDTH_FLAG) != 0;
            boolean animated = Boolean.TRUE.equals(JsonParser.at(data, "animated"));
            int width = intValue(JsonParser.at(chosenFile, "width"));
            int height = intValue(JsonParser.at(chosenFile, "height"));

            out.add(new Emote(name, id, Emote.Provider.SEVEN_TV, hostUrl + "/" + fileName,
                    animated, zeroWidth, width, height));
        }
        return out;
    }

    private static Object pick7tvFile(List<?> files) {
        if (files == null || files.isEmpty()) return null;
        for (String preferred : SEVEN_TV_PREFERRED_FILES) {
            for (Object f : files) {
                String name = JsonParser.string(f, "name");
                if (preferred.equalsIgnoreCase(name)) return f;
            }
        }
        for (Object f : files) {
            String name = JsonParser.string(f, "name");
            String format = JsonParser.string(f, "format");
            if (name == null || name.isEmpty()) continue;
            if ("AVIF".equalsIgnoreCase(format) || name.toLowerCase(Locale.ROOT).endsWith(".avif")) {
                continue;
            }
            return f;
        }
        return null;
    }

    /**
     * Parses {@code https://api.betterttv.net/3/cached/users/twitch/{channelId}}.
     * Shared emotes are emitted before channel emotes so channel-owned emotes win on code clash.
     */
    public static List<Emote> parseBttvChannel(String json) {
        Object root = safeParse(json);
        if (!(root instanceof Map)) return Collections.emptyList();
        List<Emote> out = new ArrayList<>();
        appendBttvEmotes(JsonParser.list(root, "sharedEmotes"), out);
        appendBttvEmotes(JsonParser.list(root, "channelEmotes"), out);
        return out;
    }

    /** Parses {@code https://api.betterttv.net/3/cached/emotes/global}. */
    public static List<Emote> parseBttvGlobal(String json) {
        Object root = safeParse(json);
        if (!(root instanceof List)) return Collections.emptyList();
        List<Emote> out = new ArrayList<>();
        appendBttvEmotes((List<?>) root, out);
        return out;
    }

    private static void appendBttvEmotes(List<?> rawList, List<Emote> out) {
        if (rawList == null || rawList.isEmpty()) return;
        for (Object item : rawList) {
            if (!(item instanceof Map)) continue;
            if (Boolean.TRUE.equals(JsonParser.at(item, "modifier"))) continue;
            String id = nonEmpty(idString(JsonParser.at(item, "id")));
            String code = nonEmpty(JsonParser.string(item, "code"));
            if (id == null || code == null) continue;
            String imageType = JsonParser.string(item, "imageType");
            boolean animated = Boolean.TRUE.equals(JsonParser.at(item, "animated"))
                    || "gif".equalsIgnoreCase(imageType);
            int width = intValue(JsonParser.at(item, "width"));
            int height = intValue(JsonParser.at(item, "height"));
            String url = "https://cdn.betterttv.net/emote/" + id + "/2x.webp";
            out.add(new Emote(code, id, Emote.Provider.BTTV, url, animated, false, width, height));
        }
    }

    /** Parses {@code https://api.frankerfacez.com/v1/room/id/{channelId}}. */
    public static List<Emote> parseFfzChannel(String json) {
        Object root = safeParse(json);
        if (!(root instanceof Map)) return Collections.emptyList();
        Object setsObj = JsonParser.at(root, "sets");
        if (!(setsObj instanceof Map)) return Collections.emptyList();
        Map<?, ?> sets = (Map<?, ?>) setsObj;

        List<Emote> out = new ArrayList<>();
        String roomSetId = idString(JsonParser.at(root, "room", "set"));
        if (roomSetId != null && sets.containsKey(roomSetId)) {
            appendFfzSet(sets.get(roomSetId), out);
            return out;
        }
        for (Object setObj : sets.values()) {
            appendFfzSet(setObj, out);
        }
        return out;
    }

    /** Parses {@code https://api.frankerfacez.com/v1/set/global}. */
    public static List<Emote> parseFfzGlobal(String json) {
        Object root = safeParse(json);
        if (!(root instanceof Map)) return Collections.emptyList();
        Object setsObj = JsonParser.at(root, "sets");
        if (!(setsObj instanceof Map)) return Collections.emptyList();
        Map<?, ?> sets = (Map<?, ?>) setsObj;

        List<Emote> out = new ArrayList<>();
        List<?> defaultSets = JsonParser.list(root, "default_sets");
        if (defaultSets != null && !defaultSets.isEmpty()) {
            for (Object setIdObj : defaultSets) {
                String setId = idString(setIdObj);
                if (setId != null) appendFfzSet(sets.get(setId), out);
            }
            return out;
        }
        for (Object setObj : sets.values()) {
            appendFfzSet(setObj, out);
        }
        return out;
    }

    private static void appendFfzSet(Object setObj, List<Emote> out) {
        List<?> emoticons = JsonParser.list(setObj, "emoticons");
        if (emoticons == null || emoticons.isEmpty()) return;
        for (Object item : emoticons) {
            if (!(item instanceof Map)) continue;
            if (Boolean.TRUE.equals(JsonParser.at(item, "modifier"))) continue;
            String name = nonEmpty(JsonParser.string(item, "name"));
            String id = nonEmpty(idString(JsonParser.at(item, "id")));
            if (name == null || id == null) continue;

            Object animMap = JsonParser.at(item, "animated");
            String url = pickFfzUrl(animMap);
            boolean animated = url != null;
            if (url == null) {
                url = pickFfzUrl(JsonParser.at(item, "urls"));
            }
            if (url == null) continue;

            int width = intValue(JsonParser.at(item, "width"));
            int height = intValue(JsonParser.at(item, "height"));
            out.add(new Emote(name, id, Emote.Provider.FFZ, url, animated, false, width, height));
        }
    }

    private static String pickFfzUrl(Object urlsObj) {
        if (!(urlsObj instanceof Map)) return null;
        Map<?, ?> map = (Map<?, ?>) urlsObj;
        if (map.isEmpty()) return null;
        for (String scale : FFZ_PREFERRED_SCALES) {
            Object v = map.get(scale);
            if (v instanceof String) {
                String norm = normalizeUrl((String) v);
                if (norm != null) return norm;
            }
        }
        for (Object v : map.values()) {
            if (v instanceof String) {
                String norm = normalizeUrl((String) v);
                if (norm != null) return norm;
            }
        }
        return null;
    }

    static String normalizeUrl(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        if (trimmed.startsWith("//")) return "https:" + trimmed;
        if (trimmed.startsWith("https://")) return trimmed;
        return null;
    }

    private static Object safeParse(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            return JsonParser.parse(json);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String nonEmpty(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String idString(Object value) {
        if (value instanceof String) return (String) value;
        if (value instanceof Number) {
            long asLong = ((Number) value).longValue();
            return String.valueOf(asLong);
        }
        return null;
    }

    private static int intValue(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }
}
