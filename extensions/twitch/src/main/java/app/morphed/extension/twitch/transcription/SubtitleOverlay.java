package app.morphed.extension.twitch.transcription;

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
 * Attaches {@link SubtitleView} to the activity's decor view and keeps it clipped to the video's
 * visible rectangle, hiding it whenever the player's Options sheet is open (same convention as
 * {@code DanmakuOverlay}).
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
    private static final long TICK_MS = 500;

    private static int testIdKey;

    private final Activity activity;
    private final ViewGroup decor;
    private final SubtitleView view;
    private String channel;
    private boolean optionsOpen;
    private int nativeOptionsId;

    private SubtitleOverlay(Activity activity) {
        this.activity = activity;
        this.decor = (ViewGroup) activity.getWindow().getDecorView();
        this.view = new SubtitleView(activity);
        decor.addView(view, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LiveTranscription.addSubtitleListener(view);

        ViewTreeObserver.OnPreDrawListener follow = () -> {
            followSafely();
            return true;
        };
        decor.getViewTreeObserver().addOnPreDrawListener(follow);

        Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!view.isAttachedToWindow()) return;
                optionsOpen = optionsOpen();
                LiveTranscription.sync();
                String now = PatchSettings.watchingChannel();
                if (channel == null ? now != null : !channel.equals(now)) {
                    channel = now;
                    view.clearAll();
                }
                if (!Included.liveTranscription()
                        || !PatchSettings.liveTranscription()
                        || PatchSettings.watchingVideo()) {
                    view.clearAll();
                }
                view.postDelayed(this, TICK_MS);
            }
        };
        view.post(tick);

        PatchSettings.Listener settings = (key, on) -> {
            if (!PatchSettings.LIVE_TRANSCRIPTION.equals(key)) return;
            App.onMain(() -> {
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
                LiveTranscription.removeSubtitleListener(view);
                decor.getViewTreeObserver().removeOnPreDrawListener(follow);
            }
        });
    }

    /** Called on the activity's layout changes ({@code Screens}), like {@code DanmakuOverlay}. */
    public static void scan(Activity activity, View root) {
        if (!Included.liveTranscription()) return;
        try {
            if (testIdKey == 0) {
                testIdKey = activity.getResources().getIdentifier(
                        "react_test_id", "id", activity.getPackageName());
                if (testIdKey == 0) testIdKey = -1;
            }
            View decor = activity.getWindow().getDecorView();
            if (decor.getTag(TAG_KEY) != null) return;
            if (videoRect(activity, root) == null) return;
            decor.setTag(TAG_KEY, new SubtitleOverlay(activity));
        } catch (Throwable t) {
            Log.e(App.TAG, "Adding the subtitle overlay failed", t);
        }
    }

    private void followSafely() {
        try {
            if (!Included.liveTranscription()
                    || !PatchSettings.liveTranscription()
                    || PatchSettings.watchingVideo()
                    || optionsOpen) {
                view.setVideoRect(null);
                return;
            }
            view.setVideoRect(videoRect(activity, decor));
        } catch (Throwable t) {
            Log.e(App.TAG, "Following the video for subtitles failed", t);
        }
    }

    private static Rect videoRect(Activity activity, View root) {
        View area = findByName(root, null);
        if (area == null) area = largestSurface(root, null);
        if (area == null || area.getWidth() == 0 || area.getHeight() == 0) return null;
        Rect visible = new Rect();
        if (!area.getGlobalVisibleRect(visible) || visible.isEmpty()) return null;
        int[] decorAt = new int[2];
        activity.getWindow().getDecorView().getLocationOnScreen(decorAt);
        visible.offset(-decorAt[0], -decorAt[1]);
        return visible;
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

    private static String nameOf(View view) {
        Object tag = testIdKey > 0 ? view.getTag(testIdKey) : null;
        if (tag instanceof String) return (String) tag;
        int id = view.getId();
        if (id == View.NO_ID || (id >>> 24) != 0x7f) return null;
        try {
            return view.getResources().getResourceEntryName(id);
        } catch (Throwable t) {
            return null;
        }
    }
}
