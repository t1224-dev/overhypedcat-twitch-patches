package app.morphed.extension.twitch.transcription;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import java.util.List;

import app.morphed.extension.twitch.App;
import app.morphed.extension.twitch.patches.DebugLog;

/**
 * Draws the latest two finalized subtitle lines at the bottom of the visible video rectangle.
 *
 * <p>Covers the window like {@code DanmakuView}, clips strictly to the video rectangle, and never
 * takes touches. Redraws only when subtitles arrive, expire, or the video rectangle moves.
 */
public final class SubtitleView extends View implements LiveTranscription.SubtitleListener {
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect video = new Rect();
    private final RectF box = new RectF();
    private final SubtitleBuffer buffer = new SubtitleBuffer();
    private boolean videoKnown;
    private boolean drawFailed;

    private final Runnable expireTick = this::invalidate;

    public SubtitleView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);

        bgPaint.setColor(0xA8000000);
        bgPaint.setStyle(Paint.Style.FILL);

        fill.setColor(0xFFFFFFFF);
        fill.setTextAlign(Paint.Align.CENTER);

        outline.setColor(0xCC000000);
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeJoin(Paint.Join.ROUND);
        outline.setTextAlign(Paint.Align.CENTER);
    }

    public void setVideoRect(Rect rect) {
        if (rect == null || rect.width() < 200 || rect.height() < 120) {
            if (videoKnown) {
                videoKnown = false;
                invalidate();
            }
            return;
        }
        if (!videoKnown || !video.equals(rect)) {
            video.set(rect);
            videoKnown = true;
            invalidate();
        }
    }

    @Override
    public void onSubtitle(String text) {
        if (text == null || drawFailed) return;
        post(() -> {
            try {
                if (drawFailed) return;
                long now = SystemClock.uptimeMillis();
                if (buffer.append(text, now)) {
                    scheduleExpiry(now);
                    invalidate();
                }
            } catch (Throwable t) {
                Log.e(App.TAG, "Updating subtitle failed", t);
                DebugLog.log("PROBLEM Subtitle update: " + t);
            }
        });
    }

    @Override
    public void onClear() {
        post(() -> {
            try {
                clearAll();
            } catch (Throwable t) {
                Log.e(App.TAG, "Clearing subtitles failed", t);
                DebugLog.log("PROBLEM Subtitle clear: " + t);
            }
        });
    }

    public void clearAll() {
        removeCallbacks(expireTick);
        buffer.clear();
        invalidate();
    }

    private void scheduleExpiry(long now) {
        removeCallbacks(expireTick);
        long remaining = buffer.remainingMs(now);
        if (remaining > 0) {
            postDelayed(expireTick, remaining + 50);
        }
    }

    private float textSize() {
        float density = getResources().getDisplayMetrics().density;
        return Math.max(13f * density, Math.min(22f * density, video.height() / 16f));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!videoKnown || drawFailed || canvas == null) return;
        try {
            long now = SystemClock.uptimeMillis();
            List<String> lines = buffer.visibleLines(now);
            if (lines.isEmpty()) return;

            float density = getResources().getDisplayMetrics().density;
            float textSize = textSize();
            fill.setTextSize(textSize);
            outline.setTextSize(textSize);
            outline.setStrokeWidth(Math.max(2f, textSize / 8f));

            // Re-wrap if the video is narrow (e.g. portrait/mini player) so lines stay inside the box.
            float padH = 10f * density;
            float padV = 6f * density;
            float sideMargin = 12f * density;
            float maxTextWidth = Math.max(80f * density, video.width() - 2f * (sideMargin + padH));
            List<String> displayLines = fitLines(lines, maxTextWidth);
            if (displayLines.isEmpty()) return;

            float maxWidth = 0f;
            for (String line : displayLines) {
                maxWidth = Math.max(maxWidth, fill.measureText(line));
            }

            Paint.FontMetrics fm = fill.getFontMetrics();
            float lineHeight = (fm.descent - fm.ascent) * 1.2f;
            float boxHeight = lineHeight * displayLines.size() + padV * 2f;
            float boxWidth = Math.min(video.width() - 2f * sideMargin, maxWidth + padH * 2f);

            float bottomMargin = Math.max(10f * density, Math.min(36f * density, video.height() * 0.06f));
            float cx = video.exactCenterX();
            float bottom = video.bottom - bottomMargin;
            float top = Math.max(video.top + 4f * density, bottom - boxHeight);
            box.set(cx - boxWidth / 2f, top, cx + boxWidth / 2f, bottom);

            int save = canvas.save();
            try {
                canvas.clipRect(video);
                float radius = 8f * density;
                canvas.drawRoundRect(box, radius, radius, bgPaint);

                float baseline = top + padV - fm.ascent;
                for (String line : displayLines) {
                    canvas.drawText(line, cx, baseline, outline);
                    canvas.drawText(line, cx, baseline, fill);
                    baseline += lineHeight;
                }
            } finally {
                canvas.restoreToCount(save);
            }
        } catch (Throwable t) {
            drawFailed = true;
            removeCallbacks(expireTick);
            buffer.clear();
            Log.e(App.TAG, "Drawing subtitles failed (stopping draw until re-attached)", t);
            DebugLog.log("PROBLEM Subtitle draw: " + Log.getStackTraceString(t));
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        drawFailed = false;
    }

    /** Ensures at most 2 lines fit within {@code maxTextWidth}, trimming excess from the oldest end. */
    private List<String> fitLines(List<String> lines, float maxTextWidth) {
        java.util.ArrayList<String> fitted = new java.util.ArrayList<>(2);
        for (String line : lines) {
            if (fill.measureText(line) <= maxTextWidth) {
                fitted.add(line);
            } else {
                // Estimate chars per line from average character width and wrap with SubtitleBuffer.
                float avgChar = fill.measureText(line) / Math.max(1, line.length());
                int chars = Math.max(8, (int) Math.floor(maxTextWidth / Math.max(1f, avgChar)));
                fitted.addAll(SubtitleBuffer.wrapLines(line, chars));
            }
        }
        while (fitted.size() > SubtitleBuffer.DEFAULT_MAX_LINES) {
            fitted.remove(0);
        }
        return fitted;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(expireTick);
        buffer.clear();
    }
}
