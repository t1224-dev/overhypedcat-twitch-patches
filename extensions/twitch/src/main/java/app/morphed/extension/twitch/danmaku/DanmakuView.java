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
    static final long CROSS_MS = 7_000;
    private static final long QUEUE_WAIT_MS = 2_500;
    private static final int QUEUE_MAX = 40;
    private static final int TEXT_MAX_CHARS = 120;

    private static final class Flowing {
        final TwitchIrc.Message message;
        final int lane;
        final float textWidth;
        final long startedAt;

        Flowing(TwitchIrc.Message message, int lane, float textWidth, long startedAt) {
            this.message = message;
            this.lane = lane;
            this.textWidth = textWidth;
            this.startedAt = startedAt;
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
                flowing.removeIf(comment ->
                        messageId != null ? messageId.equals(comment.message.id)
                                : login != null ? login.equalsIgnoreCase(comment.message.login)
                                : true);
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
        flowing.clear();
        queue.clear();
        invalidate();
    }

    private float textSize() {
        float density = getResources().getDisplayMetrics().density;
        // About a twelfth of the video's height, kept readable on a small portrait player and
        // from becoming huge in full screen.
        return Math.max(14 * density, Math.min(28 * density, video.height() / 12f));
    }

    private int laneCount(float textSize) {
        // The top three quarters of the video: the bottom keeps the player's own captions and
        // controls readable.
        int lanes = (int) (video.height() * 0.75f / (textSize * 1.4f));
        return Math.max(3, Math.min(12, lanes));
    }

    /**
     * A lane whose last comment has fully entered (its tail is on screen), so this one cannot
     * run into it from behind; -1 when every lane is still busy at the right edge.
     */
    static int freeLane(List<Flowing> flowing, int lanes, long now, int videoWidth) {
        boolean[] busy = new boolean[lanes];
        for (Flowing comment : flowing) {
            if (comment.lane >= lanes) continue;
            float travelled = (now - comment.startedAt) / (float) CROSS_MS
                    * (videoWidth + comment.textWidth);
            if (travelled < comment.textWidth + 24) busy[comment.lane] = true;
        }
        for (int lane = 0; lane < lanes; lane++) {
            if (!busy[lane]) return lane;
        }
        return -1;
    }

    private void startQueued(long now, float textSize) {
        int lanes = laneCount(textSize);
        while (!queue.isEmpty()) {
            Queued head = queue.peekFirst();
            if (now - head.queuedAt > QUEUE_WAIT_MS) {
                queue.pollFirst();
                continue;
            }
            int lane = freeLane(flowing, lanes, now, video.width());
            if (lane < 0) return;
            queue.pollFirst();
            String text = head.message.text;
            if (text.length() > TEXT_MAX_CHARS) text = text.substring(0, TEXT_MAX_CHARS) + "…";
            TwitchIrc.Message shown = new TwitchIrc.Message(head.message.id, head.message.login,
                    head.message.displayName, text, head.message.color);
            flowing.add(new Flowing(shown, lane, fill.measureText(text), now));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!videoKnown || drawFailed || canvas == null) return;
        try {
            long now = SystemClock.uptimeMillis();
            float textSize = textSize();
            fill.setTextSize(textSize);
            outline.setTextSize(textSize);
            outline.setStrokeWidth(Math.max(2f, textSize / 7f));

            flowing.removeIf(comment -> now - comment.startedAt >= CROSS_MS);
            startQueued(now, textSize);
            if (flowing.isEmpty()) {
                if (!queue.isEmpty()) postInvalidateDelayed(120);
                return;
            }

            int save = canvas.save();
            try {
                canvas.clipRect(video);
                float laneHeight = textSize * 1.4f;
                for (Flowing comment : flowing) {
                    float progress = (now - comment.startedAt) / (float) CROSS_MS;
                    float x = video.right - progress * (video.width() + comment.textWidth);
                    float y = video.top + textSize + comment.lane * laneHeight;
                    canvas.drawText(comment.message.text, x, y, outline);
                    canvas.drawText(comment.message.text, x, y, fill);
                }
            } finally {
                canvas.restoreToCount(save);
            }
            postInvalidateOnAnimation();
        } catch (Throwable t) {
            drawFailed = true;
            flowing.clear();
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
        flowing.clear();
        queue.clear();
    }
}
