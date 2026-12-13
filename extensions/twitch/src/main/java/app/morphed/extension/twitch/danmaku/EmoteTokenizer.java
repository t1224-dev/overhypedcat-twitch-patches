package app.morphed.extension.twitch.danmaku;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Splits a chat message into mixed text and emote segments on whitespace boundaries.
 * Adjacent non-emote words (with their separating spaces) are coalesced into single text segments
 * so text drawing keeps kerning and outlines intact.
 *
 * <p>7TV zero-width emotes that immediately follow a base emote (separated only by spaces) are
 * attached to that base emote as overlays (up to {@link #MAX_ZERO_WIDTH_OVERLAYS}). A zero-width
 * emote with no preceding base emote is rendered as a standalone emote.
 */
public final class EmoteTokenizer {
    public static final int MAX_ZERO_WIDTH_OVERLAYS = 4;

    public static final class Segment {
        /** Non-null for text runs, null for emote segments. */
        public final String text;
        /** Non-null for emote segments, null for text runs. */
        public final Emote emote;
        /** Zero-width overlay emotes drawn centered over {@link #emote} (empty for text or plain emotes). */
        public final List<Emote> overlays;

        private Segment(String text, Emote emote, List<Emote> overlays) {
            this.text = text;
            this.emote = emote;
            this.overlays = overlays;
        }

        static Segment text(String text) {
            return new Segment(text, null, Collections.emptyList());
        }

        static Segment emote(Emote emote, List<Emote> overlays) {
            return new Segment(null, emote, overlays);
        }

        public boolean isEmote() {
            return emote != null;
        }

        /** Plain-text fallback when the base emote image is not yet available. */
        public String fallbackText() {
            if (text != null) return text;
            if (overlays.isEmpty()) return emote.name;
            StringBuilder out = new StringBuilder(emote.name);
            for (Emote overlay : overlays) {
                out.append(' ').append(overlay.name);
            }
            return out.toString();
        }
    }

    private EmoteTokenizer() {
    }

    public static List<Segment> tokenize(String message, EmoteCatalog catalog) {
        if (message == null || message.isEmpty()) return Collections.emptyList();
        if (catalog == null || catalog.isEmpty()) {
            return Collections.singletonList(Segment.text(message));
        }

        List<Segment> segments = new ArrayList<>();
        StringBuilder pendingText = new StringBuilder();
        StringBuilder pendingSpace = new StringBuilder();
        List<Emote> lastOverlays = null; // non-null only when the last emitted segment was an EMOTE with no text after it

        int i = 0;
        int len = message.length();
        while (i < len) {
            char c = message.charAt(i);
            if (c == ' ' || c == '\t') {
                int start = i;
                while (i < len && (message.charAt(i) == ' ' || message.charAt(i) == '\t')) i++;
                pendingSpace.append(message, start, i);
                continue;
            }
            int start = i;
            while (i < len && message.charAt(i) != ' ' && message.charAt(i) != '\t') i++;
            String word = message.substring(start, i);
            Emote emote = catalog.lookup(word);
            if (emote != null) {
                if (emote.zeroWidth && lastOverlays != null) {
                    if (lastOverlays.size() < MAX_ZERO_WIDTH_OVERLAYS) {
                        lastOverlays.add(emote);
                    }
                    // Consume space between base emote and zero-width modifier.
                    pendingSpace.setLength(0);
                    continue;
                }
                if (pendingSpace.length() > 0) {
                    pendingText.append(pendingSpace);
                    pendingSpace.setLength(0);
                }
                if (pendingText.length() > 0) {
                    segments.add(Segment.text(pendingText.toString()));
                    pendingText.setLength(0);
                }
                List<Emote> overlays = new ArrayList<>(0);
                segments.add(Segment.emote(emote, overlays));
                lastOverlays = overlays;
            } else {
                if (pendingSpace.length() > 0) {
                    pendingText.append(pendingSpace);
                    pendingSpace.setLength(0);
                }
                pendingText.append(word);
                lastOverlays = null;
            }
        }

        if (pendingSpace.length() > 0) {
            pendingText.append(pendingSpace);
        }
        if (pendingText.length() > 0) {
            segments.add(Segment.text(pendingText.toString()));
        }

        // Fast-path: if no emotes matched, avoid extra allocations and preserve exact text.
        if (segments.size() == 1 && !segments.get(0).isEmote()) {
            return Collections.singletonList(Segment.text(message));
        }
        return segments;
    }
}
