package app.morphed.extension.twitch.transcription;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java subtitle text cleaner, Japanese-friendly line wrapper, and 2-line display buffer with expiry.
 */
public final class SubtitleBuffer {
    public static final int DEFAULT_MAX_LINES = 2;
    public static final int DEFAULT_MAX_CHARS_PER_LINE = 28;
    public static final long DEFAULT_EXPIRE_MS = 6_500;

    private final int maxLines;
    private final int maxCharsPerLine;
    private final long expireMs;
    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private long updatedAtMs = Long.MIN_VALUE;
    private String lastNormalized = "";

    public SubtitleBuffer() {
        this(DEFAULT_MAX_LINES, DEFAULT_MAX_CHARS_PER_LINE, DEFAULT_EXPIRE_MS);
    }

    public SubtitleBuffer(int maxLines, int maxCharsPerLine, long expireMs) {
        this.maxLines = Math.max(1, maxLines);
        this.maxCharsPerLine = Math.max(8, maxCharsPerLine);
        this.expireMs = Math.max(1_000, expireMs);
    }

    /**
     * Appends a finalized recognition result. Returns {@code true} if the visible lines changed.
     */
    public synchronized boolean append(String rawText, long nowMs) {
        String normalized = normalize(rawText);
        if (normalized.isEmpty()) return false;
        // Drop exact consecutive duplicate if emitted within a short window.
        if (normalized.equals(lastNormalized) && nowMs - updatedAtMs < expireMs) {
            updatedAtMs = nowMs;
            return false;
        }
        if (updatedAtMs != Long.MIN_VALUE && nowMs - updatedAtMs >= expireMs) {
            lines.clear();
        }
        List<String> wrapped = wrapLines(normalized, maxCharsPerLine);
        for (String line : wrapped) {
            if (lines.size() >= maxLines) lines.pollFirst();
            lines.addLast(line);
        }
        lastNormalized = normalized;
        updatedAtMs = nowMs;
        return true;
    }

    /** Returns the currently visible lines (at most {@code maxLines}), or an empty list when expired. */
    public synchronized List<String> visibleLines(long nowMs) {
        if (lines.isEmpty()) return Collections.emptyList();
        if (updatedAtMs != Long.MIN_VALUE && nowMs - updatedAtMs >= expireMs) {
            lines.clear();
            lastNormalized = "";
            return Collections.emptyList();
        }
        return new ArrayList<>(lines);
    }

    /** Milliseconds remaining until the current subtitle expires, or 0 if none/already expired. */
    public synchronized long remainingMs(long nowMs) {
        if (lines.isEmpty() || updatedAtMs == Long.MIN_VALUE) return 0;
        long left = expireMs - (nowMs - updatedAtMs);
        return Math.max(0, left);
    }

    public synchronized void clear() {
        lines.clear();
        lastNormalized = "";
        updatedAtMs = Long.MIN_VALUE;
    }

    /**
     * Cleans raw ASR output: removes blank/special tokens, collapses whitespace, and rejects
     * empty or punctuation-only strings.
     */
    public static String normalize(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        // Strip sherpa-onnx / sentencepiece special tokens if any leak through.
        String cleaned = raw.replace("<blk>", "")
                .replace("<unk>", "")
                .replace("<s>", "")
                .replace("</s>", "")
                .replace('\u2581', ' ');
        StringBuilder sb = new StringBuilder(cleaned.length());
        boolean prevSpace = false;
        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (Character.isISOControl(c)) continue;
            if (Character.isWhitespace(c) || c == '\u3000') {
                if (sb.length() > 0 && !prevSpace) {
                    sb.append(' ');
                    prevSpace = true;
                }
            } else {
                sb.append(c);
                prevSpace = false;
            }
        }
        String result = sb.toString().trim();
        if (result.isEmpty()) return "";
        // Ignore outputs containing only punctuation/symbols.
        boolean hasContent = false;
        for (int i = 0; i < result.length(); i++) {
            char c = result.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                hasContent = true;
                break;
            }
        }
        return hasContent ? result : "";
    }

    /**
     * Wraps Japanese/mixed text to lines of roughly {@code maxCharsPerLine} characters.
     * Prefers breaking after Japanese sentence/clause punctuation or ASCII spaces.
     */
    public static List<String> wrapLines(String text, int maxCharsPerLine) {
        if (text == null || text.isEmpty()) return Collections.emptyList();
        int limit = Math.max(8, maxCharsPerLine);
        if (text.length() <= limit) return Collections.singletonList(text);

        List<String> out = new ArrayList<>();
        int start = 0;
        int len = text.length();
        while (start < len) {
            while (start < len && text.charAt(start) == ' ') start++;
            if (start >= len) break;
            if (len - start <= limit) {
                out.add(text.substring(start).trim());
                break;
            }
            int end = start + limit;
            int minBreak = start + Math.max(limit / 2, 1);
            int split = -1;
            // Search backwards for a natural break (punctuation or space).
            for (int i = end; i >= minBreak; i--) {
                char c = text.charAt(i - 1);
                if (isBreakAfter(c)) {
                    split = i;
                    break;
                }
            }
            if (split < 0) {
                split = end;
                // Avoid starting the next line with a lone closing punctuation mark.
                if (split < len && isNoLineStart(text.charAt(split)) && split - start > 4) {
                    split++;
                }
            }
            String piece = text.substring(start, Math.min(split, len)).trim();
            if (!piece.isEmpty()) out.add(piece);
            start = split;
        }
        return out;
    }

    private static boolean isBreakAfter(char c) {
        return c == ' ' || c == '。' || c == '、' || c == '！' || c == '？'
                || c == '!' || c == '?' || c == ',' || c == '.';
    }

    private static boolean isNoLineStart(char c) {
        return c == '。' || c == '、' || c == '！' || c == '？' || c == '」' || c == '』'
                || c == ')' || c == '）' || c == '!' || c == '?' || c == ',' || c == '.';
    }
}
