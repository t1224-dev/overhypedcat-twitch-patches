package app.morphed.extension.twitch.transcription;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseArray;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;

import app.morphed.extension.twitch.App;
import app.morphed.extension.twitch.Included;
import app.morphed.extension.twitch.patches.DebugLog;
import app.morphed.extension.twitch.settings.PatchSettings;

/**
 * Manages {@link SubtitleView} over the player and clips it to the visible video rectangle, hiding
 * it whenever the player's Options sheet is open.
 *
 * <p>The overlay view, its {@link ViewTreeObserver.OnPreDrawListener}, and its periodic sync tick are
 * attached to the activity's decor view <strong>only while Live transcription is switched ON and the
 * activity is active</strong>. When OFF or paused, the view is completely removed from decor and the
 * timer stops (preventing background wakeups and any decor/layout interference).
 */
public final class SubtitleOverlay {
    private static final int TAG_KEY = 0x7e000105;
    private static final String[] VIDEO_AREAS = {
            "player-controls-tap-layer", "player_view_delegate",
            "player-controls-overlay", "skyline-controls-overlay", "player_overlay",
            "player_overlay_container",
    };
    private static final String[] OPTIONS_ROWS = {"playback-audio-only", "playback-video-stats",
            "playback-ad-stats", "playback-captions-settings", "playback-landscape-alerts",
            "playback-pip-auto-popout"};
    private static final long TICK_MS = 500L;
    private static final long VIDEO_SEARCH_GAP_MS = 150L;
    private static final int MAX_CONSECUTIVE_FAILURES = 3;

    private static int testIdKey;
    private static final SparseArray<String> RESOURCE_NAMES = new SparseArray<>();

    private final Activity activity;
    private final ViewGroup decor;
    private SubtitleView view;
    private boolean viewAttached;
    private boolean preDrawRegistered;
    private boolean active = true;
    private boolean destroyed;
    private boolean disabled;
    private int consecutiveFailures;
    private boolean failureLogged;

    private String channel;
    private boolean optionsOpen;
    private int nativeOptionsId;

    private WeakReference<View> cachedVideoArea = new WeakReference<>(null);
    private boolean cachedAreaIsNamed;
    private long videoSearchedAt;
    private final Rect visibleRect = new Rect();
    private final int[] decorAt = new int[2];

    private final ViewTreeObserver.OnPreDrawListener follow = () -> {
        followSafely();
        return true;
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (destroyed || disabled || !active || !viewAttached || view == null || !view.isAttachedToWindow()) {
                return;
            }
            try {
                if (!Included.liveTranscription() || !PatchSettings.liveTranscription()) {
                    detachView("turned off");
                    LiveTranscription.sync();
                    return;
                }
                if (activity.isFinishing() || activity.isDestroyed() || isInPictureInPicture(activity)) {
                    detachView(isInPictureInPicture(activity) ? "pip" : "activity finishing");
                    return;
                }
                optionsOpen = optionsOpen();
                LiveTranscription.sync();
                String now = PatchSettings.watchingChannel();
                if (channel == null ? now != null : !channel.equals(now)) {
                    channel = now;
                    view.clearAll();
                }
                if (PatchSettings.watchingVideo()) {
                    view.clearAll();
                }
                if (!cachedAreaIsNamed) {
                    cachedVideoArea = new WeakReference<>(null);
                }
                consecutiveFailures = 0;
                if (viewAttached && active && !destroyed && !disabled) {
                    view.postDelayed(this, TICK_MS);
                }
            } catch (Throwable t) {
                recordFailure("tick", t);
                if (!disabled && viewAttached && view != null) {
                    view.postDelayed(this, TICK_MS);
                }
            }
        }
    };

    private final PatchSettings.Listener settingsListener = (key, on) -> {
        if (!PatchSettings.LIVE_TRANSCRIPTION.equals(key)) return;
        App.onMain(() -> {
            if (destroyed) return;
            try {
                if (on) {
                    disabled = false;
                    consecutiveFailures = 0;
                    failureLogged = false;
                }
                updateAttachment();
            } catch (Throwable t) {
                recordFailure("settings toggle", t);
            }
        });
    };

    private final View.OnAttachStateChangeListener decorAttachListener = new View.OnAttachStateChangeListener() {
        @Override
        public void onViewAttachedToWindow(View v) {
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            cleanup();
        }
    };

    private SubtitleOverlay(Activity activity, ViewGroup decor) {
        this.activity = activity;
        this.decor = decor;
        PatchSettings.addListener(settingsListener);
        decor.addOnAttachStateChangeListener(decorAttachListener);
        updateAttachment();
    }

    /** Called on the activity's layout changes ({@code Screens}), like {@code DanmakuOverlay}. */
    public static void scan(Activity activity, View root) {
        if (!Included.liveTranscription()) return;
        if (activity == null || root == null || activity.isFinishing() || activity.isDestroyed()) return;
        try {
            if (testIdKey == 0) {
                testIdKey = activity.getResources().getIdentifier(
                        "react_test_id", "id", activity.getPackageName());
                if (testIdKey == 0) testIdKey = -1;
            }
            Window window = activity.getWindow();
            if (window == null) return;
            View decorView = window.getDecorView();
            if (!(decorView instanceof ViewGroup)) return;
            SubtitleOverlay overlay = (SubtitleOverlay) decorView.getTag(TAG_KEY);
            if (overlay == null) {
                if (findVideoArea(root, null) == null) return;
                overlay = new SubtitleOverlay(activity, (ViewGroup) decorView);
                decorView.setTag(TAG_KEY, overlay);
                return;
            }
            overlay.onLayoutScan();
        } catch (Throwable t) {
            Log.e(App.TAG, "Scanning for subtitle overlay failed", t);
            DebugLog.log("PROBLEM Subtitle overlay scan: " + Log.getStackTraceString(t));
        }
    }

    /** The screen resumed: re-attach the overlay and timer if Live transcription is ON. */
    public static void resumed(Activity activity) {
        SubtitleOverlay overlay = of(activity);
        if (overlay == null) return;
        try {
            overlay.active = true;
            overlay.updateAttachment();
        } catch (Throwable t) {
            overlay.recordFailure("resumed", t);
        }
    }

    /** The screen went away: stop the periodic sync timer and detach the overlay view. */
    public static void paused(Activity activity) {
        SubtitleOverlay overlay = of(activity);
        if (overlay == null) return;
        try {
            overlay.active = false;
            overlay.detachView("paused");
        } catch (Throwable t) {
            Log.e(App.TAG, "Pausing subtitle overlay failed", t);
            DebugLog.log("PROBLEM Subtitle overlay pause: " + Log.getStackTraceString(t));
        }
    }

    /** The activity was destroyed: permanently release listeners and detach the view. */
    public static void destroyed(Activity activity) {
        SubtitleOverlay overlay = of(activity);
        if (overlay != null) {
            overlay.cleanup();
        }
    }

    private static SubtitleOverlay of(Activity activity) {
        if (activity == null) return null;
        try {
            Window window = activity.getWindow();
            if (window == null) return null;
            Object tag = window.getDecorView().getTag(TAG_KEY);
            return tag instanceof SubtitleOverlay ? (SubtitleOverlay) tag : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private void onLayoutScan() {
        if (destroyed || disabled) return;
        updateAttachment();
        if (viewAttached) {
            if (!isAlive(cachedVideoArea.get())) {
                videoSearchedAt = 0;
            }
            followSafely();
        }
    }

    private void updateAttachment() {
        if (destroyed || disabled) {
            detachView(destroyed ? "destroyed" : "disabled");
            return;
        }
        boolean wantAttached = active
                && !isInPictureInPicture(activity)
                && Included.liveTranscription()
                && PatchSettings.liveTranscription()
                && !activity.isFinishing()
                && !activity.isDestroyed();
        if (wantAttached) {
            attachView();
        } else {
            detachView(isInPictureInPicture(activity) ? "pip" : active ? "off" : "inactive");
        }
    }

    private static boolean isInPictureInPicture(Activity activity) {
        return Build.VERSION.SDK_INT >= 24 && activity != null && activity.isInPictureInPictureMode();
    }

    private void attachView() {
        if (viewAttached) return;
        if (view == null) {
            view = new SubtitleView(activity);
        }
        ViewParent parent = view.getParent();
        if (parent != decor) {
            if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(view);
            decor.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        viewAttached = true;
        LiveTranscription.addSubtitleListener(view);
        if (!preDrawRegistered) {
            ViewTreeObserver vto = decor.getViewTreeObserver();
            if (vto != null && vto.isAlive()) {
                vto.addOnPreDrawListener(follow);
                preDrawRegistered = true;
            }
        }
        view.removeCallbacks(tick);
        view.post(tick);
        if (DebugLog.isOn()) DebugLog.log("Subtitle overlay: attached to decor");
        followSafely();
    }

    private void detachView(String reason) {
        boolean wasAttached = viewAttached;
        viewAttached = false;
        cachedVideoArea = new WeakReference<>(null);
        cachedAreaIsNamed = false;
        if (preDrawRegistered) {
            preDrawRegistered = false;
            try {
                ViewTreeObserver vto = decor.getViewTreeObserver();
                if (vto != null && vto.isAlive()) {
                    vto.removeOnPreDrawListener(follow);
                }
            } catch (Throwable ignored) {
            }
        }
        if (view != null) {
            try {
                view.removeCallbacks(tick);
            } catch (Throwable ignored) {
            }
            try {
                LiveTranscription.removeSubtitleListener(view);
            } catch (Throwable ignored) {
            }
            try {
                view.clearAll();
            } catch (Throwable ignored) {
            }
            try {
                ViewParent parent = view.getParent();
                if (parent instanceof ViewGroup) {
                    ((ViewGroup) parent).removeView(view);
                }
            } catch (Throwable ignored) {
            }
        }
        if (wasAttached && DebugLog.isOn()) {
            DebugLog.log("Subtitle overlay: detached from decor (" + reason + ")");
        }
    }

    private void cleanup() {
        if (destroyed) return;
        destroyed = true;
        try {
            PatchSettings.removeListener(settingsListener);
        } catch (Throwable ignored) {
        }
        try {
            decor.removeOnAttachStateChangeListener(decorAttachListener);
        } catch (Throwable ignored) {
        }
        detachView("destroyed");
        try {
            if (decor.getTag(TAG_KEY) == this) decor.setTag(TAG_KEY, null);
        } catch (Throwable ignored) {
        }
    }

    private void recordFailure(String where, Throwable t) {
        consecutiveFailures++;
        Log.e(App.TAG, "Subtitle overlay failed in " + where, t);
        if (!failureLogged) {
            failureLogged = true;
            DebugLog.log("PROBLEM Subtitle overlay (" + where + "): " + Log.getStackTraceString(t));
        }
        if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
            disabled = true;
            DebugLog.log("PROBLEM Subtitle overlay disabled after " + consecutiveFailures + " consecutive errors");
            detachView("error");
        }
    }

    private void followSafely() {
        if (!viewAttached || view == null || destroyed || disabled) return;
        try {
            if (!Included.liveTranscription()
                    || !PatchSettings.liveTranscription()
                    || PatchSettings.watchingVideo()
                    || optionsOpen) {
                view.setVideoRect(null);
                return;
            }
            view.setVideoRect(resolveVideoRect());
        } catch (Throwable t) {
            recordFailure("follow", t);
        }
    }

    /** The video's rectangle in decor coordinates, using a weak cached target to avoid per-frame tree scans. */
    private Rect resolveVideoRect() {
        View area = cachedVideoArea.get();
        if (!isAlive(area)) {
            long now = SystemClock.uptimeMillis();
            if (now - videoSearchedAt < VIDEO_SEARCH_GAP_MS) return null;
            videoSearchedAt = now;
            View named = findByName(decor, view);
            if (named != null) {
                area = named;
                cachedAreaIsNamed = true;
            } else {
                area = largestSurface(decor, view);
                cachedAreaIsNamed = false;
            }
            cachedVideoArea = new WeakReference<>(area);
        }
        if (!isAlive(area)) return null;
        if (!area.getGlobalVisibleRect(visibleRect) || visibleRect.isEmpty()) return null;
        decor.getLocationOnScreen(decorAt);
        visibleRect.offset(-decorAt[0], -decorAt[1]);
        return visibleRect;
    }

    private static boolean isAlive(View v) {
        return v != null && v.isAttachedToWindow() && v.isShown() && v.getWidth() > 0 && v.getHeight() > 0;
    }

    private static View findVideoArea(View root, View skip) {
        View area = findByName(root, skip);
        if (area == null) area = largestSurface(root, skip);
        return (area != null && area.getWidth() > 0 && area.getHeight() > 0) ? area : null;
    }

    private boolean optionsOpen() {
        try {
            if (app.morphed.extension.twitch.settings.PlayerOptionsSection.isSheetOpen()) return true;
            if (nativeOptionsId == 0) {
                nativeOptionsId = activity.getResources().getIdentifier(
                        "options_scrollview", "id", activity.getPackageName());
                if (nativeOptionsId == 0) nativeOptionsId = -1;
            }
            if (nativeOptionsId > 0) {
                View sheet = decor.findViewById(nativeOptionsId);
                if (sheet != null && sheet.isShown() && sheet.getWidth() > 0) return true;
            }
            return hasOptionsRow(decor);
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean hasOptionsRow(View v) {
        if (v == null || v == this.view || v.getVisibility() != View.VISIBLE) return false;
        String name = nameOf(v);
        if (name != null) {
            for (String row : OPTIONS_ROWS) {
                if (row.equals(name)) return true;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasOptionsRow(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private static View findByName(View view, View skip) {
        if (view == null || view == skip || view.getVisibility() != View.VISIBLE) return null;
        String name = nameOf(view);
        if (name != null) {
            for (String area : VIDEO_AREAS) {
                if (area.equals(name) && view.getWidth() > 0 && view.getHeight() > 0) return view;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findByName(group.getChildAt(i), skip);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static View largestSurface(View view, View skip) {
        if (view == null || view == skip || view.getVisibility() != View.VISIBLE) return null;
        View best = null;
        if ((view instanceof SurfaceView || view instanceof TextureView)
                && view.getWidth() > 0 && view.getHeight() > 0) {
            best = view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = largestSurface(group.getChildAt(i), skip);
                if (found != null && (best == null
                        || (long) found.getWidth() * found.getHeight()
                        > (long) best.getWidth() * best.getHeight())) {
                    best = found;
                }
            }
        }
        return best;
    }

    /** A view's name: its React Native test id, else its cached resource id's name, else null. */
    private static String nameOf(View view) {
        Object tag = testIdKey > 0 ? view.getTag(testIdKey) : null;
        if (tag instanceof String) return (String) tag;
        int id = view.getId();
        if (id == View.NO_ID || (id >>> 24) != 0x7f) return null;
        String name = RESOURCE_NAMES.get(id);
        if (name == null) {
            try {
                name = view.getResources().getResourceEntryName(id);
            } catch (Throwable t) {
                name = "";
            }
            RESOURCE_NAMES.put(id, name);
        }
        return name.isEmpty() ? null : name;
    }
}
