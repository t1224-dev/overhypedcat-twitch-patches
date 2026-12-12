package app.morphed.extension.twitch.transcription;

import java.util.Locale;

/**
 * Immutable status snapshot for Live transcription, shown under its switch in the player's Options.
 */
public final class TranscriptionState {
    public enum Phase {
        OFF,
        NOT_DOWNLOADED,
        DOWNLOADING,
        LOADING,
        IDLE,
        WAITING,
        LISTENING,
        TRANSCRIBING,
        ERROR
    }

    public final Phase phase;
    /** 0..100 while {@link Phase#DOWNLOADING}, otherwise -1. */
    public final int percent;
    public final String status;
    public final String detail;
    public final boolean error;

    public TranscriptionState(Phase phase, int percent, String status, String detail, boolean error) {
        this.phase = phase;
        this.percent = percent;
        this.status = status != null ? status : "";
        this.detail = detail;
        this.error = error;
    }

    public static TranscriptionState off() {
        return new TranscriptionState(Phase.OFF, -1, "", null, false);
    }

    public static TranscriptionState notDownloaded() {
        return new TranscriptionState(Phase.NOT_DOWNLOADED, -1,
                "Model not downloaded", "Downloads ~210 MB on first enable", false);
    }

    public static TranscriptionState downloading(long doneBytes, long totalBytes, String currentFile) {
        int pct = percentOf(doneBytes, totalBytes);
        String line = "Downloading " + pct + "%";
        String detail = formatProgressDetail(doneBytes, totalBytes, currentFile);
        return new TranscriptionState(Phase.DOWNLOADING, pct, line, detail, false);
    }

    public static TranscriptionState loading() {
        return new TranscriptionState(Phase.LOADING, -1, "Loading model…", null, false);
    }

    public static TranscriptionState idle() {
        return new TranscriptionState(Phase.IDLE, -1, "Standby", null, false);
    }

    public static TranscriptionState waiting(boolean pastBroadcast) {
        if (pastBroadcast) {
            return new TranscriptionState(Phase.WAITING, -1, "Live streams only", null, false);
        }
        return new TranscriptionState(Phase.WAITING, -1, "Waiting for live audio", null, false);
    }

    public static TranscriptionState listening() {
        return new TranscriptionState(Phase.LISTENING, -1, "Listening", null, false);
    }

    public static TranscriptionState transcribing() {
        return new TranscriptionState(Phase.TRANSCRIBING, -1, "Transcribing", null, false);
    }

    public static TranscriptionState error(String summary, String detail) {
        String shortLine = (summary == null || summary.isEmpty()) ? "Transcription error" : summary;
        String cleanDetail = (detail == null || detail.isEmpty() || detail.equals(shortLine)) ? null : detail;
        return new TranscriptionState(Phase.ERROR, -1, shortLine, cleanDetail, true);
    }

    public static int percentOf(long doneBytes, long totalBytes) {
        if (totalBytes <= 0) return 0;
        if (doneBytes <= 0) return 0;
        if (doneBytes >= totalBytes) return 100;
        return (int) Math.min(100, Math.max(0, (doneBytes * 100L) / totalBytes));
    }

    static String formatProgressDetail(long doneBytes, long totalBytes, String currentFile) {
        double doneMb = Math.max(0, doneBytes) / (1024.0 * 1024.0);
        double totalMb = Math.max(0, totalBytes) / (1024.0 * 1024.0);
        String sizes = totalBytes > 0
                ? String.format(Locale.ROOT, "%.0f / %.0f MB", doneMb, totalMb)
                : String.format(Locale.ROOT, "%.0f MB", doneMb);
        if (currentFile == null || currentFile.isEmpty()) return sizes;
        return currentFile + " (" + sizes + ")";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TranscriptionState)) return false;
        TranscriptionState other = (TranscriptionState) o;
        return phase == other.phase
                && percent == other.percent
                && error == other.error
                && status.equals(other.status)
                && (detail == null ? other.detail == null : detail.equals(other.detail));
    }

    @Override
    public int hashCode() {
        int h = phase.hashCode();
        h = 31 * h + percent;
        h = 31 * h + status.hashCode();
        h = 31 * h + (detail == null ? 0 : detail.hashCode());
        h = 31 * h + (error ? 1 : 0);
        return h;
    }

    @Override
    public String toString() {
        return detail == null ? status : status + " | " + detail;
    }
}
