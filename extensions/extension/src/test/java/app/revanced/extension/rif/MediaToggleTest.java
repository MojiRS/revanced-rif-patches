package app.revanced.extension.rif;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** JVM tests for {@link MediaToggle}'s button geometry. */
public class MediaToggleTest {

    // 18 px boxes, 6 px gaps: share, copy and open side by side, hide above open.
    @Test
    public void fourButtonsNeedRoomForTheirGaps() {
        assertTrue(MediaToggle.fits(78, 54, 18, 6));
        assertFalse(MediaToggle.fits(77, 54, 18, 6));
        assertFalse(MediaToggle.fits(78, 53, 18, 6));
    }

    @Test
    public void cornerGapLeavesOnePixelToTheLineAbove() {
        // Half a button (23) + descenders (8) + 1, less the 13 every image already has above it.
        assertEquals(19, MediaToggle.cornerGap(23, 8, 13, 0));
        // What follows the image (a space here) makes its line deeper, and the image sits lower.
        assertEquals(9, MediaToggle.cornerGap(23, 8, 13, 10));
        // Large text: the space is already there.
        assertEquals(0, MediaToggle.cornerGap(23, 12, 40, 0));
    }

    @Test
    public void whatFollowsMediaDeepensItsLine() {
        assertEquals(8, MediaToggle.lineDescent("a\nI\nb ", 3, 8, 10));
        assertEquals(0, MediaToggle.lineDescent("a\nI", 3, 8, 10));
        assertEquals(8, MediaToggle.lineDescent("a\nI \nb ", 3, 8, 10));
        assertEquals(10, MediaToggle.lineDescent("a\nI ", 3, 8, 10));
    }
}
