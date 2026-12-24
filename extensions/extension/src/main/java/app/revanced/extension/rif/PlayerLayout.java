package app.revanced.extension.rif;

import java.util.Locale;

/**
 * What the new player controls (I-73) show on a video of a given size, and where: plain numbers, so
 * it can be unit-tested (InlineVideos can't be loaded on the JVM). All positions are in pixels from
 * the video's top-left corner.
 *
 * <p>Play/pause in the centre; full screen, loop and mute bottom right, the time pill bottom left;
 * share, copy and hide top right. What doesn't fit is left out, the total time first, then the
 * current time, then loop; share and copy go before hide. No two elements overlap.
 */
final class PlayerLayout {

    // Elements; a null box = not shown.
    static final int PLAY = 0, FULLSCREEN = 1, LOOP = 2, MUTE = 3, SHARE = 4, COPY = 5, HIDE = 6, TIME = 7;
    static final int COUNT = 8;

    static final int TIME_NONE = 0, TIME_CURRENT = 1, TIME_FULL = 2;

    private static final int PLAY_DP = 48, PLAY_MIN_DP = 24;
    private static final int BUTTON_DP = 28;
    private static final int TOUCH_DP = 40;
    private static final int SIDE_DP = 6;
    // Above the seek bar's dot (12 dp on the 3 dp line).
    private static final int BOTTOM_DP = 8;
    private static final int GAP_DP = 8;
    // Between copy and hide, so the wrong one isn't tapped.
    private static final int HIDE_GAP_DP = 16;
    static final int PILL_DP = 22;
    // Height of the zone at the bottom where a drag seeks.
    private static final int SEEK_ZONE_DP = 22;

    /** left, top, right, bottom of each element, or null. */
    final int[][] boxes = new int[COUNT][];
    int time = TIME_NONE;
    private final int width, height;
    private final float density;

    private PlayerLayout(int width, int height, float density) {
        this.width = width;
        this.height = height;
        this.density = density;
    }

    /**
     * The layout of a video [width] x [height] px. [currentWidth] and [fullWidth] are the time pill's
     * widths with the position only and with "position / length" (0: not known yet, no pill). [top]:
     * whether share, copy and hide are wanted at all.
     */
    static PlayerLayout of(int width, int height, float density, int currentWidth, int fullWidth, boolean top) {
        PlayerLayout l = new PlayerLayout(width, height, density);
        int side = l.dp(SIDE_DP), size = l.dp(BUTTON_DP), gap = l.dp(GAP_DP), clear = l.dp(BOTTOM_DP);
        // Full screen and the centre button first: they stay longest.
        int rowTop = height - clear - size;
        int right = width - side;
        l.place(FULLSCREEN, right - size, rowTop, size, size);
        // The centre button at its smallest; it grows into what's left at the end. Where full screen
        // is in its way (a very small video), it goes in the middle of what's above instead.
        int playMin = l.dp(PLAY_MIN_DP);
        boolean raised = l.boxes[FULLSCREEN] != null && !l.free(PLAY, l.centred(playMin, height), 0);
        int middle = raised ? rowTop : height; // the height play is centred in
        int room = raised ? rowTop - 2 * l.dp(2) : height - 2 * clear;
        if (width >= playMin && room >= playMin) l.boxes[PLAY] = l.centred(playMin, middle);

        int topY = side;
        // Too low for two rows: hide, copy and share move left of the bottom buttons.
        boolean oneRow = height < side + size + l.dp(4) + size + clear;
        int topRight = right;
        if (top) {
            if (oneRow && l.boxes[FULLSCREEN] != null) {
                // As many of loop and mute as leave room for the hide button.
                for (int n = 3; n >= 1 && l.boxes[HIDE] == null; n--) {
                    int anchor = right - n * size - (n - 1) * gap - l.dp(HIDE_GAP_DP);
                    if (l.place(HIDE, anchor - size, topY, size, size)) topRight = anchor;
                }
            } else {
                l.place(HIDE, right - size, topY, size, size);
            }
        }

        // Right to left: full screen, loop, mute; without room for both, mute takes loop's place.
        if (l.boxes[FULLSCREEN] != null) {
            int second = right - 2 * size - gap;
            if (l.place(LOOP, second, rowTop, size, size)
                    && !l.place(MUTE, second - gap - size, rowTop, size, size)) {
                l.boxes[LOOP] = null;
            }
            if (l.boxes[MUTE] == null) l.place(MUTE, second, rowTop, size, size);
        }

        if (l.boxes[HIDE] != null) {
            int copyLeft = topRight - size - l.dp(HIDE_GAP_DP) - size;
            // Share and copy come and go together.
            if (l.place(COPY, copyLeft, topY, size, size)
                    && !l.place(SHARE, copyLeft - gap - size, topY, size, size)) {
                l.boxes[COPY] = null;
            }
        }

        if (l.boxes[LOOP] != null && currentWidth > 0) {
            int pillH = l.dp(PILL_DP);
            int pillTop = rowTop + (size - pillH) / 2;
            int limit = l.boxes[MUTE][0] - gap;
            if (side + fullWidth <= limit && l.place(TIME, side, pillTop, fullWidth, pillH)) {
                l.time = TIME_FULL;
            } else if (side + currentWidth <= limit && l.place(TIME, side, pillTop, currentWidth, pillH)) {
                l.time = TIME_CURRENT;
            }
        }

        if (l.boxes[PLAY] != null) {
            for (int dp = PLAY_DP; dp > PLAY_MIN_DP; dp -= 2) {
                int d = l.dp(dp);
                if (d > width || d > room) continue;
                int[] box = l.centred(d, middle);
                if (l.free(PLAY, box, l.dp(2))) {
                    l.boxes[PLAY] = box;
                    break;
                }
            }
        }
        return l;
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    /** A [d] square in the middle of the video's top [h] px. */
    private int[] centred(int d, int h) {
        int x = (width - d) / 2, y = (h - d) / 2;
        return new int[]{x, y, x + d, y + d};
    }

    /** Puts [element] there if it is inside the video, clear of the dot's strip and of the others. */
    private boolean place(int element, int left, int top, int w, int h) {
        int[] box = {left, top, left + w, top + h};
        if (left < dp(SIDE_DP) || box[2] > width || top < 0 || box[3] > height - dp(BOTTOM_DP)) return false;
        if (!free(element, box, 0)) return false;
        boxes[element] = box;
        return true;
    }

    private boolean free(int element, int[] box, int margin) {
        for (int i = 0; i < COUNT; i++) {
            if (i != element && boxes[i] != null && overlap(box, boxes[i], margin)) return false;
        }
        return true;
    }

    static boolean overlap(int[] a, int[] b, int margin) {
        return a[0] < b[2] + margin && b[0] < a[2] + margin && a[1] < b[3] + margin && b[1] < a[3] + margin;
    }

    /**
     * The button whose touch area (at least 40 dp) holds [x], [y], the nearest one where two do, or
     * -1. The time pill isn't a button.
     */
    int nearest(float x, float y) {
        int best = -1;
        float bestDistance = Float.MAX_VALUE;
        for (int i = 0; i < TIME; i++) {
            int[] b = boxes[i];
            if (b == null) continue;
            float distance = Math.max(Math.abs(x - (b[0] + b[2]) / 2f), Math.abs(y - (b[1] + b[3]) / 2f));
            if (distance > Math.max(dp(TOUCH_DP), b[2] - b[0]) / 2f || distance >= bestDistance) continue;
            best = i;
            bestDistance = distance;
        }
        return best;
    }

    /** Whether a drag starting [y] from the top of a video [height] high seeks. */
    static boolean inSeekZone(float y, int height, float density) {
        return y >= height - Math.round(SEEK_ZONE_DP * density);
    }

    /** The position after a drag of [dx] along a bar [width] wide that began at [start] (both 0-1). */
    static float seek(float start, float dx, float width) {
        return Math.max(0f, Math.min(1f, start + dx / Math.max(1f, width)));
    }

    /** m:ss, or h:mm:ss from an hour on. */
    static String clock(int ms) {
        int s = Math.max(0, ms / 1000);
        return s >= 3600
                ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }
}
