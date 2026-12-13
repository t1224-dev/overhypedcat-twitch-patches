package app.morphed.extension.twitch.danmaku;

import java.util.Locale;

/**
 * Pure-Java ranges, defaults, clamping, slider conversion, and layout math for Danmaku settings.
 * Defaults match the original hardcoded DanmakuView values so untouched installs look identical:
 * 100% text size, 1.0x speed (7 s cross), 100% opacity, up to 12 lanes, top 75% of the video.
 */
public final class DanmakuSettings {
    public static final long BASE_CROSS_MS = 7_000L;
    public static final int BASE_FILL_ALPHA = 0xFF;
    public static final int BASE_OUTLINE_ALPHA = 0xCC;

    public static final int TEXT_SCALE_MIN = 60;
    public static final int TEXT_SCALE_MAX = 160;
    public static final int TEXT_SCALE_STEP = 5;
    public static final int TEXT_SCALE_DEFAULT = 100;

    /** Speed in percent of default (100 = 1.0x = 7.0 s crossing time). */
    public static final int SPEED_MIN = 50;
    public static final int SPEED_MAX = 200;
    public static final int SPEED_STEP = 10;
    public static final int SPEED_DEFAULT = 100;

    public static final int OPACITY_MIN = 20;
    public static final int OPACITY_MAX = 100;
    public static final int OPACITY_STEP = 5;
    public static final int OPACITY_DEFAULT = 100;

    public static final int MAX_LINES_MIN = 1;
    public static final int MAX_LINES_MAX = 20;
    public static final int MAX_LINES_STEP = 1;
    public static final int MAX_LINES_DEFAULT = 12;

    public static final int AREA_MIN = 25;
    public static final int AREA_MAX = 100;
    public static final int AREA_STEP = 5;
    public static final int AREA_DEFAULT = 75;

    private DanmakuSettings() {
    }

    /** Clamps {@code value} to {@code [min, max]} and snaps to the nearest step from {@code min}. */
    public static int clampStep(int value, int min, int max, int step) {
        if (value <= min) return min;
        if (value >= max) return max;
        int steps = Math.round((value - min) / (float) step);
        int snapped = min + steps * step;
        return Math.max(min, Math.min(max, snapped));
    }

    public static int steps(int min, int max, int step) {
        return (max - min) / step;
    }

    public static int progressOf(int value, int min, int max, int step) {
        int clamped = clampStep(value, min, max, step);
        return (clamped - min) / step;
    }

    public static int valueOf(int progress, int min, int max, int step) {
        int maxSteps = steps(min, max, step);
        int p = Math.max(0, Math.min(maxSteps, progress));
        return min + p * step;
    }

    public static int clampTextScale(int percent) {
        return clampStep(percent, TEXT_SCALE_MIN, TEXT_SCALE_MAX, TEXT_SCALE_STEP);
    }

    public static int clampSpeed(int percent) {
        return clampStep(percent, SPEED_MIN, SPEED_MAX, SPEED_STEP);
    }

    public static int clampOpacity(int percent) {
        return clampStep(percent, OPACITY_MIN, OPACITY_MAX, OPACITY_STEP);
    }

    public static int clampMaxLines(int lines) {
        return clampStep(lines, MAX_LINES_MIN, MAX_LINES_MAX, MAX_LINES_STEP);
    }

    public static int clampArea(int percent) {
        return clampStep(percent, AREA_MIN, AREA_MAX, AREA_STEP);
    }

    /** Computed comment text size in px: default adaptive size scaled by {@code textScalePercent}. */
    public static float textSizePx(int videoHeight, float density, int textScalePercent) {
        float safeDensity = density > 0f ? density : 1f;
        float base = Math.max(14f * safeDensity, Math.min(28f * safeDensity, videoHeight / 12f));
        float scaled = base * (clampTextScale(textScalePercent) / 100f);
        return Math.max(8f * safeDensity, scaled);
    }

    /** Emote display height in px, proportional to the comment text size. */
    public static float emoteHeightPx(float textSizePx) {
        return textSizePx * 1.2f;
    }

    /** Time in milliseconds for a comment to cross the video at {@code speedPercent}. */
    public static long crossMs(int speedPercent) {
        int speed = clampSpeed(speedPercent);
        return Math.round(BASE_CROSS_MS * 100.0 / speed);
    }

    public static int fillAlpha(int opacityPercent) {
        return Math.round(BASE_FILL_ALPHA * (clampOpacity(opacityPercent) / 100f));
    }

    public static int outlineAlpha(int opacityPercent) {
        return Math.round(BASE_OUTLINE_ALPHA * (clampOpacity(opacityPercent) / 100f));
    }

    /**
     * Number of lanes that fit in the configured top fraction of the video, capped by
     * {@code maxLines}. With the default settings (75%, max 12), this matches the original
     * {@code Math.max(3, Math.min(12, lanes))} behavior.
     */
    public static int laneCount(int videoHeight, float textSizePx, int maxLines, int areaPercent) {
        int max = clampMaxLines(maxLines);
        int area = clampArea(areaPercent);
        if (textSizePx <= 0f || videoHeight <= 0) return Math.min(3, max);
        int fit = (int) (videoHeight * (area / 100f) / (textSizePx * 1.4f));
        int minLanes = Math.min(3, max);
        return Math.max(minLanes, Math.min(max, fit));
    }

    public static String formatTextScale(int percent) {
        return clampTextScale(percent) + "%";
    }

    public static String formatSpeed(int percent) {
        int clamped = clampSpeed(percent);
        return String.format(Locale.ROOT, "%.1fx", clamped / 100f);
    }

    public static String formatOpacity(int percent) {
        return clampOpacity(percent) + "%";
    }

    public static String formatMaxLines(int lines) {
        return String.valueOf(clampMaxLines(lines));
    }

    public static String formatArea(int percent) {
        return clampArea(percent) + "%";
    }
}
