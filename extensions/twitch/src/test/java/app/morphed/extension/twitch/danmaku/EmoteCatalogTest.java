package app.morphed.extension.twitch.danmaku;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;

public class EmoteCatalogTest {
    private static Emote emote(String name, String id, Emote.Provider provider) {
        return new Emote(name, id, provider, "https://example.com/" + id, false, false, 32, 32);
    }

    @Test
    public void channelOverridesGlobalAndProvidersFollow7tvBttvFfzPriority() {
        Emote ffzG = emote("Clash", "ffz-g", Emote.Provider.FFZ);
        Emote bttvG = emote("Clash", "bttv-g", Emote.Provider.BTTV);
        Emote sevenG = emote("Clash", "7tv-g", Emote.Provider.SEVEN_TV);

        // Global scope: 7TV > BTTV > FFZ
        EmoteCatalog globalsOnly = EmoteCatalog.merge(
                Collections.singletonList(ffzG),
                Collections.singletonList(bttvG),
                Collections.singletonList(sevenG),
                null, null, null);
        assertEquals("7tv-g", globalsOnly.lookup("Clash").id);

        EmoteCatalog bttvBeatsFfz = EmoteCatalog.merge(
                Collections.singletonList(ffzG),
                Collections.singletonList(bttvG),
                null, null, null, null);
        assertEquals("bttv-g", bttvBeatsFfz.lookup("Clash").id);

        // Channel FFZ beats Global 7TV
        Emote ffzC = emote("Clash", "ffz-c", Emote.Provider.FFZ);
        EmoteCatalog channelBeatsGlobal = EmoteCatalog.merge(
                null, null, Collections.singletonList(sevenG),
                Collections.singletonList(ffzC), null, null);
        assertEquals("ffz-c", channelBeatsGlobal.lookup("Clash").id);

        // Channel scope: 7TV > BTTV > FFZ
        Emote bttvC = emote("Clash", "bttv-c", Emote.Provider.BTTV);
        Emote sevenC = emote("Clash", "7tv-c", Emote.Provider.SEVEN_TV);
        EmoteCatalog all = EmoteCatalog.merge(
                Collections.singletonList(ffzG),
                Collections.singletonList(bttvG),
                Collections.singletonList(sevenG),
                Collections.singletonList(ffzC),
                Collections.singletonList(bttvC),
                Collections.singletonList(sevenC));
        assertEquals("7tv-c", all.lookup("Clash").id);
        assertEquals(1, all.size());
    }

    @Test
    public void emptyCatalogHandlesNullAndMissingLookups() {
        EmoteCatalog empty = EmoteCatalog.merge(null, null, null, null, null, null);
        assertTrue(empty.isEmpty());
        assertNull(empty.lookup(null));
        assertNull(empty.lookup(""));
        assertNull(empty.lookup("Kappa"));
    }
}
