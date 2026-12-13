package app.morphed.extension.twitch.danmaku;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import app.morphed.extension.twitch.App;
import app.morphed.extension.twitch.patches.DebugLog;
import app.morphed.extension.twitch.settings.PatchSettings;

/**
 * Comments flowing right to left over the video, niconico style. The view covers the whole
 * window but draws only inside the video's rectangle, so the chat beside a portrait player and
 * the sheets over a full-screen one stay clear. It never takes touches.
 *
 * <p>Every comment crosses in the same time, so a long one moves faster than a short one and can
 * catch it: a lane is reused only once the previous comment's tail has fully entered, and a
 * comment that finds no lane waits briefly in a short queue, then is dropped. In a fast chat
 * dropping is the point: flowing everything would bury the video.
 */
public final class DanmakuView extends View implements DanmakuChat.Listener {
    static final long CROSS_MS = DanmakuSettings.BASE_CROSS_MS;
    private static final long QUEUE_WAIT_MS = 2_500;
    private static final int QUEUE_MAX = 40;
    private static final int TEXT_MAX_CHARS = 120;

    static final class Flowing {
        final TwitchIrc.Message message;
        final List<EmoteTokenizer.Segment> segments;
        final EmoteAsset[] assets;
        final EmoteAsset[][] overlayAssets;
        final int lane;
        float textWidth;
        float measuredTextSize;
        boolean measuredWithEmotes;
        float progress;
        long lastUpdateAt;

        Flowing(TwitchIrc.Message message, List<EmoteTokenizer.Segment> segments,
                EmoteAsset[] assets, EmoteAsset[][] overlayAssets,
                int lane, float textWidth, float textSize, boolean measuredWithEmotes, long startedAt) {
            this.message = message;
            this.segments = segments;
            this.assets = assets;
            this.overlayAssets = overlayAssets;
            this.lane = lane;
            this.textWidth = textWidth;
            this.measuredTextSize = textSize;
            this.measuredWithEmotes = measuredWithEmotes;
            this.progress = 0f;
            this.lastUpdateAt = startedAt;
        }

        void clearAsset(int index) {
            if (assets != null && index >= 0 && index < assets.length && assets[index] != null) {
                EmoteAsset a = assets[index];
                assets[index] = null;
                a.releaseDisplay();
            }
            if (overlayAssets != null && index >= 0 && index < overlayAssets.length && overlayAssets[index] != null) {
                EmoteAsset[] ovs = overlayAssets[index];
                overlayAssets[index] = null;
                for (int j = 0; j < ovs.length; j++) {
                    if (ovs[j] != null) {
                        EmoteAsset ov = ovs[j];
                        ovs[j] = null;
                        ov.releaseDisplay();
                    }
                }
            }
        }

        void releaseAssets() {
            if (assets != null) {
                for (int i = 0; i < assets.length; i++) {
                    clearAsset(i);
                }
            }
        }

        void stopAnimations() {
            if (assets != null) {
                for (EmoteAsset a : assets) {
                    if (a != null) a.stopAnimation();
                }
            }
            if (overlayAssets != null) {
                for (EmoteAsset[] ovs : overlayAssets) {
                    if (ovs == null) continue;
                    for (EmoteAsset ov : ovs) {
                        if (ov != null) ov.stopAnimation();
                    }
                }
            }
        }
    }

    private static final class Queued {
        final TwitchIrc.Message message;
        final long queuedAt;

        Queued(TwitchIrc.Message message, long queuedAt) {
            this.message = message;
            this.queuedAt = queuedAt;
        }
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect video = new Rect();
    private final List<Flowing> flowing = new ArrayList<>();
    private final ArrayDeque<Queued> queue = new ArrayDeque<>();
    private boolean videoKnown;
    private boolean drawFailed;

    public DanmakuView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        fill.setColor(0xFFFFFFFF);
        outline.setColor(0xCC000000);
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeJoin(Paint.Join.ROUND);
    }

    /** Where the video is, in this view's coordinates; comments stay inside it. */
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

    public boolean hasVideo() {
        return videoKnown;
    }

    @Override
    public void onMessage(TwitchIrc.Message message) {
        if (message == null || message.text == null || drawFailed) return;
        // Called on the chat thread; the queue and the drawing live on the main thread.
        post(() -> {
            try {
                if (drawFailed) return;
                if (queue.size() >= QUEUE_MAX) queue.pollFirst();
                queue.addLast(new Queued(message, SystemClock.uptimeMillis()));
                invalidate();
            } catch (Throwable t) {
                Log.e(App.TAG, "Queuing a danmaku comment failed", t);
                DebugLog.log("PROBLEM Danmaku queue: " + t);
            }
        });
    }

    @Override
    public void onClear(String messageId, String login) {
        post(() -> {
            try {
                for (int i = flowing.size() - 1; i >= 0; i--) {
                    Flowing comment = flowing.get(i);
                    boolean match = messageId != null ? messageId.equals(comment.message.id)
                            : login != null ? login.equalsIgnoreCase(comment.message.login)
                            : true;
                    if (match) {
                        comment.releaseAssets();
                        flowing.remove(i);
                    }
                }
                queue.removeIf(queued ->
                        messageId != null ? messageId.equals(queued.message.id)
                                : login != null ? login.equalsIgnoreCase(queued.message.login)
                                : true);
                invalidate();
            } catch (Throwable t) {
                Log.e(App.TAG, "Clearing danmaku comments failed", t);
                DebugLog.log("PROBLEM Danmaku clear: " + t);
            }
        });
    }

    /** Drops everything on screen (the channel changed, or danmaku was switched off). */
    public void clearAll() {
        releaseAllFlowing();
        queue.clear();
        invalidate();
    }

    private void releaseAllFlowing() {
        for (int i = 0; i < flowing.size(); i++) {
            flowing.get(i).releaseAssets();
        }
        flowing.clear();
    }

    private float textSize() {
        float density = getResources().getDisplayMetrics().density;
        return DanmakuSettings.textSizePx(video.height(), density, PatchSettings.danmakuTextScale());
    }

    private int laneCount(float textSize) {
        return DanmakuSettings.laneCount(
                video.height(), textSize, PatchSettings.danmakuMaxLines(), PatchSettings.danmakuArea());
    }

    /**
     * A lane whose last comment has fully entered (its tail is on screen), so this one cannot
     * run into it from behind; -1 when every lane is still busy at the right edge.
     */
    static int freeLane(List<Flowing> flowing, int lanes, int videoWidth) {
        boolean[] busy = new boolean[lanes];
        for (Flowing comment : flowing) {
            if (comment.lane < 0 || comment.lane >= lanes) continue;
            float travelled = comment.progress * (videoWidth + comment.textWidth);
            if (travelled < comment.textWidth + 24) busy[comment.lane] = true;
        }
        for (int lane = 0; lane < lanes; lane++) {
            if (!busy[lane]) return lane;
        }
        return -1;
    }

    private float measureFlowing(Flowing comment, float textSize, boolean emotesOn) {
        if (!emotesOn || comment.segments == null || comment.assets == null) {
            return fill.measureText(comment.message.text);
        }
        float emoteH = DanmakuSettings.emoteHeightPx(textSize);
        float total = 0f;
        List<EmoteTokenizer.Segment> segs = comment.segments;
        for (int i = 0; i < segs.size(); i++) {
            EmoteTokenizer.Segment seg = segs.get(i);
            if (!seg.isEmote()) {
                total += fill.measureText(seg.text);
            } else {
                EmoteAsset asset = EmoteManager.isDisabled() ? null : comment.assets[i];
                if (asset != null) {
                    total += emoteH * seg.emote.aspectRatio(asset.intrinsicWidth, asset.intrinsicHeight);
                } else {
                    total += fill.measureText(seg.fallbackText());
                }
            }
        }
        return total;
    }

    void drawFlowing(Canvas canvas, Flowing comment, float x, float baselineY,
                     float emoteOffsetY, float emoteH, int emoteAlpha,
                     boolean emotesOn, long now) {
        if (!emotesOn || comment.segments == null || comment.assets == null) {
            canvas.drawText(comment.message.text, x, baselineY, outline);
            canvas.drawText(comment.message.text, x, baselineY, fill);
            return;
        }
        float cursor = x;
        float emoteTop = baselineY + emoteOffsetY;
        List<EmoteTokenizer.Segment> segs = comment.segments;
        for (int i = 0; i < segs.size(); i++) {
            EmoteTokenizer.Segment seg = segs.get(i);
            if (!seg.isEmote()) {
                canvas.drawText(seg.text, cursor, baselineY, outline);
                canvas.drawText(seg.text, cursor, baselineY, fill);
                cursor += fill.measureText(seg.text);
            } else {
                EmoteAsset asset = EmoteManager.isDisabled() ? null : comment.assets[i];
                if (asset != null) {
                    float baseW = emoteH * seg.emote.aspectRatio(asset.intrinsicWidth, asset.intrinsicHeight);
                    try {
                        asset.draw(canvas, cursor, emoteTop, baseW, emoteH, emoteAlpha, now);
                    } catch (Throwable t) {
                        comment.clearAsset(i);
                        DebugLog.log("PROBLEM Danmaku emote draw (" + seg.emote.name + "): " + t);
                        EmoteManager.recordFatalError();
                        String fallback = seg.fallbackText();
                        canvas.drawText(fallback, cursor, baselineY, outline);
                        canvas.drawText(fallback, cursor, baselineY, fill);
                        cursor += fill.measureText(fallback);
                        comment.textWidth = measureFlowing(comment, fill.getTextSize(),
                                emotesOn && !EmoteManager.isDisabled());
                        continue;
                    }
                    EmoteAsset[] ovs = comment.overlayAssets != null ? comment.overlayAssets[i] : null;
                    if (ovs != null) {
                        for (int j = 0; j < ovs.length; j++) {
                            EmoteAsset ovAsset = ovs[j];
                            if (ovAsset == null) continue;
                            Emote overlay = seg.overlays.get(j);
                            try {
                                float ovW = emoteH * overlay.aspectRatio(
                                        ovAsset.intrinsicWidth, ovAsset.intrinsicHeight);
                                float ovLeft = cursor + (baseW - ovW) / 2f;
                                ovAsset.draw(canvas, ovLeft, emoteTop, ovW, emoteH, emoteAlpha, now);
                            } catch (Throwable t) {
                                ovs[j] = null;
                                ovAsset.releaseDisplay();
                                DebugLog.log("PROBLEM Danmaku overlay emote draw (" + overlay.name + "): " + t);
                                EmoteManager.recordFatalError();
                                float ovTextW = fill.measureText(overlay.name);
                                float ovTextX = cursor + (baseW - ovTextW) / 2f;
                                canvas.drawText(overlay.name, ovTextX, baselineY, outline);
                                canvas.drawText(overlay.name, ovTextX, baselineY, fill);
                            }
                        }
                    }
                    cursor += baseW;
                } else {
                    String fallback = seg.fallbackText();
                    canvas.drawText(fallback, cursor, baselineY, outline);
                    canvas.drawText(fallback, cursor, baselineY, fill);
                    cursor += fill.measureText(fallback);
                }
            }
        }
    }

    private void startQueued(long now, float textSize, int lanes, boolean emotesOn) {
        EmoteCatalog catalog = emotesOn ? EmoteManager.catalog() : EmoteCatalog.EMPTY;
        while (!queue.isEmpty()) {
            Queued head = queue.peekFirst();
            if (now - head.queuedAt > QUEUE_WAIT_MS) {
                queue.pollFirst();
                continue;
            }
            int lane = freeLane(flowing, lanes, video.width());
            if (lane < 0) return;
            queue.pollFirst();
            String text = head.message.text;
            if (text.length() > TEXT_MAX_CHARS) text = text.substring(0, TEXT_MAX_CHARS) + "…";
            TwitchIrc.Message shown = new TwitchIrc.Message(head.message.id, head.message.login,
                    head.message.displayName, text, head.message.color, head.message.roomId);

            List<EmoteTokenizer.Segment> segments = null;
            EmoteAsset[] assets = null;
            EmoteAsset[][] overlayAssets = null;
            if (emotesOn && !catalog.isEmpty()) {
                List<EmoteTokenizer.Segment> tokenized = EmoteTokenizer.tokenize(text, catalog);
                boolean hasEmote = false;
                for (EmoteTokenizer.Segment seg : tokenized) {
                    if (seg.isEmote()) {
                        hasEmote = true;
                        break;
                    }
                }
                if (hasEmote) {
                    segments = tokenized;
                    assets = new EmoteAsset[tokenized.size()];
                    overlayAssets = new EmoteAsset[tokenized.size()][];
                    for (int i = 0; i < tokenized.size(); i++) {
                        EmoteTokenizer.Segment seg = tokenized.get(i);
                        if (!seg.isEmote()) continue;
                        EmoteAsset asset = EmoteManager.getIfLoaded(seg.emote);
                        if (asset != null) {
                            assets[i] = asset;
                            asset.retainDisplay();
                            if (!seg.overlays.isEmpty()) {
                                EmoteAsset[] ovs = new EmoteAsset[seg.overlays.size()];
                                for (int j = 0; j < seg.overlays.size(); j++) {
                                    Emote overlay = seg.overlays.get(j);
                                    EmoteAsset ovAsset = EmoteManager.getIfLoaded(overlay);
                                    if (ovAsset != null) {
                                        ovs[j] = ovAsset;
                                        ovAsset.retainDisplay();
                                    } else {
                                        EmoteManager.prefetch(overlay);
                                    }
                                }
                                overlayAssets[i] = ovs;
                            }
                        } else {
                            EmoteManager.prefetch(seg.emote);
                            for (Emote overlay : seg.overlays) {
                                if (EmoteManager.getIfLoaded(overlay) == null) {
                                    EmoteManager.prefetch(overlay);
                                }
                            }
                        }
                    }
                }
            }

            Flowing item = new Flowing(shown, segments, assets, overlayAssets, lane, 0f, textSize, emotesOn, now);
            try {
                item.textWidth = measureFlowing(item, textSize, emotesOn);
                flowing.add(item);
            } catch (Throwable t) {
                item.releaseAssets();
                throw t;
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!videoKnown || drawFailed || canvas == null) return;
        try {
            long now = SystemClock.uptimeMillis();
            float textSize = textSize();
            long crossMs = DanmakuSettings.crossMs(PatchSettings.danmakuSpeed());
            int opacity = PatchSettings.danmakuOpacity();
            int fillAlpha = DanmakuSettings.fillAlpha(opacity);
            boolean emotesOn = PatchSettings.danmakuEmotes() && !EmoteManager.isDisabled();
            fill.setTextSize(textSize);
            fill.setAlpha(fillAlpha);
            outline.setTextSize(textSize);
            outline.setAlpha(DanmakuSettings.outlineAlpha(opacity));
            outline.setStrokeWidth(Math.max(2f, textSize / 7f));

            for (int i = flowing.size() - 1; i >= 0; i--) {
                Flowing comment = flowing.get(i);
                long dt = Math.max(0L, now - comment.lastUpdateAt);
                comment.lastUpdateAt = now;
                comment.progress += dt / (float) crossMs;
                if (comment.progress >= 1f) {
                    comment.releaseAssets();
                    flowing.remove(i);
                } else if (comment.measuredTextSize != textSize || comment.measuredWithEmotes != emotesOn) {
                    if (!emotesOn && comment.measuredWithEmotes) {
                        comment.stopAnimations();
                    }
                    comment.textWidth = measureFlowing(comment, textSize, emotesOn);
                    comment.measuredTextSize = textSize;
                    comment.measuredWithEmotes = emotesOn;
                }
            }
            int lanes = laneCount(textSize);
            startQueued(now, textSize, lanes, emotesOn);
            if (flowing.isEmpty()) {
                if (!queue.isEmpty()) postInvalidateDelayed(120);
                return;
            }

            int save = canvas.save();
            try {
                canvas.clipRect(video);
                float laneHeight = textSize * 1.4f;
                float emoteH = DanmakuSettings.emoteHeightPx(textSize);
                Paint.FontMetrics fm = fill.getFontMetrics();
                float emoteOffsetY = (fm.ascent + fm.descent - emoteH) / 2f;
                for (Flowing comment : flowing) {
                    if (comment.lane < 0 || comment.lane >= lanes) continue;
                    float x = video.right - comment.progress * (video.width() + comment.textWidth);
                    float y = video.top + textSize + comment.lane * laneHeight;
                    drawFlowing(canvas, comment, x, y, emoteOffsetY, emoteH, fillAlpha,
                            emotesOn && !EmoteManager.isDisabled(), now);
                }
            } finally {
                canvas.restoreToCount(save);
            }
            postInvalidateOnAnimation();
        } catch (Throwable t) {
            drawFailed = true;
            releaseAllFlowing();
            queue.clear();
            Log.e(App.TAG, "Drawing danmaku failed (stopping draw until re-attached)", t);
            DebugLog.log("PROBLEM Danmaku draw: " + Log.getStackTraceString(t));
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        drawFailed = false;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        releaseAllFlowing();
        queue.clear();
    }

    boolean isDrawFailedForTest() {
        return drawFailed;
    }
}
