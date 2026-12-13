package app.morphed.extension.twitch.danmaku;

/**
 * Metadata for one 7TV, BTTV, or FFZ emote, independent of Android so parsing, catalog merging,
 * and tokenization can be unit tested directly.
 */
public final class Emote {
    public enum Provider {
        SEVEN_TV("7tv"),
        BTTV("bttv"),
        FFZ("ffz");

        public final String tag;

        Provider(String tag) {
            this.tag = tag;
        }
    }

    public static final float MIN_ASPECT = 0.4f;
    public static final float MAX_ASPECT = 4.0f;

    public final String name;
    public final String id;
    public final Provider provider;
    public final String imageUrl;
    public final boolean animated;
    public final boolean zeroWidth;
    public final int width;
    public final int height;

    public Emote(String name, String id, Provider provider, String imageUrl,
                 boolean animated, boolean zeroWidth, int width, int height) {
        this.name = name;
        this.id = id;
        this.provider = provider;
        this.imageUrl = imageUrl;
        this.animated = animated;
        this.zeroWidth = zeroWidth;
        this.width = width;
        this.height = height;
    }

    /** Stable, filesystem-safe cache key for memory and disk caches. */
    public String cacheKey() {
        StringBuilder out = new StringBuilder(provider.tag.length() + 1 + id.length());
        out.append(provider.tag).append('_');
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '_') {
                out.append(c);
            } else {
                out.append('_');
            }
        }
        return out.toString();
    }

    /** Clamped width/height aspect ratio, preferring decoded dimensions when available. */
    public float aspectRatio(int decodedWidth, int decodedHeight) {
        float ratio;
        if (decodedWidth > 0 && decodedHeight > 0) {
            ratio = (float) decodedWidth / (float) decodedHeight;
        } else if (width > 0 && height > 0) {
            ratio = (float) width / (float) height;
        } else {
            ratio = 1.0f;
        }
        return Math.max(MIN_ASPECT, Math.min(MAX_ASPECT, ratio));
    }
}
