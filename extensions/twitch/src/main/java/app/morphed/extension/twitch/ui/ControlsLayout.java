package app.morphed.extension.twitch.ui;

/**
 * Where the patches' parts go among the video player's own controls (all in screen pixels; no Android classes,
 * so it's tested as plain arithmetic).
 */
public final class ControlsLayout {
    private ControlsLayout() {
    }

    /** A place for the song pill: its left, top and the most width it may take. */
    public static final class Pill {
        public final int left, top, maxWidth;
        /** In the row of the player's own pills (false: on a line of its own above them). */
        public final boolean inRow;

        Pill(int left, int top, int maxWidth, boolean inRow) {
            this.left = left;
            this.top = top;
            this.maxWidth = maxWidth;
            this.inRow = inRow;
        }
    }

    /**
     * The song pill goes right after the player's own pills (uptime, viewers), as one more of them, whatever it
     * says (a problem too: its words are cut short to the room there, the Options have them whole). Only when the
     * row has not even {@code minimum} left (a narrow player) does it go on a line of its own just above them.
     *
     * @param statsLeft,statsTop,statsRight,statsHeight the player's own pills
     * @param gap                                       the space the player leaves between its pills
     * @param nextLeft                                  the left edge of the next control in that row
     * @param controlsRight                             the right edge of the controls
     * @param minimum                                   the narrowest the pill may be
     */
    public static Pill pill(int statsLeft, int statsTop, int statsRight, int statsHeight, int gap, int nextLeft,
                            int controlsRight, int minimum) {
        int left = statsRight + gap;
        int room = Math.min(nextLeft, controlsRight) - gap - left;
        if (room >= minimum) return new Pill(left, statsTop, room, true);
        return new Pill(statsLeft, statsTop - gap - statsHeight, Math.max(0, controlsRight - gap - statsLeft), false);
    }

    /**
     * Layouts that leave a child with no rules of its own at their top left, without moving their other children
     * for it: our parts go into those (they're moved to their place by their translation). A LinearLayout, say,
     * would make room for it and push the player's own buttons along.
     */
    private static final String[] FREE_LAYOUTS = {
            "android.widget.FrameLayout",
            "android.widget.RelativeLayout",
            "androidx.constraintlayout.widget.ConstraintLayout", // the native player's controls (Twitch 31.8)
    };

    /**
     * Whether a view of this class (its name and its superclasses' names, the class's own first) takes our parts
     * without moving its own children for them.
     */
    public static boolean takesFreeChildren(java.util.List<String> classAndSuperclasses) {
        for (String name : classAndSuperclasses) {
            for (String free : FREE_LAYOUTS) if (free.equals(name)) return true;
        }
        return false;
    }

    /**
     * The left edge of the lock button: one step after the last of the top row's left-hand buttons, a step being
     * what the player leaves between two of them (or, with one button only, its width and a tenth).
     *
     * @param firstLeft the first button's left edge, or -1 when there's only the last one
     */
    public static int lockLeft(int firstLeft, int lastLeft, int lastWidth) {
        int step = firstLeft >= 0 && lastLeft > firstLeft ? lastLeft - firstLeft : lastWidth + Math.round(lastWidth * 0.1f);
        return lastLeft + step;
    }

    /**
     * Whether something shown in the top row comes after its left-hand buttons and before the middle (a label the
     * player adds there, as "Intended for certain audiences"): the lock goes after it.
     *
     * @param buttonsRight where the left-hand buttons end
     * @param rowTop,rowBottom the buttons' row
     * @param middle the controls' middle: what starts past it belongs to the right-hand side
     */
    public static boolean inRowAfterButtons(int left, int top, int right, int bottom, int buttonsRight, int rowTop,
                                            int rowBottom, int middle) {
        return left >= buttonsRight - 1 && left < middle && right > left && top < rowBottom && bottom > rowTop;
    }

    /**
     * Whether a control lies in the pills' row to their right (the pill must end before it).
     *
     * @param top,bottom       the control
     * @param rowTop,rowBottom the pills' row
     */
    public static boolean inRowAfter(int left, int top, int bottom, int rowTop, int rowBottom, int statsRight) {
        return left >= statsRight && top < rowBottom && bottom > rowTop;
    }

    /**
     * Whether a child view in the stats row to the right of {@code stats} is an individual bottom-row control
     * (such as mute or fullscreen) rather than a tall side container spanning the full height of the player.
     */
    public static boolean isBottomRowControl(int left, int top, int bottom,
                                             int rowTop, int rowBottom, int statsRight) {
        int rowHeight = Math.max(1, rowBottom - rowTop);
        int height = bottom - top;
        return inRowAfter(left, top, bottom, rowTop, rowBottom, statsRight)
                && height > 0 && height <= rowHeight * 3
                && top >= rowTop - rowHeight;
    }

    /** Placement for one or two circular quick-toggle buttons inside the player's controls. */
    public static final class ToggleBar {
        public final int left, top, size, gap, count;
        public final boolean shown;

        ToggleBar(int left, int top, int size, int gap, int count, boolean shown) {
            this.left = left;
            this.top = top;
            this.size = size;
            this.gap = gap;
            this.count = count;
            this.shown = shown;
        }

        /** Left edge on screen of the {@code index}-th toggle button (0-based, left to right). */
        public int buttonLeft(int index) {
            return left + index * (size + gap);
        }

        /** Total horizontal width occupied by the toggle bar. */
        public int totalWidth() {
            return count <= 0 ? 0 : count * size + (count - 1) * gap;
        }

        static ToggleBar hidden() {
            return new ToggleBar(0, 0, 0, 0, 0, false);
        }
    }

    /**
     * Places 1 or 2 quick-toggle buttons just above the right-hand bottom controls (mute / fullscreen),
     * flush with their right edge so landscape cutouts and system bars stay clear, while staying well
     * away from the top row, the center play/pause button, and the bottom stats/song-pill row.
     *
     * @param controlsLeft,controlsTop,controlsRight,controlsBottom the controls overlay bounds on screen
     * @param topRowBottom  bottom edge of the top control row (or {@code controlsTop} if unknown)
     * @param bottomRowTop  top edge of the bottom control row (stats / mute / fullscreen)
     * @param rightEdge     right edge of the right-most bottom control, or {@code <= controlsLeft} to use margin
     * @param count         number of visible toggle buttons (1 or 2)
     * @param size          button diameter in pixels
     * @param gap           spacing between buttons and above the bottom row in pixels
     * @param margin        horizontal edge margin when no right-hand anchor is known
     */
    public static ToggleBar toggles(int controlsLeft, int controlsTop, int controlsRight, int controlsBottom,
                                    int topRowBottom, int bottomRowTop, int rightEdge,
                                    int count, int size, int gap, int margin) {
        if (count <= 0 || size <= 0) return ToggleBar.hidden();
        int totalWidth = count * size + (count - 1) * gap;
        int controlsWidth = controlsRight - controlsLeft;
        int controlsHeight = controlsBottom - controlsTop;
        if (controlsWidth < totalWidth + margin || controlsHeight < size) return ToggleBar.hidden();

        int anchorRight = (rightEdge > controlsLeft && rightEdge <= controlsRight)
                ? rightEdge : (controlsRight - margin);
        int left = anchorRight - totalWidth;
        left = Math.max(controlsLeft + margin, Math.min(left, controlsRight - totalWidth));

        int safeTop = Math.max(controlsTop, topRowBottom);
        int top = bottomRowTop - gap - size;
        if (top < safeTop + gap) {
            int room = bottomRowTop - safeTop;
            // Only place between top and bottom rows if it fits strictly above bottomRowTop
            // (never overlap the mute/fullscreen row).
            if (room >= size + 4) {
                top = safeTop + (room - size) / 2;
            } else {
                return ToggleBar.hidden();
            }
        }
        if (top < controlsTop || top + size > bottomRowTop || top + size > controlsBottom) {
            return ToggleBar.hidden();
        }
        return new ToggleBar(left, top, size, gap, count, true);
    }

    /**
     * Places 1 or 2 quick-toggle buttons below the top bar on the right side (for controls without a bottom
     * stats row, such as the vertical player or VOD seekbar layout).
     */
    public static ToggleBar togglesBelowTop(int controlsLeft, int controlsTop, int controlsRight, int controlsBottom,
                                            int topBarBottom, int count, int size, int gap, int margin) {
        if (count <= 0 || size <= 0) return ToggleBar.hidden();
        int totalWidth = count * size + (count - 1) * gap;
        int controlsWidth = controlsRight - controlsLeft;
        int controlsHeight = controlsBottom - controlsTop;
        if (controlsWidth < totalWidth + margin || controlsHeight < size) return ToggleBar.hidden();

        int left = controlsRight - margin - totalWidth;
        left = Math.max(controlsLeft + margin, Math.min(left, controlsRight - totalWidth));
        int top = Math.max(controlsTop, topBarBottom) + gap;
        if (top + size > controlsBottom - gap) {
            top = Math.max(controlsTop, controlsBottom - size - gap);
        }
        return new ToggleBar(left, top, size, gap, count, true);
    }

    /**
     * Returns the index of the hit target whose expanded rectangle contains {@code (x, y)}, picking the
     * target with the closest center if multiple expanded rectangles overlap; {@code -1} when none match.
     *
     * @param rects flattened {@code [left, top, right, bottom, ...]} bounds for each candidate (empty rect = skipped)
     * @param slacks per-candidate hit-slop in pixels
     */
    public static int closestHit(int x, int y, int[] rects, int[] slacks) {
        int best = -1;
        long bestDistSq = Long.MAX_VALUE;
        int n = Math.min(rects.length / 4, slacks.length);
        for (int i = 0; i < n; i++) {
            int l = rects[i * 4];
            int t = rects[i * 4 + 1];
            int r = rects[i * 4 + 2];
            int b = rects[i * 4 + 3];
            if (r <= l || b <= t) continue;
            int s = Math.max(0, slacks[i]);
            if (x >= l - s && x <= r + s && y >= t - s && y <= b + s) {
                long cx = (l + r) / 2L;
                long cy = (t + b) / 2L;
                long dx = x - cx;
                long dy = y - cy;
                long distSq = dx * dx + dy * dy;
                if (distSq < bestDistSq) {
                    bestDistSq = distSq;
                    best = i;
                }
            }
        }
        return best;
    }
}
