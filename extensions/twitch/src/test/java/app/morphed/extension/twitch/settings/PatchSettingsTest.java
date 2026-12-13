package app.morphed.extension.twitch.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Song removal is off until switched on, and remembered per channel (as Mor's filter). */
public class PatchSettingsTest {
    @Test
    public void songRemovalIsRememberedPerChannel() {
        PatchSettings.setForTest(true, false);
        List<String> told = new ArrayList<>();
        PatchSettings.Listener listener = (key, on) -> told.add(key + "=" + on);
        PatchSettings.addListener(listener);
        try {
            PatchSettings.watching("channel:a");
            assertFalse("off until switched on", PatchSettings.songRemoval());
            PatchSettings.set(PatchSettings.SONG_REMOVAL, true);
            assertTrue(PatchSettings.songRemoval());

            PatchSettings.watching("channel:b");
            assertFalse("another channel is still off", PatchSettings.songRemoval());
            PatchSettings.watching("channel:a");
            assertTrue("back on the first one: on again", PatchSettings.songRemoval());
            assertTrue(PatchSettings.songRemovalFor("channel:a"));
            assertFalse(PatchSettings.songRemovalFor("channel:b"));

            PatchSettings.set(PatchSettings.SONG_REMOVAL, false);
            assertFalse(PatchSettings.songRemovalFor("channel:a"));
            // switched on; b watched (off); a watched (on again); switched off
            assertEquals("[song_removal=true, song_removal=false, song_removal=true, song_removal=false]", told.toString());
        } finally {
            PatchSettings.removeListener(listener);
        }
    }

    @Test
    public void withoutAStreamThereIsNothingToSwitch() {
        PatchSettings.setForTest(true, false);
        PatchSettings.set(PatchSettings.SONG_REMOVAL, true);
        assertFalse(PatchSettings.songRemoval());
    }

    @Test
    public void aSwitchWithNoStreamGoesBackOff() {
        PatchSettings.setForTest(true, false);
        List<String> told = new ArrayList<>();
        PatchSettings.Listener listener = (key, on) -> told.add(key + "=" + on);
        PatchSettings.addListener(listener);
        try {
            PatchSettings.set(PatchSettings.SONG_REMOVAL, true);
            assertEquals("the switch is told to go back", "[song_removal=false]", told.toString());
        } finally {
            PatchSettings.removeListener(listener);
        }
    }

    @Test
    public void aPastBroadcastHasItsOwnSwitch() {
        PatchSettings.setForTest(true, false);
        PatchSettings.watching("channel:a");
        assertFalse(PatchSettings.watchingVideo());
        PatchSettings.set(PatchSettings.SONG_REMOVAL, true);
        PatchSettings.watching("vod:123");
        assertTrue(PatchSettings.watchingVideo());
        assertFalse("its channel being on doesn't switch it on", PatchSettings.songRemoval());
    }

    @Test
    public void liveTranscriptionDefaultsOffAndToggles() {
        PatchSettings.setForTest(true, false);
        assertFalse("off by default so first enable opts into model download", PatchSettings.liveTranscription());
        assertFalse(PatchSettings.get(PatchSettings.LIVE_TRANSCRIPTION));
        List<String> told = new ArrayList<>();
        PatchSettings.Listener listener = (key, on) -> told.add(key + "=" + on);
        PatchSettings.addListener(listener);
        try {
            PatchSettings.set(PatchSettings.LIVE_TRANSCRIPTION, true);
            assertTrue(PatchSettings.liveTranscription());
            assertTrue(PatchSettings.get(PatchSettings.LIVE_TRANSCRIPTION));
            PatchSettings.set(PatchSettings.LIVE_TRANSCRIPTION, false);
            assertFalse(PatchSettings.liveTranscription());
            assertEquals("[live_transcription=true, live_transcription=false]", told.toString());
        } finally {
            PatchSettings.removeListener(listener);
        }
    }

    @Test
    public void danmakuEmotesAndSlidersDefaultClampAndPersistInMemory() {
        PatchSettings.setForTest(true, false);
        assertTrue("emotes default on", PatchSettings.danmakuEmotes());
        assertTrue(PatchSettings.get(PatchSettings.DANMAKU_EMOTES));
        assertEquals(100, PatchSettings.danmakuTextScale());
        assertEquals(100, PatchSettings.danmakuSpeed());
        assertEquals(100, PatchSettings.danmakuOpacity());
        assertEquals(12, PatchSettings.danmakuMaxLines());
        assertEquals(75, PatchSettings.danmakuArea());

        List<String> told = new ArrayList<>();
        PatchSettings.Listener listener = (key, on) -> told.add(key + "=" + on);
        PatchSettings.addListener(listener);
        try {
            PatchSettings.set(PatchSettings.DANMAKU_EMOTES, false);
            assertFalse(PatchSettings.danmakuEmotes());
            PatchSettings.set(PatchSettings.DANMAKU_EMOTES, true);
            assertTrue(PatchSettings.danmakuEmotes());
            assertEquals("[danmaku_emotes=false, danmaku_emotes=true]", told.toString());
        } finally {
            PatchSettings.removeListener(listener);
        }

        PatchSettings.setDanmakuTextScale(999);
        assertEquals(160, PatchSettings.danmakuTextScale());
        PatchSettings.setDanmakuSpeed(10);
        assertEquals(50, PatchSettings.danmakuSpeed());
        PatchSettings.setDanmakuOpacity(53);
        assertEquals(55, PatchSettings.danmakuOpacity());
        PatchSettings.setDanmakuMaxLines(0);
        assertEquals(1, PatchSettings.danmakuMaxLines());
        PatchSettings.setDanmakuArea(200);
        assertEquals(100, PatchSettings.danmakuArea());

        // Non-persisting preview updates apply immediately in memory; persisting commit keeps the value.
        PatchSettings.setDanmakuTextScale(125, false);
        assertEquals(125, PatchSettings.danmakuTextScale());
        PatchSettings.setDanmakuTextScale(125, true);
        assertEquals(125, PatchSettings.danmakuTextScale());

        PatchSettings.setDanmakuSpeed(150, false);
        assertEquals(150, PatchSettings.danmakuSpeed());
        PatchSettings.setDanmakuOpacity(80, false);
        assertEquals(80, PatchSettings.danmakuOpacity());
        PatchSettings.setDanmakuMaxLines(8, false);
        assertEquals(8, PatchSettings.danmakuMaxLines());
        PatchSettings.setDanmakuArea(50, false);
        assertEquals(50, PatchSettings.danmakuArea());
    }
}
