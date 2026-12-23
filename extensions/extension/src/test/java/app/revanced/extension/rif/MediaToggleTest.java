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
    public void hideButtonIsInsideTheCornerOrCentred() {
        assertEquals(15, MediaToggle.hideInset(200, 18, 6));
        assertEquals(15, MediaToggle.hideInset(30, 18, 6));
        // No room for a gap on both sides: the middle.
        assertEquals(12, MediaToggle.hideInset(24, 18, 6));
        assertEquals(9, MediaToggle.hideInset(18, 18, 6));
    }

    @Test
    public void albumCounterStaysClearOfTheHideButton() {
        assertEquals(194f, MediaToggle.counterRight(200, Float.MAX_VALUE, 6), 0);
        assertEquals(170f, MediaToggle.counterRight(200, 176, 6), 0);
    }
}
