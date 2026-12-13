package app.morphed.extension.twitch.danmaku;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class EmoteTokenizerTest {
    private static Emote normal(String name, String id) {
        return new Emote(name, id, Emote.Provider.SEVEN_TV, "https://example.com/" + id, false, false, 64, 64);
    }

    private static Emote zw(String name, String id) {
        return new Emote(name, id, Emote.Provider.SEVEN_TV, "https://example.com/" + id, true, true, 64, 64);
    }

    @Test
    public void plainTextStaysSingleSegmentAndCaseSensitive() {
        EmoteCatalog catalog = EmoteCatalog.merge(null, null, null, null, null,
                Arrays.asList(normal("peepoClap", "1")));
        List<EmoteTokenizer.Segment> segs = EmoteTokenizer.tokenize("hello peepoclap myPeepoClap world", catalog);
        assertEquals(1, segs.size());
        assertFalse(segs.get(0).isEmote());
        assertEquals("hello peepoclap myPeepoClap world", segs.get(0).text);
    }

    @Test
    public void splitsMixedTextAndAdjacentEmotesPreservingSpaces() {
        EmoteCatalog catalog = EmoteCatalog.merge(null, null, null, null, null,
                Arrays.asList(normal("peepoClap", "1"), normal("WideHard", "2")));

        List<EmoteTokenizer.Segment> mixed = EmoteTokenizer.tokenize("hi peepoClap there WideHard !", catalog);
        assertEquals(5, mixed.size());
        assertEquals("hi ", mixed.get(0).text);
        assertTrue(mixed.get(1).isEmote());
        assertEquals("peepoClap", mixed.get(1).emote.name);
        assertEquals(" there ", mixed.get(2).text);
        assertTrue(mixed.get(3).isEmote());
        assertEquals("WideHard", mixed.get(3).emote.name);
        assertEquals(" !", mixed.get(4).text);

        List<EmoteTokenizer.Segment> adjacent = EmoteTokenizer.tokenize("peepoClap WideHard", catalog);
        assertEquals(3, adjacent.size());
        assertEquals("peepoClap", adjacent.get(0).emote.name);
        assertEquals(" ", adjacent.get(1).text);
        assertEquals("WideHard", adjacent.get(2).emote.name);
    }

    @Test
    public void stacksZeroWidthEmotesOntoPrecedingEmoteAndCapsOverlays() {
        EmoteCatalog catalog = EmoteCatalog.merge(null, null, null, null, null,
                Arrays.asList(
                        normal("peepoClap", "1"),
                        zw("PETPET", "z1"),
                        zw("SnowTime", "z2"),
                        zw("Flower0", "z3"),
                        zw("notL", "z4"),
                        zw("Extra", "z5")));

        List<EmoteTokenizer.Segment> segs = EmoteTokenizer.tokenize(
                "wow peepoClap PETPET SnowTime Flower0 notL Extra gg", catalog);
        assertEquals(3, segs.size());
        assertEquals("wow ", segs.get(0).text);
        assertTrue(segs.get(1).isEmote());
        assertEquals("peepoClap", segs.get(1).emote.name);
        assertEquals(EmoteTokenizer.MAX_ZERO_WIDTH_OVERLAYS, segs.get(1).overlays.size());
        assertEquals("PETPET", segs.get(1).overlays.get(0).name);
        assertEquals("notL", segs.get(1).overlays.get(3).name);
        assertEquals("peepoClap PETPET SnowTime Flower0 notL", segs.get(1).fallbackText());
        assertEquals(" gg", segs.get(2).text);

        // Standalone zero-width emote without a preceding base emote renders on its own.
        List<EmoteTokenizer.Segment> standalone = EmoteTokenizer.tokenize("hi PETPET", catalog);
        assertEquals(2, standalone.size());
        assertEquals("hi ", standalone.get(0).text);
        assertTrue(standalone.get(1).isEmote());
        assertEquals("PETPET", standalone.get(1).emote.name);
        assertTrue(standalone.get(1).overlays.isEmpty());
    }

    @Test
    public void sanitizesCacheKeyAndClampsAspectRatio() {
        Emote wide = new Emote("Wide", "abc/def?1", Emote.Provider.FFZ, "https://example.com/1",
                false, false, 50, 20);
        assertEquals("ffz_abc_def_1", wide.cacheKey());
        assertEquals(2.5f, wide.aspectRatio(0, 0), 0.001f);
        assertEquals(Emote.MAX_ASPECT, wide.aspectRatio(500, 10), 0.001f);
        assertEquals(Emote.MIN_ASPECT, wide.aspectRatio(10, 500), 0.001f);
    }
}
