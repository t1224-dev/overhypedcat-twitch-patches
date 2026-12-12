package app.morphed.extension.twitch.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphed.extension.twitch.transcription.TranscriptionState;

/**
 * Unit tests for on-screen Danmaku / Live transcription quick-toggle placement, hit-testing,
 * and visual state mapping across portrait, landscape, vertical, and compact layouts.
 */
public class OverlayToggleTest {

    // Real Twitch 31.8/32.4 control metrics on a 1080x2400 screen (density ~2.625, 36dp=95px, 8dp=21px, 12dp=32px).

    @Test
    public void portraitTwoButtonsSitAboveMuteAndClearOfPlayPause() {
        // Portrait controls: 0..1080 x 147..733; top row ends at 252; bottom row starts at 628, right edge at 1070.
        // Center play/pause is at x=488..592, y=387..492.
        ControlsLayout.ToggleBar bar = ControlsLayout.toggles(
                0, 147, 1080, 733,
                252, 628, 1070,
                2, 95, 21, 32);
        assertTrue(bar.shown);
        assertEquals(2, bar.count);
        assertEquals(95 * 2 + 21, bar.totalWidth());
        // Flush with right edge of fullscreen button (1070)
        assertEquals(1070 - 211, bar.left);
        assertEquals(1070 - 211, bar.buttonLeft(0));
        assertEquals(1070 - 95, bar.buttonLeft(1));
        assertEquals(1070, bar.buttonLeft(1) + bar.size);
        // Sits a gap above bottom row (628 - 21 - 95 = 512)
        assertEquals(512, bar.top);
        assertTrue("above bottom row", bar.top + bar.size <= 628 - 21);
        assertTrue("below top row", bar.top >= 252 + 21);
        assertTrue("right of play/pause", bar.left > 592);
        assertTrue("below play/pause too", bar.top > 492);
    }

    @Test
    public void landscapeTwoButtonsRespectSafeInsetAndStayClearOfExistingControls() {
        // Landscape controls: 0..2400 x 11..648; top row ends at 116; bottom row starts at 522, right edge at 2275.
        ControlsLayout.ToggleBar bar = ControlsLayout.toggles(
                0, 11, 2400, 648,
                116, 522, 2275,
                2, 95, 21, 32);
        assertTrue(bar.shown);
        assertEquals(2275 - 211, bar.left);
        assertEquals(2275, bar.buttonLeft(1) + bar.size);
        assertEquals(522 - 21 - 95, bar.top);
        assertTrue("clear of top row", bar.top >= 116 + 21);
        assertTrue("clear of center play/pause (x~1200)", bar.left > 1400);
        assertTrue("respects right safe inset", bar.buttonLeft(1) + bar.size <= 2275);
    }

    @Test
    public void singleButtonAlignsFlushRightWhenOnlyOnePatchIncluded() {
        ControlsLayout.ToggleBar bar = ControlsLayout.toggles(
                0, 147, 1080, 733,
                252, 628, 1070,
                1, 95, 21, 32);
        assertTrue(bar.shown);
        assertEquals(1, bar.count);
        assertEquals(95, bar.totalWidth());
        assertEquals(1070 - 95, bar.buttonLeft(0));
        assertEquals(512, bar.top);
    }

    @Test
    public void fallsBackToControlsMarginWhenNoBottomRightAnchorKnown() {
        ControlsLayout.ToggleBar bar = ControlsLayout.toggles(
                0, 100, 1080, 700,
                200, 600, 0,
                2, 95, 21, 32);
        assertTrue(bar.shown);
        assertEquals(1080 - 32 - 211, bar.left);
    }

    @Test
    public void compactSplitScreenCentersBetweenTopAndBottomRows() {
        // Short controls where bottomRowTop - topRowBottom = 110px (tight for a 95px button + 2*21px gaps).
        ControlsLayout.ToggleBar bar = ControlsLayout.toggles(
                0, 0, 1080, 320,
                100, 210, 1060,
                2, 95, 21, 32);
        assertTrue(bar.shown);
        // Centered in the 110px band: 100 + (110 - 95) / 2 = 107
        assertEquals(107, bar.top);
        assertTrue("stays inside controls vertically", bar.top >= 0 && bar.top + bar.size <= 320);
    }

    @Test
    public void hiddenWhenZeroButtonsOrControlsTooNarrow() {
        assertFalse(ControlsLayout.toggles(0, 0, 1080, 700, 100, 600, 1060, 0, 95, 21, 32).shown);
        assertFalse(ControlsLayout.toggles(0, 0, 180, 700, 100, 600, 170, 2, 95, 21, 32).shown);
        assertFalse(ControlsLayout.toggles(0, 0, 1080, 60, 0, 60, 1060, 1, 95, 21, 32).shown);
        // When vertical space between top row and bottom row cannot fit buttons without overlapping
        // the bottom row (mute/fullscreen), hide toggles instead of overlapping fullscreen button.
        assertFalse(ControlsLayout.toggles(0, 0, 1080, 320, 150, 220, 1060, 2, 95, 21, 32).shown);
    }

    @Test
    public void belowTopBarPlacementWorksForVerticalAndVodLayouts() {
        // Vertical view 1080x2400 with top bar ending at y=220
        ControlsLayout.ToggleBar bar = ControlsLayout.togglesBelowTop(
                0, 0, 1080, 2400, 220, 2, 95, 21, 32);
        assertTrue(bar.shown);
        assertEquals(1080 - 32 - 211, bar.left);
        assertEquals(220 + 21, bar.top);
        assertEquals(bar.left + 95 + 21, bar.buttonLeft(1));
    }

    @Test
    public void bottomRowControlFilterExcludesTallSideContainers() {
        // stats row: 644..718, statsRight=405
        assertTrue("mute button", ControlsLayout.isBottomRowControl(850, 628, 733, 644, 718, 405));
        assertTrue("fullscreen button", ControlsLayout.isBottomRowControl(965, 628, 733, 644, 718, 405));
        assertFalse("tall right-hand container spanning whole player",
                ControlsLayout.isBottomRowControl(850, 147, 733, 644, 718, 405));
        assertFalse("full-width bottom bar starting left of statsRight",
                ControlsLayout.isBottomRowControl(0, 628, 733, 644, 718, 405));
        assertFalse("top-right button",
                ControlsLayout.isBottomRowControl(965, 147, 252, 644, 718, 405));
    }

    @Test
    public void closestHitAcceptsOnlyButtonAreasAndNeverStealsVideoTouches() {
        // Candidate 0 (lock): hidden (empty rect)
        // Candidate 1 (danmaku): 859..954, 512..607
        // Candidate 2 (transcription): 975..1070, 512..607 (gap = 21px, slack = 8px -> 5px deadband)
        int[] rects = {
                0, 0, 0, 0,
                859, 512, 954, 607,
                975, 512, 1070, 607,
        };
        int[] slacks = {16, 8, 8};

        assertEquals("center of video misses all buttons", -1, ControlsLayout.closestHit(540, 440, rects, slacks));
        assertEquals("deadband between buttons misses", -1, ControlsLayout.closestHit(964, 560, rects, slacks));
        assertEquals("inside danmaku button", 1, ControlsLayout.closestHit(900, 560, rects, slacks));
        assertEquals("within slack of danmaku button", 1, ControlsLayout.closestHit(853, 560, rects, slacks));
        assertEquals("inside transcription button", 2, ControlsLayout.closestHit(1020, 560, rects, slacks));
        assertEquals("below buttons on mute misses", -1, ControlsLayout.closestHit(900, 680, rects, slacks));
    }

    @Test
    public void closestHitPicksNearestCenterWhenSlacksOverlap() {
        int[] rects = {
                100, 100, 150, 150,
                155, 100, 205, 150,
        };
        int[] slacks = {10, 10};
        // Point x=151 is inside both expanded rects, closer to candidate 0 (center 125 vs 180)
        assertEquals(0, ControlsLayout.closestHit(151, 125, rects, slacks));
        // Point x=154 is closer to candidate 1
        assertEquals(1, ControlsLayout.closestHit(154, 125, rects, slacks));
    }

    @Test
    public void danmakuToggleStateReflectsOnOff() {
        ToggleButtonState on = ToggleButtonState.danmaku(true);
        assertEquals(ToggleButtonState.Visual.ON, on.visual);
        assertEquals(ToggleButtonState.Icon.DANMAKU, on.icon);
        assertEquals(-1, on.progress);
        assertTrue(on.contentDescription.contains("ON"));

        ToggleButtonState off = ToggleButtonState.danmaku(false);
        assertEquals(ToggleButtonState.Visual.OFF, off.visual);
        assertEquals(ToggleButtonState.Icon.DANMAKU, off.icon);
        assertTrue(off.contentDescription.contains("OFF"));
    }

    @Test
    public void transcriptionToggleStateReflectsAllPhases() {
        ToggleButtonState off = ToggleButtonState.transcription(false, TranscriptionState.notDownloaded());
        assertEquals(ToggleButtonState.Visual.OFF, off.visual);
        assertEquals(ToggleButtonState.Icon.TRANSCRIPTION, off.icon);

        ToggleButtonState dl = ToggleButtonState.transcription(
                true, TranscriptionState.downloading(42, 100, "encoder.int8.onnx"));
        assertEquals(ToggleButtonState.Visual.DOWNLOADING, dl.visual);
        assertEquals(ToggleButtonState.Icon.TRANSCRIPTION, dl.icon);
        assertEquals(42, dl.progress);
        assertTrue(dl.contentDescription.contains("42%"));

        ToggleButtonState loading = ToggleButtonState.transcription(true, TranscriptionState.loading());
        assertEquals(ToggleButtonState.Visual.LOADING, loading.visual);
        assertEquals(ToggleButtonState.Icon.TRANSCRIPTION, loading.icon);

        ToggleButtonState listening = ToggleButtonState.transcription(true, TranscriptionState.listening());
        assertEquals(ToggleButtonState.Visual.ON, listening.visual);
        assertEquals(ToggleButtonState.Icon.TRANSCRIPTION, listening.icon);

        ToggleButtonState transcribing = ToggleButtonState.transcription(true, TranscriptionState.transcribing());
        assertEquals(ToggleButtonState.Visual.ON, transcribing.visual);
        assertEquals(ToggleButtonState.Icon.TRANSCRIPTION, transcribing.icon);

        ToggleButtonState idle = ToggleButtonState.transcription(true, TranscriptionState.idle());
        assertEquals(ToggleButtonState.Visual.ON, idle.visual);
        assertEquals(ToggleButtonState.Icon.TRANSCRIPTION, idle.icon);

        ToggleButtonState err = ToggleButtonState.transcription(
                true, TranscriptionState.error("Download failed", "timeout"));
        assertEquals(ToggleButtonState.Visual.ERROR, err.visual);
        assertEquals(ToggleButtonState.Icon.TRANSCRIPTION, err.icon);
        assertTrue(err.contentDescription.contains("Download failed"));
    }

    @Test
    public void toggleButtonStateEqualityAndToStringDistinguishIconAndProgress() {
        ToggleButtonState d1 = ToggleButtonState.danmaku(true);
        ToggleButtonState d2 = ToggleButtonState.danmaku(true);
        ToggleButtonState t1 = ToggleButtonState.transcription(true, TranscriptionState.idle());
        ToggleButtonState dl42 = ToggleButtonState.transcription(
                true, TranscriptionState.downloading(42, 100, "m"));
        ToggleButtonState dl50 = ToggleButtonState.transcription(
                true, TranscriptionState.downloading(50, 100, "m"));

        assertEquals(d1, d2);
        assertEquals(d1.hashCode(), d2.hashCode());
        assertFalse(d1.equals(t1));
        assertFalse(dl42.equals(dl50));
        assertTrue(d1.toString().contains("DANMAKU"));
        assertTrue(dl42.toString().contains("42%"));
    }

    @Test
    public void patchSettingsSyncsDanmakuAndTranscriptionStates() {
        app.morphed.extension.twitch.settings.PatchSettings.setForTest(true, false);
        ToggleButtonState[] seenDanmaku = {ToggleButtonState.danmaku(
                app.morphed.extension.twitch.settings.PatchSettings.danmakuChat())};
        ToggleButtonState[] seenTranscription = {ToggleButtonState.transcription(
                app.morphed.extension.twitch.settings.PatchSettings.liveTranscription(), null)};
        app.morphed.extension.twitch.settings.PatchSettings.Listener listener = (key, on) -> {
            if (app.morphed.extension.twitch.settings.PatchSettings.DANMAKU_CHAT.equals(key)) {
                seenDanmaku[0] = ToggleButtonState.danmaku(on);
            } else if (app.morphed.extension.twitch.settings.PatchSettings.LIVE_TRANSCRIPTION.equals(key)) {
                seenTranscription[0] = ToggleButtonState.transcription(on, null);
            }
        };
        app.morphed.extension.twitch.settings.PatchSettings.addListener(listener);
        try {
            assertEquals(ToggleButtonState.Visual.ON, seenDanmaku[0].visual);
            assertEquals(ToggleButtonState.Visual.OFF, seenTranscription[0].visual);

            app.morphed.extension.twitch.settings.PatchSettings.set(
                    app.morphed.extension.twitch.settings.PatchSettings.DANMAKU_CHAT, false);
            assertEquals(ToggleButtonState.Visual.OFF, seenDanmaku[0].visual);
            assertFalse(app.morphed.extension.twitch.settings.PatchSettings.danmakuChat());

            app.morphed.extension.twitch.settings.PatchSettings.set(
                    app.morphed.extension.twitch.settings.PatchSettings.LIVE_TRANSCRIPTION, true);
            assertEquals(ToggleButtonState.Visual.ON, seenTranscription[0].visual);
            assertTrue(app.morphed.extension.twitch.settings.PatchSettings.liveTranscription());
        } finally {
            app.morphed.extension.twitch.settings.PatchSettings.removeListener(listener);
        }
    }
}
