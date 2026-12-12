package app.morphed.extension.twitch.danmaku;

import android.app.Activity;
import android.graphics.Rect;
import android.util.Log;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import app.morphed.extension.twitch.App;
import app.morphed.extension.twitch.Included;
import app.morphed.extension.twitch.settings.PatchSettings;

/**
 * Puts the {@link DanmakuView} over the player and keeps it over the video. The video's rectangle
 * is the player's tap layer (what a tap on the video lands on), else its controls, else the
 * largest video surface on screen; the same names the player's own overlay parts are found by.
 * React Native names views by test id, the native player by resource id.
 */
public final class DanmakuOverlay {
    private static final int TAG_KEY = 0x7e000104;
    private static final String[] VIDEO_AREAS = {
            "player-controls-tap-layer", "player_view_delegate",
            "player-controls-overlay", "skyline-controls-overlay", "player_overlay",
            "player_overlay_container",
    };
    private static final long TICK_MS = 500;

    private static int testIdKey;

    /** Rows of the player's Options sheet: any of them on screen means the sheet is open. */
    private static final String[] OPTIONS_ROWS = {"playback-audio-only", "playback-video-stats",
            "playback-ad-stats", "playback-captions-settings", "playback-landscape-alerts",
            "playback-pip-auto-popout"};

    private final Activity activity;
    private final ViewGroup decor;
    private final DanmakuView view;
    private String channel;
    private boolean optionsOpen;
    private int nativeOptionsId;

    private DanmakuOverlay(Activity activity) {
        this.activity = activity;
        decor = (ViewGroup) activity.getWindow().getDecorView();
        view = new DanmakuView(activity);
        decor.addView(view, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        DanmakuChat.addListener(view);
        // The video moves without a layout of our own (rotation, full screen, the chat opening):
        // follow it every frame, and keep the chat connection matched to the stream on a tick.
        ViewTreeObserver.OnPreDrawListener follow = () -> {
            followSafely();
            return true;
        };
        decor.getViewTreeObserver().addOnPreDrawListener(follow);
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!view.isAttachedToWindow()) return;
                // The overlay sits on the decor, above the player's own UI: while the Options
                // sheet is open the comments would flow over the settings, so they wait.
                optionsOpen = optionsOpen();
                DanmakuChat.sync();
                String now = PatchSettings.watchingChannel();
                if (channel == null ? now != null : !channel.equals(now)) {
                    channel = now;
                    view.clearAll(); // the last channel's comments don't flow over this one
                }
                if (!Included.danmakuChat() || !PatchSettings.danmakuChat()) view.clearAll();
                view.postDelayed(this, TICK_MS);
            }
        };
        view.post(tick);
        PatchSettings.Listener settings = (key, on) -> {
            if (!PatchSettings.DANMAKU_CHAT.equals(key)) return;
            App.onMain(() -> {
                DanmakuChat.sync();
                if (!on) view.clearAll();
                followSafely();
            });
        };
        PatchSettings.addListener(settings);
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                PatchSettings.removeListener(settings);
                DanmakuChat.removeListener(view);
                decor.getViewTreeObserver().removeOnPreDrawListener(follow);
            }
        });
    }

    /** Called on the activity's layout changes (Screens), like the player's overlay parts. */
    public static void scan(Activity activity, View root) {
        if (!Included.danmakuChat()) return;
        try {
            if (testIdKey == 0) {
                testIdKey = activity.getResources().getIdentifier(
                        "react_test_id", "id", activity.getPackageName());
                if (testIdKey == 0) testIdKey = -1;
            }
            View decor = activity.getWindow().getDecorView();
            if (decor.getTag(TAG_KEY) != null) return;
            if (videoRect(activity, root) == null) return; // no player on this screen yet
            decor.setTag(TAG_KEY, new DanmakuOverlay(activity));
        } catch (Throwable t) {
            Log.e(App.TAG, "Adding the danmaku overlay failed", t);
        }
    }

    /** The screen went away: stop reading chat until a player is on screen again. */
    public static void paused(Activity activity) {
        if (activity.getWindow().getDecorView().getTag(TAG_KEY) != null) DanmakuChat.stop();
    }

    private void followSafely() {
        try {
            if (!Included.danmakuChat() || !PatchSettings.danmakuChat() || optionsOpen) {
                view.setVideoRect(null);
                return;
            }
            view.setVideoRect(videoRect(activity, decor));
        } catch (Throwable t) {
            Log.e(App.TAG, "Following the video for danmaku failed", t);
        }
    }

    /** The video's rectangle in decor coordinates, or null when no player is on screen. */
    private static Rect videoRect(Activity activity, View root) {
        View area = findByName(root, null);
        if (area == null) area = largestSurface(root, null);
        if (area == null || area.getWidth() == 0 || area.getHeight() == 0) return null;
        // The part of the video actually on screen, after clipping by its parents: a sheet or
        // the chat pushing the player must not leave comments flowing where the video is not.
        Rect visible = new Rect();
        if (!area.getGlobalVisibleRect(visible) || visible.isEmpty()) return null;
        int[] decorAt = new int[2];
        activity.getWindow().getDecorView().getLocationOnScreen(decorAt);
        visible.offset(-decorAt[0], -decorAt[1]);
        return visible;
    }

    /** Whether the player's Options sheet (React Native or native) is open over the video. */
    private boolean optionsOpen() {
        try {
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

    private boolean hasOptionsRow(View view) {
        if (view == this.view || view.getVisibility() != View.VISIBLE) return false;
        String name = nameOf(view);
        if (name != null) {
            for (String row : OPTIONS_ROWS) {
                if (row.equals(name)) return true;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasOptionsRow(group.getChildAt(i))) return true;
            }
        }
        return false;
    }

    private static View findByName(View view, View skip) {
        if (view == skip || view.getVisibility() != View.VISIBLE) return null;
        String name = nameOf(view);
        if (name != null) {
            for (String area : VIDEO_AREAS) {
                if (area.equals(name) && view.getWidth() > 0) return view;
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
        if (view == skip || view.getVisibility() != View.VISIBLE) return null;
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

    /** A view's name: its React Native test id, else its resource id's name, else null. */
    private static String nameOf(View view) {
        Object tag = testIdKey > 0 ? view.getTag(testIdKey) : null;
        if (tag instanceof String) return (String) tag;
        int id = view.getId();
        if (id == View.NO_ID || (id >>> 24) != 0x7f) return null; // only the app's own resources
        try {
            return view.getResources().getResourceEntryName(id);
        } catch (Throwable t) {
            return null;
        }
    }
}
