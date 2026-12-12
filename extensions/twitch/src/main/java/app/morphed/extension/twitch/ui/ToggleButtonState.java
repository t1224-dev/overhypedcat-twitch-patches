package app.morphed.extension.twitch.ui;

import java.util.Objects;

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

    public enum Icon {
        DANMAKU,
        TRANSCRIPTION
    }

    public final Visual visual;
    public final Icon icon;
    /** 0..100 while {@link Visual#DOWNLOADING}, otherwise -1. */
    public final int progress;
    public final String contentDescription;

    public ToggleButtonState(Visual visual, Icon icon, int progress, String contentDescription) {
        this.visual = visual;
        this.icon = icon;
        this.progress = progress;
        this.contentDescription = contentDescription;
    }

    /** Visual state for the Danmaku chat quick-toggle button. */
    public static ToggleButtonState danmaku(boolean on) {
        return new ToggleButtonState(
                on ? Visual.ON : Visual.OFF,
                Icon.DANMAKU,
                -1,
                on ? "Danmaku chat: ON" : "Danmaku chat: OFF"
        );
    }

    /** Visual state for the Live transcription quick-toggle button, reflecting download/load/error status. */
    public static ToggleButtonState transcription(boolean on, TranscriptionState state) {
        if (!on) {
            return new ToggleButtonState(
                    Visual.OFF,
                    Icon.TRANSCRIPTION,
                    -1,
                    "Live transcription: OFF"
            );
        }
        if (state != null) {
            if (state.phase == TranscriptionState.Phase.DOWNLOADING) {
                int pct = Math.max(0, Math.min(100, state.percent));
                return new ToggleButtonState(
                        Visual.DOWNLOADING,
                        Icon.TRANSCRIPTION,
                        pct,
                        "Live transcription: Downloading " + pct + "%"
                );
            }
            if (state.phase == TranscriptionState.Phase.LOADING) {
                return new ToggleButtonState(
                        Visual.LOADING,
                        Icon.TRANSCRIPTION,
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
                        Icon.TRANSCRIPTION,
                        -1,
                        msg
                );
            }
        }
        return new ToggleButtonState(
                Visual.ON,
                Icon.TRANSCRIPTION,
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
                && icon == other.icon
                && progress == other.progress
                && Objects.equals(contentDescription, other.contentDescription);
    }

    @Override
    public int hashCode() {
        int h = visual != null ? visual.hashCode() : 0;
        h = 31 * h + (icon != null ? icon.hashCode() : 0);
        h = 31 * h + progress;
        h = 31 * h + (contentDescription != null ? contentDescription.hashCode() : 0);
        return h;
    }

    @Override
    public String toString() {
        return visual + "(" + icon + (progress >= 0 ? ", " + progress + "%" : "") + ")";
    }
}
