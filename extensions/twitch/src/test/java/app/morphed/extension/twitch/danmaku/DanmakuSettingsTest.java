package app.morphed.extension.twitch.danmaku;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class DanmakuSettingsTest {
    @Test
    public void defaultsMatchOriginalDanmakuAppearance() {
        // Original: 7s crossing, 100% fill (0xFF) / 0xCC outline, 75% area, 3..12 lanes.
        assertEquals(7_000L, DanmakuSettings.crossMs(DanmakuSettings.SPEED_DEFAULT));
        assertEquals(0xFF, DanmakuSettings.fillAlpha(DanmakuSettings.OPACITY_DEFAULT));
        assertEquals(0xCC, DanmakuSettings.outlineAlpha(DanmakuSettings.OPACITY_DEFAULT));

        float density = 3f;
        int videoHeight = 1080;
        float expectedText = Math.max(14f * density, Math.min(28f * density, videoHeight / 12f));
        assertEquals(expectedText,
                DanmakuSettings.textSizePx(videoHeight, density, DanmakuSettings.TEXT_SCALE_DEFAULT), 0.01f);

        int expectedLanes = Math.max(3, Math.min(12, (int) (videoHeight * 0.75f / (expectedText * 1.4f))));
        assertEquals(expectedLanes, DanmakuSettings.laneCount(
                videoHeight, expectedText, DanmakuSettings.MAX_LINES_DEFAULT, DanmakuSettings.AREA_DEFAULT));
    }

    @Test
    public void clampsAndSnapsValuesToValidSteps() {
        assertEquals(60, DanmakuSettings.clampTextScale(10));
        assertEquals(160, DanmakuSettings.clampTextScale(500));
        assertEquals(105, DanmakuSettings.clampTextScale(103));
        assertEquals(100, DanmakuSettings.clampTextScale(102));

        assertEquals(50, DanmakuSettings.clampSpeed(0));
        assertEquals(200, DanmakuSettings.clampSpeed(999));
        assertEquals(130, DanmakuSettings.clampSpeed(126));

        assertEquals(20, DanmakuSettings.clampOpacity(-10));
        assertEquals(100, DanmakuSettings.clampOpacity(150));
        assertEquals(55, DanmakuSettings.clampOpacity(54));

        assertEquals(1, DanmakuSettings.clampMaxLines(0));
        assertEquals(20, DanmakuSettings.clampMaxLines(50));
        assertEquals(7, DanmakuSettings.clampMaxLines(7));

        assertEquals(25, DanmakuSettings.clampArea(5));
        assertEquals(100, DanmakuSettings.clampArea(120));
        assertEquals(75, DanmakuSettings.clampArea(74));
    }

    @Test
    public void sliderProgressRoundTripsAllRanges() {
        assertRoundTrip(DanmakuSettings.TEXT_SCALE_MIN, DanmakuSettings.TEXT_SCALE_MAX,
                DanmakuSettings.TEXT_SCALE_STEP, DanmakuSettings.TEXT_SCALE_DEFAULT);
        assertRoundTrip(DanmakuSettings.SPEED_MIN, DanmakuSettings.SPEED_MAX,
                DanmakuSettings.SPEED_STEP, DanmakuSettings.SPEED_DEFAULT);
        assertRoundTrip(DanmakuSettings.OPACITY_MIN, DanmakuSettings.OPACITY_MAX,
                DanmakuSettings.OPACITY_STEP, DanmakuSettings.OPACITY_DEFAULT);
        assertRoundTrip(DanmakuSettings.MAX_LINES_MIN, DanmakuSettings.MAX_LINES_MAX,
                DanmakuSettings.MAX_LINES_STEP, DanmakuSettings.MAX_LINES_DEFAULT);
        assertRoundTrip(DanmakuSettings.AREA_MIN, DanmakuSettings.AREA_MAX,
                DanmakuSettings.AREA_STEP, DanmakuSettings.AREA_DEFAULT);
    }

    private static void assertRoundTrip(int min, int max, int step, int def) {
        int steps = DanmakuSettings.steps(min, max, step);
        assertEquals(0, DanmakuSettings.progressOf(min - 100, min, max, step));
        assertEquals(steps, DanmakuSettings.progressOf(max + 100, min, max, step));
        assertEquals(min, DanmakuSettings.valueOf(-5, min, max, step));
        assertEquals(max, DanmakuSettings.valueOf(steps + 5, min, max, step));
        int pDef = DanmakuSettings.progressOf(def, min, max, step);
        assertEquals(def, DanmakuSettings.valueOf(pDef, min, max, step));
    }

    @Test
    public void speedOpacityLaneCountAndEmoteHeightScaleProperly() {
        assertEquals(14_000L, DanmakuSettings.crossMs(50));
        assertEquals(3_500L, DanmakuSettings.crossMs(200));

        assertEquals(128, DanmakuSettings.fillAlpha(50));
        assertEquals(102, DanmakuSettings.outlineAlpha(50));

        // Respects maxLines < 3 when the user explicitly selects 1 or 2 lines.
        assertEquals(1, DanmakuSettings.laneCount(1080, 48f, 1, 100));
        assertEquals(2, DanmakuSettings.laneCount(1080, 48f, 2, 100));
        // Higher area allows more lanes when maxLines permits.
        int area50 = DanmakuSettings.laneCount(1080, 48f, 20, 50);
        int area100 = DanmakuSettings.laneCount(1080, 48f, 20, 100);
        assertTrue(area100 > area50);

        float smallText = DanmakuSettings.textSizePx(1080, 3f, 60);
        float largeText = DanmakuSettings.textSizePx(1080, 3f, 160);
        assertTrue(largeText > smallText);
        assertEquals(largeText / smallText,
                DanmakuSettings.emoteHeightPx(largeText) / DanmakuSettings.emoteHeightPx(smallText), 0.001f);
    }

    @Test
    public void formatsHumanReadableLabels() {
        assertEquals("100%", DanmakuSettings.formatTextScale(100));
        assertEquals("0.5x", DanmakuSettings.formatSpeed(50));
        assertEquals("1.0x", DanmakuSettings.formatSpeed(100));
        assertEquals("2.0x", DanmakuSettings.formatSpeed(200));
        assertEquals("80%", DanmakuSettings.formatOpacity(80));
        assertEquals("12", DanmakuSettings.formatMaxLines(12));
        assertEquals("75%", DanmakuSettings.formatArea(75));
    }
}
