package app.morphed.extension.twitch.ui;

import app.morphed.extension.twitch.transcription.TranscriptionState;

/**
 * Pure visual state model for an on-screen quick-toggle button (Danmaku or Live transcription).
 * Kept free of Android framework dependencies so every state transition can be unit-tested on JVM.
 */
public final class ToggleButtonState {
    public enum Visual {
        OFF,
        ON,
        DOWNLOADING,
        LOADING,
        ERROR
    }

    public static final String LABEL_DANMAKU = "\u5f3e";       // 弾
    public static final String LABEL_TRANSCRIPTION = "\u5b57"; // 字

    public final Visual visual;
    public final String label;
    /** 0..100 while {@link Visual#DOWNLOADING}, otherwise -1. */
    public final int progress;
    public final String contentDescription;

    public ToggleButtonState(Visual visual, String label, int progress, String contentDescription) {
        this.visual = visual;
        this.label = label;
        this.progress = progress;
        this.contentDescription = contentDescription;
    }

    /** Visual state for the Danmaku chat quick-toggle button. */
    public static ToggleButtonState danmaku(boolean on) {
        return new ToggleButtonState(
                on ? Visual.ON : Visual.OFF,
                LABEL_DANMAKU,
                -1,
                on ? "Danmaku chat: ON" : "Danmaku chat: OFF"
        );
    }

    /** Visual state for the Live transcription quick-toggle button, reflecting download/load/error status. */
    public static ToggleButtonState transcription(boolean on, TranscriptionState state) {
        if (!on) {
            return new ToggleButtonState(
                    Visual.OFF,
                    LABEL_TRANSCRIPTION,
                    -1,
                    "Live transcription: OFF"
            );
        }
        if (state != null) {
            if (state.phase == TranscriptionState.Phase.DOWNLOADING) {
                int pct = Math.max(0, Math.min(100, state.percent));
                return new ToggleButtonState(
                        Visual.DOWNLOADING,
                        pct + "%",
                        pct,
                        "Live transcription: Downloading " + pct + "%"
                );
            }
            if (state.phase == TranscriptionState.Phase.LOADING) {
                return new ToggleButtonState(
                        Visual.LOADING,
                        LABEL_TRANSCRIPTION,
                        -1,
                        "Live transcription: Loading model"
                );
            }
            if (state.phase == TranscriptionState.Phase.ERROR || state.error) {
                String msg = (state.status != null && !state.status.isEmpty())
                        ? "Live transcription: " + state.status
                        : "Live transcription: Error";
                return new ToggleButtonState(
                        Visual.ERROR,
                        LABEL_TRANSCRIPTION,
                        -1,
                        msg
                );
            }
        }
        return new ToggleButtonState(
                Visual.ON,
                LABEL_TRANSCRIPTION,
                -1,
                "Live transcription: ON"
        );
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ToggleButtonState)) return false;
        ToggleButtonState other = (ToggleButtonState) o;
        return visual == other.visual
                && progress == other.progress
                && label.equals(other.label)
                && contentDescription.equals(other.contentDescription);
    }

    @Override
    public int hashCode() {
        int h = visual.hashCode();
        h = 31 * h + label.hashCode();
        h = 31 * h + progress;
        h = 31 * h + contentDescription.hashCode();
        return h;
    }

    @Override
    public String toString() {
        return visual + "(" + label + (progress >= 0 ? ", " + progress + "%" : "") + ")";
    }
}
