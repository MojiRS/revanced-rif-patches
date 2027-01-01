package app.revanced.extension.rif;

import static app.revanced.extension.rif.PlayerLayout.COPY;
import static app.revanced.extension.rif.PlayerLayout.FULLSCREEN;
import static app.revanced.extension.rif.PlayerLayout.HIDE;
import static app.revanced.extension.rif.PlayerLayout.LOOP;
import static app.revanced.extension.rif.PlayerLayout.MUTE;
import static app.revanced.extension.rif.PlayerLayout.PLAY;
import static app.revanced.extension.rif.PlayerLayout.SHARE;
import static app.revanced.extension.rif.PlayerLayout.TIME;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** JVM tests for the new player controls' layout and seeking. Density 1 unless said: px = dp. */
public class PlayerLayoutTest {

    // Time pill widths for "0:14" and "0:14 / 0:42".
    private static final int CURRENT = 40, FULL = 80;

    private static PlayerLayout of(int w, int h) {
        return PlayerLayout.of(w, h, 1f, CURRENT, FULL, true);
    }

    @Test
    public void fullWidthShowsEverything() {
        PlayerLayout l = of(360, 202);
        for (int i = 0; i < PlayerLayout.COUNT; i++) assertNotNull("element " + i, l.boxes[i]);
        assertEquals(PlayerLayout.TIME_FULL, l.time);
        assertArrayEquals(new int[]{156, 77, 204, 125}, l.boxes[PLAY]);
        assertArrayEquals(new int[]{326, 166, 354, 194}, l.boxes[FULLSCREEN]);
        assertArrayEquals(new int[]{290, 166, 318, 194}, l.boxes[LOOP]); // 8 apart
        assertArrayEquals(new int[]{254, 166, 282, 194}, l.boxes[MUTE]);
        assertArrayEquals(new int[]{326, 6, 354, 34}, l.boxes[HIDE]);
        assertArrayEquals(new int[]{282, 6, 310, 34}, l.boxes[COPY]); // 16 from hide
        assertArrayEquals(new int[]{246, 6, 274, 34}, l.boxes[SHARE]); // 8 from copy
        assertEquals(6, l.boxes[TIME][0]);
    }

    @Test
    public void totalTimeGoesFirstThenCurrentThenLoop() {
        assertEquals(PlayerLayout.TIME_CURRENT, of(180, 101).time);
        PlayerLayout narrow = of(150, 100);
        assertEquals(PlayerLayout.TIME_NONE, narrow.time);
        assertNotNull(narrow.boxes[LOOP]);
        PlayerLayout narrower = of(100, 150);
        assertNull(narrower.boxes[LOOP]);
        assertNotNull(narrower.boxes[MUTE]);
        assertNotNull(narrower.boxes[FULLSCREEN]);
        assertNotNull(narrower.boxes[PLAY]);
    }

    @Test
    public void shareAndCopyGoBeforeHide() {
        PlayerLayout l = of(100, 150);
        assertNotNull(l.boxes[HIDE]);
        assertNull(l.boxes[SHARE]);
        assertNull(l.boxes[COPY]);
    }

    @Test
    public void lowVideoPutsHideBesideTheBottomButtons() {
        PlayerLayout l = of(360, 57);
        assertNotNull(l.boxes[HIDE]);
        assertNotNull(l.boxes[FULLSCREEN]);
        assertNotNull(l.boxes[PLAY]);
        assertNotNull(l.boxes[LOOP]);
        assertTrue(l.boxes[HIDE][2] <= l.boxes[MUTE][0]);
    }

    @Test
    public void smallVideoKeepsPlayAndFullScreen() {
        PlayerLayout l = of(48, 84);
        assertNotNull(l.boxes[FULLSCREEN]);
        assertNotNull(l.boxes[PLAY]); // raised above full screen
        assertTrue(l.boxes[PLAY][3] <= l.boxes[FULLSCREEN][1]);
    }

    @Test
    public void tinyVideoStillHasNoOverlap() {
        PlayerLayout l = of(30, 30);
        for (int i = 0; i < PlayerLayout.COUNT; i++) assertNull("element " + i, l.boxes[i]);
    }

    @Test
    public void noShownElementsOverlapOrLeaveTheVideo() {
        int[] sizes = {20, 30, 40, 48, 57, 64, 74, 90, 100, 120, 150, 180, 200, 260, 360, 420};
        for (float density : new float[]{1f, 2.625f, 3f}) {
            for (int wd : sizes) {
                for (int hd : sizes) {
                    int w = Math.round(wd * density), h = Math.round(hd * density);
                    PlayerLayout l = PlayerLayout.of(w, h, density, Math.round(CURRENT * density),
                            Math.round(FULL * density), true);
                    String size = wd + "x" + hd + " @" + density;
                    for (int i = 0; i < PlayerLayout.COUNT; i++) {
                        int[] a = l.boxes[i];
                        if (a == null) continue;
                        assertTrue(size + " inside " + i, a[0] >= 0 && a[1] >= 0 && a[2] <= w && a[3] <= h);
                        for (int j = i + 1; j < PlayerLayout.COUNT; j++) {
                            int[] b = l.boxes[j];
                            if (b != null) assertTrue(size + " " + i + "/" + j, !PlayerLayout.overlap(a, b, 0));
                        }
                    }
                }
            }
        }
    }

    @Test
    public void withoutButtonsThereIsNoTopRow() {
        PlayerLayout l = PlayerLayout.of(360, 202, 1f, CURRENT, FULL, false);
        assertNull(l.boxes[HIDE]);
        assertNull(l.boxes[SHARE]);
        assertNull(l.boxes[COPY]);
    }

    @Test
    public void unknownLengthHidesTheTime() {
        assertNull(PlayerLayout.of(360, 202, 1f, 0, 0, true).boxes[TIME]);
    }

    @Test
    public void nearestButtonWinsAndHidesTouchAreaIsItsOwn() {
        PlayerLayout l = of(360, 202);
        // Between share (centre 260) and copy (296): each gets its own side.
        assertEquals(SHARE, l.nearest(277, 20));
        assertEquals(COPY, l.nearest(279, 20));
        // Between copy (296) and hide (340) is dead space, neither reaches into the other's area.
        assertEquals(COPY, l.nearest(316, 20));
        assertEquals(-1, l.nearest(318, 45));
        assertEquals(HIDE, l.nearest(321, 20));
        assertEquals(-1, l.nearest(100, 100));
    }

    @Test
    public void seekIsRelativeAndClamped() {
        // At 10 %, dragging from 50 % to 70 % of the bar gives 30 %.
        assertEquals(0.3f, PlayerLayout.seek(0.1f, 0.2f * 360, 360), 0.0001f);
        assertEquals(0f, PlayerLayout.seek(0.1f, -360, 360), 0);
        assertEquals(1f, PlayerLayout.seek(0.9f, 360, 360), 0);
    }

    @Test
    public void seekZoneIsTheBottomStrip() {
        assertTrue(PlayerLayout.inSeekZone(180, 202, 1f));
        assertTrue(!PlayerLayout.inSeekZone(179, 202, 1f));
    }

    @Test
    public void clockFormat() {
        assertEquals("0:00", PlayerLayout.clock(0));
        assertEquals("0:14", PlayerLayout.clock(14_900));
        assertEquals("12:05", PlayerLayout.clock(725_000));
        assertEquals("1:02:03", PlayerLayout.clock(3_723_000));
    }
}
