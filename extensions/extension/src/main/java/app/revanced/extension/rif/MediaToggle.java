package app.revanced.extension.rif;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.text.Editable;
import android.text.Selection;
import android.text.Spannable;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.text.style.ImageSpan;
import android.text.style.URLSpan;
import android.util.Log;
import android.view.MotionEvent;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Buttons on inline media, and media shown and hidden on demand (I-73).
 *
 * <ul>
 *   <li><b>Buttons</b> ("Inline media buttons"): round, like the new player controls'
 *   (PlayerViews). <i>Tap media</i>: a tap on an image shows four inside its corners (hide; open, share and
 *   copy, which do what GO, SHARE and COPY do in rif's link popup) instead of opening that popup,
 *   until it or other media is tapped or it scrolls off screen. <i>Selected comment</i>: media in the
 *   selected comment has a hide button at the same place as in tap mode.</li>
 *   <li><b>Hide</b> takes the media out of the body (rif's cached text, and every TextView showing it)
 *   and puts an {@link ExpandClickSpan} on its link; tapping the link puts the same spans back (no
 *   reload).</li>
 *   <li><b>Tap to expand</b> ("Tap media links to show them inline"): embed() puts an
 *   {@link ExpandClickSpan} without media on links that may be media of a kind that's switched off;
 *   a tap loads it inline ({@link InlineImages#expand}).</li>
 * </ul>
 *
 * Videos: with "New player controls" the buttons are views of the player's overlay (InlineVideos);
 * with the classic controls, only a hide button, drawn here like the images'.
 *
 * The buttons can't be drawn in the text: its cached drawing would have to be re-recorded each time. So
 * each is a drawable in the ViewOverlay of the nearest ancestor that holds it whole (the comment's
 * column, or the post body's padded frame), placed from where the span was last drawn. Taps are caught
 * wherever they land: in the TextView (InlineImages' touch listener), over a video (the overlay box),
 * or beside the TextView (a TouchDelegate on the ancestors up to that one, which only get touches no
 * child took).
 */
final class MediaToggle {

    private MediaToggle() {}

    private static final String TAG = "RifInlineImages";

    // Visible button (as on videos; down to the minimum on small media), touch area, and the "small
    // media" limit, in dp.
    private static final int BUTTON_DP = 28;
    private static final int BUTTON_MIN_DP = 18;
    private static final int TOUCH_DP = 40;
    private static final int SMALL_DP = 64;
    // From a button to the media's edge, and at least that between two buttons.
    private static final int INSET_DP = 6;
    // How many ancestors up the button's host may be.
    private static final int MAX_HOST_DEPTH = 4;

    // ---- whether buttons show --------------------------------------------------------------

    /** Media the buttons can work on: in a body (not a placeholder), and not in a feed preview. */
    private static boolean eligible(TextView tv, InlineImages.FitImageSpan span) {
        return !(span instanceof InlineImages.PlaceholderSpan) && span.placement != null
                && !InlineImages.isHeightLimited(tv);
    }

    /** "No buttons on small media" is on and [span], as drawn, is small. */
    private static boolean tooSmall(InlineImages.FitImageSpan span) {
        int min = dp(SMALL_DP);
        return (span.width() < min || span.height() < min) && Settings.noButtonsOnSmallMedia();
    }

    /** "Tap media": whether a tap on [span] shows its buttons: an image or album they fit in. */
    static boolean showsOnTap(TextView tv, InlineImages.FitImageSpan span) {
        return Settings.inlineMediaButtons() == Settings.BUTTONS_TAP && eligible(tv, span)
                && !(span instanceof InlineVideos.VideoSpan) && !tooSmall(span)
                && fits(span.width(), span.height(), dp(BUTTON_MIN_DP), dp(INSET_DP));
    }

    /** Whether media [w] x [h] holds share, copy and open side by side, and hide above open, [gap] apart. */
    static boolean fits(int w, int h, int box, int gap) {
        return w >= 3 * box + 4 * gap && h >= 2 * box + 3 * gap;
    }

    /**
     * The size of the buttons on media [w] x [h]: [max], or as much as leaves room for all four (see
     * {@link #fits}) and keeps those in the corners off an album's arrows, which start [arrowTop] from
     * the top (MAX_VALUE without arrows); at least [min].
     */
    static int buttonSize(int w, int h, int arrowTop, int min, int max, int gap) {
        int room = Math.min((w - 4 * gap) / 3, (h - 3 * gap) / 2);
        return Math.max(min, Math.min(max, Math.min(room, arrowTop - gap)));
    }

    private static int buttonSize(InlineImages.FitImageSpan span) {
        int arrowTop = span instanceof InlineImages.AlbumImageSpan
                ? ((InlineImages.AlbumImageSpan) span).arrowTop() : Integer.MAX_VALUE;
        return buttonSize(span.width(), span.height(), arrowTop, dp(BUTTON_MIN_DP), dp(BUTTON_DP), dp(INSET_DP));
    }

    /**
     * "Selected comment": whether [span] gets a hide button while its comment is selected: any media
     * that holds it whole. Never in a post body: rif can collapse it.
     */
    private static boolean showsWhenSelected(TextView tv, InlineImages.FitImageSpan span) {
        int box = dp(BUTTON_MIN_DP);
        return eligible(tv, span) && !tooSmall(span) && span.width() >= box && span.height() >= box;
    }

    /** Whether video [span] gets buttons at all: share, copy and hide with its controls. */
    static boolean videoButtons(TextView tv, InlineImages.FitImageSpan span) {
        return Settings.inlineMediaButtons() != Settings.BUTTONS_OFF && eligible(tv, span) && !tooSmall(span);
    }

    /** "Selected comment", and [tv] is the selected comment's body: its videos show the hide button. */
    static boolean videoSelected(TextView tv) {
        return Settings.inlineMediaButtons() == Settings.BUTTONS_SELECTED && inSelectedComment(tv);
    }

    /**
     * How far the hide button's centre is from the top and right edges of media [size] wide or high:
     * [gap] and half a [box], or the middle of media too small for a gap on both sides.
     */
    static int hideInset(int size, int box, int gap) {
        return Math.min(gap + box / 2, size / 2);
    }

    /** Where an album's counter ends (its right edge): [gap] from the edge, or from the hide button at [hideLeft]. */
    static float counterRight(float boxW, float hideLeft, float gap) {
        return Math.min(boxW, hideLeft) - gap;
    }

    // ---- the selected comment ---------------------------------------------------------------

    private static int navId = -1;

    /**
     * The nav row (DONE / HIDE / PREV / NEXT, R.id.comment_nav) of the comment [tv] is the body of,
     * which rif's CommentBinder shows only in the selected comment; null outside a comment row (the
     * post body). Looks only within [tv]'s list row: the RecyclerView would find another row's.
     */
    private static View commentNav(TextView tv) {
        if (navId == -1) {
            navId = tv.getResources().getIdentifier("comment_nav", "id", tv.getContext().getPackageName());
        }
        if (navId == 0) return null;
        View v = tv;
        for (int depth = 0; depth < 10; depth++) {
            ViewParent p = v.getParent();
            if (!(p instanceof View) || isRecycler(p)) break;
            v = (View) p;
        }
        return v.findViewById(navId);
    }

    private static boolean inSelectedComment(TextView tv) {
        View nav = commentNav(tv);
        return nav != null && nav.getVisibility() == View.VISIBLE;
    }

    static boolean isRecycler(Object o) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            if ("androidx.recyclerview.widget.RecyclerView".equals(c.getName())) return true;
        }
        return false;
    }

    /**
     * {@link #update} after the current bind: rif sets a comment's text first and its nav row
     * (selected or not) afterwards, so the first update can see the old selection.
     */
    static void updateLater(TextView tv) {
        if (Settings.inlineMediaButtons() != Settings.BUTTONS_SELECTED) return;
        WeakReference<TextView> ref = new WeakReference<>(tv);
        InlineImages.MAIN.post(() -> {
            TextView t = ref.get();
            if (t != null) update(t);
        });
    }

    // ---- the buttons of one TextView -------------------------------------------------------

    private static final int HIDE = 0, OPEN = 1, SHARE = 2, COPY = 3;

    private static final class Button {
        final InlineImages.FitImageSpan span;
        final int action;
        final float cx, cy; // centre, in the TextView's coordinates
        final int half; // of its size
        ButtonDrawable drawable;

        Button(InlineImages.FitImageSpan span, int action, float cx, float cy, int half) {
            this.span = span;
            this.action = action;
            this.cx = cx;
            this.cy = cy;
            this.half = half;
        }

        boolean same(Button other) {
            return other != null && span == other.span && action == other.action;
        }
    }

    private static final class Buttons {
        final List<Button> list = new ArrayList<>();
        WeakReference<ViewGroup> host;
        // Views from the TextView up to (not including) the host, watched for layout changes.
        final List<WeakReference<View>> watched = new ArrayList<>();
        View.OnLayoutChangeListener relayout;
    }

    private static final WeakHashMap<TextView, Buttons> BUTTONS = new WeakHashMap<>();

    /** Main thread: puts [tv]'s buttons where its media is now (none if none qualifies). */
    static void update(TextView tv) {
        place(tv);
        InlineVideos.refreshButtons(tv); // the new controls' buttons are views of their own
        try {
            moveCounters(tv);
        } catch (Throwable t) {
            Log.w(TAG, "album counter update failed", t);
        }
    }

    /**
     * Tells the albums in [tv] where their hide button is, for their counter to make room, and draws
     * them again if that changed. Several TextViews can show one album: while rif animates a comment's
     * row into its new state (selected or not), the old row stays on screen with the old buttons, and a
     * feed preview shares it with the comments page. The one bound last decides, while it's attached.
     */
    private static void moveCounters(TextView tv) {
        CharSequence text = tv.getText();
        if (!(text instanceof Spanned)) return;
        for (InlineImages.AlbumImageSpan album
                : ((Spanned) text).getSpans(0, text.length(), InlineImages.AlbumImageSpan.class)) {
            List<TextView> showing = showing(album, tv);
            TextView decides = album.boundTo == null ? null : album.boundTo.get();
            if (decides == null || !decides.isAttachedToWindow() || !showing.contains(decides)) {
                decides = null;
                for (TextView v : showing) if (v.isAttachedToWindow()) decides = v;
            }
            float hideLeft = decides == null ? Float.MAX_VALUE : hideLeft(decides, album);
            if (album.hideLeft == hideLeft) continue;
            album.hideLeft = hideLeft;
            for (TextView v : showing) {
                // Re-records every block of selectable text (see InlineImages.fill).
                v.setShadowLayer(v.getShadowRadius(), v.getShadowDx(), v.getShadowDy(), v.getShadowColor());
                v.invalidate();
            }
        }
    }

    /** The left edge of [span]'s hide button in [tv], from the media's left edge; MAX_VALUE without one. */
    private static float hideLeft(TextView tv, InlineImages.FitImageSpan span) {
        Buttons buttons = BUTTONS.get(tv);
        if (buttons != null) {
            for (Button b : buttons.list) {
                if (b.span != span || b.action != HIDE) continue;
                return span.width() - hideInset(span.width(), 2 * b.half, dp(INSET_DP)) - b.half;
            }
        }
        return Float.MAX_VALUE;
    }

    // A row that goes (the old one, once rif's animation ends; one scrolled away) takes its buttons
    // along. The list may bring it back without binding it again. Posted: these run while the list
    // changes its rows.
    private static final View.OnAttachStateChangeListener ATTACHED = new View.OnAttachStateChangeListener() {
        @Override
        public void onViewAttachedToWindow(View v) {
            InlineImages.MAIN.post(() -> update((TextView) v));
        }

        @Override
        public void onViewDetachedFromWindow(View v) {
            InlineImages.MAIN.post(() -> update((TextView) v));
        }
    };

    private static void place(TextView tv) {
        try {
            Buttons old = BUTTONS.remove(tv);
            if (old != null) clear(old);
            CharSequence text = tv.getText();
            if (!(text instanceof Spanned) || !tv.isAttachedToWindow()) return;
            Spanned sp = (Spanned) text;
            int mode = Settings.inlineMediaButtons();
            if (mode == Settings.BUTTONS_OFF) return;
            Buttons buttons = new Buttons();
            float ox = tv.getTotalPaddingLeft() - tv.getScrollX();
            float oy = tv.getTotalPaddingTop() - tv.getScrollY();
            if (mode == Settings.BUTTONS_TAP) {
                InlineImages.FitImageSpan span = shown();
                if (span != null && span.drawn && sp.getSpanStart(span) >= 0 && showsOnTap(tv, span)) {
                    addTapButtons(buttons.list, span, ox + span.drawnX, oy + span.drawnY);
                    watch(tv);
                }
            }
            boolean selected = mode == Settings.BUTTONS_SELECTED && inSelectedComment(tv);
            boolean newControls = Settings.newPlayerControls();
            // The new controls' hide button isn't in the list, but a deselect must be noticed.
            boolean follow = false;
            for (InlineImages.FitImageSpan span : sp.getSpans(0, sp.length(), InlineImages.FitImageSpan.class)) {
                if (!span.drawn) continue;
                if (span instanceof InlineVideos.VideoSpan) {
                    if (!videoButtons(tv, span)) continue;
                    if (newControls) {
                        follow |= selected;
                        continue;
                    }
                    // The classic controls: the hide button with them, or in the selected comment.
                    InlineVideos.VideoSpan video = (InlineVideos.VideoSpan) span;
                    if (!selected && !InlineVideos.controlsShown(tv, video)) continue;
                    int min = dp(BUTTON_MIN_DP);
                    if (span.width() < min || span.height() < min) continue;
                    // On a low video the control bar reaches the button, which shrinks for it; where
                    // that isn't enough, it waits until the bar goes.
                    int barTop = InlineVideos.controlsTop(tv, video);
                    int box = Math.max(min, Math.min(buttonSize(span), barTop - dp(INSET_DP)));
                    Button hide = hideButton(span, ox + span.drawnX, oy + span.drawnY, box);
                    if (barTop < hide.cy - oy - span.drawnY + hide.half) continue;
                    buttons.list.add(hide);
                } else if (selected && showsWhenSelected(tv, span)) {
                    buttons.list.add(hideButton(span, ox + span.drawnX, oy + span.drawnY, buttonSize(span)));
                }
            }
            if (buttons.list.isEmpty() && !follow) return;

            // The host: the nearest ancestor that holds every button whole.
            float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            for (Button b : buttons.list) {
                minX = Math.min(minX, b.cx - b.half);
                minY = Math.min(minY, b.cy - b.half);
                maxX = Math.max(maxX, b.cx + b.half);
                maxY = Math.max(maxY, b.cy + b.half);
            }
            ViewGroup host = null;
            float[] offset = null;
            ViewParent p = tv.getParent();
            for (int depth = 0; depth < MAX_HOST_DEPTH && p instanceof ViewGroup; depth++, p = p.getParent()) {
                ViewGroup g = (ViewGroup) p;
                float[] o = offsetIn(tv, g);
                if (o == null) break;
                host = g;
                offset = o;
                if (minX + o[0] >= 0 && minY + o[1] >= 0 && maxX + o[0] <= g.getWidth() && maxY + o[1] <= g.getHeight()) {
                    break;
                }
            }
            if (host == null) return;

            Context ctx = tv.getContext();
            for (Button b : buttons.list) {
                ButtonDrawable d = newButtonDrawable(ctx, b.action);
                int l = Math.round(b.cx + offset[0]) - b.half, t = Math.round(b.cy + offset[1]) - b.half;
                d.setBounds(l, t, l + 2 * b.half, t + 2 * b.half);
                d.setPressed(isPressed(b));
                host.getOverlay().add(d);
                b.drawable = d;
            }
            buttons.host = new WeakReference<>(host);

            // Follow layout changes between the TextView and the host (e.g. rif showing a selected
            // comment's nav row above the body), and catch taps beside the TextView.
            WeakReference<TextView> ref = new WeakReference<>(tv);
            buttons.relayout = (v, l, t, r, b, ol, ot, or, ob) -> {
                TextView owner = ref.get();
                if (owner != null) owner.post(() -> update(owner));
            };
            for (View v = tv; v != host && v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
                v.addOnLayoutChangeListener(buttons.relayout);
                buttons.watched.add(new WeakReference<>(v));
                if (v != tv && v instanceof ViewGroup) delegate((ViewGroup) v, tv);
            }
            if (!buttons.list.isEmpty()) delegate(host, tv);
            tv.removeOnAttachStateChangeListener(ATTACHED);
            tv.addOnAttachStateChangeListener(ATTACHED);
            BUTTONS.put(tv, buttons);
        } catch (Throwable t) {
            Log.w(TAG, "media button update failed", t);
        }
    }

    /** The hide button, [box] in size, of media whose top-left corner is at [left], [top] (in the TextView). */
    private static Button hideButton(InlineImages.FitImageSpan span, float left, float top, int box) {
        int gap = dp(INSET_DP);
        return new Button(span, HIDE, left + span.width() - hideInset(span.width(), box, gap),
                top + hideInset(span.height(), box, gap), box / 2);
    }

    /** A video in [tv] showed or hid its controls, or they were laid out. */
    static void controlsChanged(TextView tv) {
        if (tv == null) return;
        WeakReference<TextView> ref = new WeakReference<>(tv);
        InlineImages.MAIN.post(() -> {
            TextView t = ref.get();
            if (t != null) update(t);
        });
    }

    /** The four buttons of media whose top-left corner is at [left], [top] (in the TextView). */
    private static void addTapButtons(List<Button> list, InlineImages.FitImageSpan span, float left, float top) {
        int box = buttonSize(span), half = box / 2, gap = dp(INSET_DP);
        int in = gap + half; // from an edge to a button's centre
        float right = left + span.width(), bottom = top + span.height();
        list.add(hideButton(span, left, top, box));
        list.add(new Button(span, OPEN, right - in, bottom - in, half));
        list.add(new Button(span, SHARE, left + in, bottom - in, half));
        list.add(new Button(span, COPY, left + in + 2 * half + gap, bottom - in, half));
    }

    private static void clear(Buttons buttons) {
        ViewGroup host = buttons.host == null ? null : buttons.host.get();
        if (host != null) {
            for (Button b : buttons.list) if (b.drawable != null) host.getOverlay().remove(b.drawable);
        }
        for (WeakReference<View> ref : buttons.watched) {
            View v = ref.get();
            if (v != null) v.removeOnLayoutChangeListener(buttons.relayout);
        }
    }

    /** [tv]'s position in [ancestor]'s coordinates, or null if it isn't one. */
    private static float[] offsetIn(View tv, ViewGroup ancestor) {
        float x = 0, y = 0;
        View v = tv;
        while (v != ancestor) {
            x += v.getLeft() + v.getTranslationX();
            y += v.getTop() + v.getTranslationY();
            ViewParent p = v.getParent();
            if (!(p instanceof ViewGroup)) return null;
            ViewGroup g = (ViewGroup) p;
            x -= g.getScrollX();
            y -= g.getScrollY();
            v = g;
        }
        return new float[]{x, y};
    }

    /** A span was drawn somewhere new (or at a new size): the buttons of TextViews showing it follow. */
    static void spanMoved(InlineImages.FitImageSpan span) {
        for (TextView tv : showing(span, null)) update(tv);
    }

    // ---- tap mode: the media showing its buttons --------------------------------------------

    // At most one at a time (main thread only). It stays while rif's comments are off screen (the
    // media opened full screen), and ends with a tap on it or on other media, hiding it, or once it
    // has scrolled off screen (WATCHER, before each frame).
    private static WeakReference<InlineImages.FitImageSpan> shownSpan = new WeakReference<>(null);
    // The TextView and list it was last seen in, and a view of the window WATCHER runs for.
    private static WeakReference<TextView> shownView = new WeakReference<>(null);
    private static WeakReference<View> shownList = new WeakReference<>(null);
    private static WeakReference<View> watchedRoot = new WeakReference<>(null);

    private static final ViewTreeObserver.OnPreDrawListener WATCHER = () -> {
        try {
            checkOnScreen();
        } catch (Throwable t) {
            Log.w(TAG, "media button check failed", t);
        }
        return true;
    };

    private static InlineImages.FitImageSpan shown() {
        return shownSpan.get();
    }

    /**
     * A tap on [image]: true if it was for the buttons (shown, or gone again on a second tap).
     * Otherwise the tap is the caller's; other media's buttons go either way.
     */
    static boolean onMediaTap(TextView tv, ImageSpan image) {
        if (image instanceof InlineImages.FitImageSpan && showsOnTap(tv, (InlineImages.FitImageSpan) image)) {
            boolean again = shown() == image;
            dismiss();
            if (!again) {
                shownSpan = new WeakReference<>((InlineImages.FitImageSpan) image);
                for (TextView v : showing(image, tv)) update(v);
            }
            return true;
        }
        otherMediaTapped(image);
        return false;
    }

    /** A tap on [image] that isn't for its buttons (a video, an album's arrow): other media's go. */
    static void otherMediaTapped(ImageSpan image) {
        InlineImages.FitImageSpan span = shown();
        if (span != null && span != image) dismiss();
    }

    private static void dismiss() {
        InlineImages.FitImageSpan span = shown();
        shownSpan = new WeakReference<>(null);
        unwatch();
        if (span == null) return;
        for (TextView tv : showing(span, shownView.get())) update(tv);
    }

    private static void watch(TextView tv) {
        shownView = new WeakReference<>(tv);
        View list = tv;
        while (list != null && !isRecycler(list)) {
            list = list.getParent() instanceof View ? (View) list.getParent() : null;
        }
        shownList = new WeakReference<>(list);
        View root = tv.getRootView();
        if (watchedRoot.get() == root) return;
        unwatch();
        root.getViewTreeObserver().addOnPreDrawListener(WATCHER);
        watchedRoot = new WeakReference<>(root);
    }

    private static void unwatch() {
        View root = watchedRoot.get();
        if (root != null) root.getViewTreeObserver().removeOnPreDrawListener(WATCHER);
        watchedRoot = new WeakReference<>(null);
    }

    private static void checkOnScreen() {
        InlineImages.FitImageSpan span = shown();
        if (span == null || Settings.inlineMediaButtons() != Settings.BUTTONS_TAP) {
            dismiss();
            return;
        }
        if (staysIn(shownView.get(), span)) return;
        for (TextView tv : showing(span, null)) if (staysIn(tv, span)) return; // re-bound into another row
        View list = shownList.get();
        if (list != null && list.isAttachedToWindow() && list.isShown()) dismiss(); // scrolled away
        else unwatch(); // left the comments; update() watches again if it comes back
    }

    /** True if [tv] shows [span] on screen, or is itself hidden for now (another screen is open). */
    private static boolean staysIn(TextView tv, InlineImages.FitImageSpan span) {
        if (tv == null || !tv.isAttachedToWindow() || InlineImages.isHeightLimited(tv)) return false;
        CharSequence text = tv.getText();
        if (!(text instanceof Spanned) || ((Spanned) text).getSpanStart(span) < 0) return false;
        if (!tv.isShown()) return true;
        Rect visible = new Rect();
        Point origin = new Point(); // the TextView's, in the same (window) coordinates
        if (!tv.getGlobalVisibleRect(visible, origin)) return false;
        int left = origin.x + tv.getTotalPaddingLeft() + Math.round(span.drawnX);
        int top = origin.y + tv.getTotalPaddingTop() + span.drawnY;
        return visible.intersects(left, top, left + span.width(), top + span.height());
    }

    // ---- taps on a button -------------------------------------------------------------------

    // The button a touch went down on, per view that got the touch (the TextView, a video's box, an ancestor).
    private static final WeakHashMap<View, Button> GESTURES = new WeakHashMap<>();

    /** The button whose touch area holds [ev], a touch on [owner], or null. */
    private static Button hit(View owner, TextView tv, MotionEvent ev) {
        Buttons buttons = BUTTONS.get(tv);
        if (buttons == null) return null;
        int[] loc = new int[2];
        tv.getLocationOnScreen(loc);
        // In a comment, rif holds a touch back (TextSelectionDelayFrameLayout) and, unless it was a
        // quick tap, sends the text a down of its own, whose raw position isn't the screen's.
        float rawX = owner == tv ? loc[0] + ev.getX() : ev.getRawX();
        float rawY = owner == tv ? loc[1] + ev.getY() : ev.getRawY();
        // A video's control bar keeps its taps where a touch area reaches it.
        if (InlineVideos.onControls(tv, rawX, rawY)) return null;
        float x = rawX - loc[0], y = rawY - loc[1];
        // Where two touch areas overlap (share and copy), the nearer button gets the touch.
        Button best = null;
        float bestDistance = dp(TOUCH_DP) / 2f;
        for (Button b : buttons.list) {
            float distance = Math.max(Math.abs(x - b.cx), Math.abs(y - b.cy));
            if (distance > bestDistance || (best != null && distance == bestDistance)) continue;
            best = b;
            bestDistance = distance;
        }
        // On a short album a touch area reaches an arrow: that keeps its taps, except on the button itself.
        if (best != null && bestDistance > best.half && best.span instanceof InlineImages.AlbumImageSpan
                && ((InlineImages.AlbumImageSpan) best.span).onArrow(
                        x - tv.getTotalPaddingLeft() + tv.getScrollX() - best.span.drawnX,
                        y - tv.getTotalPaddingTop() + tv.getScrollY() - best.span.drawnY)) return null;
        return best;
    }

    /**
     * A touch on the TextView itself (InlineImages' touch listener, which never consumes): true while
     * it is a tap on a button; the lift that completes one runs the button, and the caller turns it
     * into a cancel.
     */
    static boolean textTouch(TextView tv, MotionEvent ev) {
        return track(tv, tv, ev);
    }

    /** The touch on [v] was cancelled (or became a long press). */
    static void textCancel(View v) {
        endGesture(v);
    }

    /**
     * A touch on a view other than the TextView that may cover part of [tv]'s buttons (a video's box,
     * an ancestor's TouchDelegate): true = it's ours, consume it.
     */
    static boolean hostTouch(View host, MotionEvent ev, TextView tv) {
        try {
            return track(host, tv, ev);
        } catch (Throwable t) {
            Log.w(TAG, "media button touch failed", t);
            return false;
        }
    }

    /** Forgets the button [owner]'s touch went down on, no longer drawn pressed, and returns it. */
    private static Button endGesture(View owner) {
        Button button = GESTURES.remove(owner);
        if (button != null) showPressed(button, false);
        return button;
    }

    private static boolean isPressed(Button button) {
        for (Button b : GESTURES.values()) if (button.same(b)) return true;
        return false;
    }

    /**
     * Draws [button] pressed or not. By span and action, not by object: rif's highlight of the touched
     * link lays the text out again, which makes the buttons anew during the touch.
     */
    private static void showPressed(Button button, boolean on) {
        for (Buttons buttons : BUTTONS.values()) {
            for (Button b : buttons.list) if (b.same(button) && b.drawable != null) b.drawable.setPressed(on);
        }
    }

    private static boolean track(View owner, TextView tv, MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                Button button = hit(owner, tv, ev);
                endGesture(owner);
                if (button == null) return false;
                GESTURES.put(owner, button);
                showPressed(button, true);
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                return GESTURES.containsKey(owner);
            case MotionEvent.ACTION_UP: {
                Button button = endGesture(owner);
                if (button == null) return false;
                if (button.same(hit(owner, tv, ev))) {
                    // After this touch is dispatched: hiding changes the text under it.
                    tv.post(() -> run(tv, button));
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                return endGesture(owner) != null;
            default:
                return GESTURES.containsKey(owner);
        }
    }

    /** Hands an ancestor's touches no child took (beside the TextView) to the buttons first. */
    private static final class HideDelegate extends TouchDelegate {
        final View owner;
        final WeakReference<TextView> textView;

        HideDelegate(View owner, TextView tv) {
            super(new Rect(), owner);
            this.owner = owner;
            this.textView = new WeakReference<>(tv);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            TextView tv = textView.get();
            return tv != null && (hostTouch(owner, event, tv) || InlineVideos.touchBelow(tv, event));
        }
    }

    /** Has [tv]'s ancestors, up to its list row, hand over touches beside it (see HideDelegate). */
    static void delegateRow(TextView tv) {
        ViewParent p = tv.getParent();
        for (int depth = 0; depth < 10 && p instanceof ViewGroup && !isRecycler(p); depth++, p = p.getParent()) {
            delegate((ViewGroup) p, tv);
        }
    }

    private static void delegate(ViewGroup g, TextView tv) {
        TouchDelegate current = g.getTouchDelegate();
        if (current instanceof HideDelegate && ((HideDelegate) current).textView.get() == tv) return;
        // Never replace someone else's.
        if (current == null || current instanceof HideDelegate) g.setTouchDelegate(new HideDelegate(g, tv));
    }

    // ---- the buttons' actions ---------------------------------------------------------------

    private static void run(TextView tv, Button button) {
        try {
            // rif's movement method highlighted the link under the touch.
            CharSequence text = tv.getText();
            if (text instanceof Spannable) Selection.removeSelection((Spannable) text);
            if (button.action == HIDE) {
                hide(tv, button.span);
                return;
            }
            String url = button.span.placement.link.getURL();
            if (button.action == OPEN) open(tv, url);
            else if (button.action == SHARE) share(tv.getContext(), url);
            else copy(tv.getContext(), url);
        } catch (Throwable t) {
            Log.w(TAG, "media button failed", t);
        }
    }

    /** SHARE in rif's link popup. */
    static void share(Context ctx, String url) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, url);
        send.putExtra(Intent.EXTRA_SUBJECT, rifString(ctx, "link_i_saw_on_reddit", "link I saw on reddit"));
        ctx.startActivity(Intent.createChooser(send, rifString(ctx, "share_url", "Share URL")));
    }

    /** COPY in rif's link popup. */
    static void copy(Context ctx, String url) {
        ClipboardManager clipboard = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText(null, url));
        Toast.makeText(ctx, rifString(ctx, "copied_url", "Copied URL."), Toast.LENGTH_SHORT).show();
    }

    private static String rifString(Context ctx, String name, String fallback) {
        int id = ctx.getResources().getIdentifier(name, "string", ctx.getPackageName());
        return id == 0 ? fallback : ctx.getString(id);
    }

    /**
     * GO in rif's link popup: its link router, with the open mode ("External browser URLs") the
     * popup looks up in the background while it shows.
     */
    private static void open(TextView tv, String url) {
        Activity activity = activity(tv.getContext());
        boolean main = activity != null && isMainActivity(activity);
        Object fragments = main ? fragmentManager(tv) : null;
        Object source = main ? commentsSource() : null;
        Context app = tv.getContext().getApplicationContext();
        WeakReference<TextView> ref = new WeakReference<>(tv);
        new Thread(() -> {
            Object found = null;
            try {
                found = openMode(Uri.parse(url), app);
            } catch (Throwable t) {
                Log.w(TAG, "open mode lookup failed", t);
            }
            Object mode = found;
            InlineImages.MAIN.post(() -> {
                try {
                    TextView view = ref.get();
                    if (view == null || !view.isAttachedToWindow()) return; // left meanwhile
                    openLink(url, null, mode, null, null, false, null, fragments,
                            activity != null ? activity : view.getContext(), source);
                } catch (Throwable t) {
                    Log.w(TAG, "opening media failed", t);
                }
            });
        }, "RifOpenMedia").start();
    }

    private static Activity activity(Context ctx) {
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) return (Activity) ctx;
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return null;
    }

    private static boolean isMainActivity(Activity activity) {
        for (Class<?> c = activity.getClass(); c != null; c = c.getSuperclass()) {
            if (InlineVideos.RIF_MAIN_ACTIVITY.equals(c.getName())) return true;
        }
        return false;
    }

    // Stubs the patch rewrites to call rif's own code, with rif's types passed as Object (they differ
    // per build). Never called unpatched.

    /** rif's link router; the parameters are the router's. */
    private static void openLink(String url, String p1, Object mode, String p3, String p4, boolean p5,
                                 Object p6, Object fragments, Context ctx, Object source) {
    }

    /** The router's open mode for [uri], from "External browser URLs" (reads rif's database). */
    private static Object openMode(Uri uri, Context ctx) {
        return null;
    }

    /** The FragmentManager a tap on a link in [view] uses. */
    private static Object fragmentManager(View view) {
        return null;
    }

    /** The router's "opened from the comments" constant. */
    private static Object commentsSource() {
        return null;
    }

    // ---- hide and show ----------------------------------------------------------------------

    /** Takes [span]'s media out of its body and every TextView showing it; its link shows instead. */
    static void hide(TextView tv, InlineImages.FitImageSpan span) {
        try {
            InlineImages.Placement pl = span.placement;
            if (pl == null) return;
            if (shown() == span) dismiss();
            ExpandClickSpan expand = new ExpandClickSpan(pl.body, pl.link, span);
            boolean done = editEverywhere(tv, pl.body, span, t -> remove(t, span, pl, expand));
            if (done && span instanceof InlineVideos.VideoSpan) InlineVideos.hidden((InlineVideos.VideoSpan) span);
        } catch (Throwable t) {
            Log.w(TAG, "hide failed", t);
        }
    }

    private static boolean remove(Editable t, InlineImages.FitImageSpan span, InlineImages.Placement pl,
                                  ExpandClickSpan expand) {
        int s = t.getSpanStart(span), e = t.getSpanEnd(span);
        if (s < 0 || e <= s) return false;
        // Below the link: the "\n\uFFFC" line embed() inserted goes again.
        if (pl.below && !(s >= 1 && e == s + 1 && t.charAt(s - 1) == '\n' && t.charAt(s) == '\uFFFC')) return false;
        boolean dropBreak = pl.breakKind != InlineImages.BREAK_NONE && e < t.length() && t.charAt(e) == '\n';
        String restored = dropBreak && pl.breakKind == InlineImages.BREAK_REPLACED_SPACE ? " " : "";
        t.removeSpan(span);
        if (pl.click != null) t.removeSpan(pl.click);
        if (pl.below) t.replace(s - 1, dropBreak ? e + 1 : e, restored);
        else if (dropBreak) t.replace(e, e + 1, restored);
        int ls = t.getSpanStart(pl.link), le = t.getSpanEnd(pl.link);
        if (ls >= 0 && le > ls) t.setSpan(expand, ls, le, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE | Spanned.SPAN_PRIORITY);
        return true;
    }

    /** Puts hidden media ([expand]'s) back where it was, from the spans kept aside. */
    static void show(TextView tv, ExpandClickSpan expand) {
        try {
            InlineImages.FitImageSpan span = expand.hidden;
            InlineImages.Placement pl = span.placement;
            editEverywhere(tv, pl.body, expand, t -> {
                int ls = t.getSpanStart(pl.link), le = t.getSpanEnd(pl.link);
                if (ls < 0 || le <= ls) return false;
                t.removeSpan(expand);
                int start = ls, end = le;
                if (pl.below) {
                    t.insert(le, "\n\uFFFC");
                    pl.breakKind = InlineImages.breakAfter(t, le + 2);
                    start = le + 1;
                    end = le + 2;
                } else {
                    pl.breakKind = InlineImages.breakAfter(t, le);
                }
                t.setSpan(span, start, end, Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
                if (pl.click != null) {
                    t.setSpan(pl.click, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE | Spanned.SPAN_PRIORITY);
                }
                return true;
            });
        } catch (Throwable t) {
            Log.w(TAG, "show failed", t);
        }
    }

    /** One change to a body's text, applied to the body and to each TextView copy that can take it. */
    interface Edit {
        /** False (and [text] unchanged) if it can't be done there. */
        boolean apply(Editable text);
    }

    /**
     * Applies [edit] to [body] (rif's rendered body, which TextViews copy when shown) and to every
     * TextView showing it (its text holds [probe]): an Editable copy is edited the same way, any other
     * copy is replaced by the edited body, as fill() does. False if the body can't take it.
     */
    static boolean editEverywhere(TextView tapped, Spannable body, Object probe, Edit edit) {
        if (!(body instanceof Editable)) return false;
        List<TextView> showing = showing(probe, tapped);
        if (!edit.apply((Editable) body)) return false;
        for (TextView tv : showing) {
            CharSequence text = tv.getText();
            if (text != body && (!(text instanceof Editable) || !edit.apply((Editable) text))) {
                tv.setText(body); // same span objects: GIFs and videos carry on
            } else if (InlineImages.isHeightLimited(tv)) {
                tv.setText(tv.getText());
            } else {
                tv.requestLayout();
                // Re-records every block of selectable text (see InlineImages.fill).
                tv.setShadowLayer(tv.getShadowRadius(), tv.getShadowDx(), tv.getShadowDy(), tv.getShadowColor());
                tv.invalidate();
            }
            CharSequence now = tv.getText();
            if (now instanceof Spannable) Selection.removeSelection((Spannable) now);
            InlineImages.attach(tv);
        }
        return true;
    }

    /** TextViews whose text holds [span] (plus [also], if it does). */
    private static List<TextView> showing(Object span, TextView also) {
        List<TextView> out = new ArrayList<>();
        List<TextView> all = new ArrayList<>(InlineImages.WATCHED.keySet());
        if (also != null && !all.contains(also)) all.add(also);
        for (TextView tv : all) {
            CharSequence text = tv == null ? null : tv.getText();
            if (text instanceof Spanned && ((Spanned) text).getSpanStart(span) >= 0) out.add(tv);
        }
        return out;
    }

    // ---- the link's tap handler -------------------------------------------------------------

    /**
     * Over a link's text, above rif's link span (priority): shows its media inline on a tap. With
     * [hidden], that media was hidden by its button and comes back as it was; without, it's a link of
     * a kind that's switched off (tap to expand), loaded now. Leaves the link's look alone.
     */
    static final class ExpandClickSpan extends ClickableSpan {
        final Spannable body;
        final URLSpan link;
        final InlineImages.FitImageSpan hidden;

        ExpandClickSpan(Spannable body, URLSpan link, InlineImages.FitImageSpan hidden) {
            this.body = body;
            this.link = link;
            this.hidden = hidden;
        }

        @Override
        public void updateDrawState(TextPaint ds) {
            // rif's link span styles the text.
        }

        @Override
        public void onClick(View widget) {
            try {
                if (!(widget instanceof TextView)) return;
                TextView tv = (TextView) widget;
                CharSequence text = tv.getText();
                if (text instanceof Spannable) Selection.removeSelection((Spannable) text);
                // A feed preview: an ordinary link there.
                if (InlineImages.isHeightLimited(tv)) {
                    link.onClick(tv);
                    return;
                }
                // Not also a tap on the comment (rif's queued onListItemClick).
                tv.cancelPendingInputEvents();
                if (hidden != null) show(tv, this);
                else InlineImages.expand(tv, body, link, this);
            } catch (Throwable t) {
                Log.w(TAG, "media link tap failed", t);
            }
        }
    }

    // ---- the button's look --------------------------------------------------------------------

    /** [action]'s button as the new player controls draw it: same circle, icon and icon size. */
    private static ButtonDrawable newButtonDrawable(Context ctx, int action) {
        switch (action) {
            case HIDE:
                return new ButtonDrawable(InlineVideos.hideIcon(ctx), 0.72f);
            case OPEN:
                return new ButtonDrawable(InlineVideos.whiteIcon(ctx, "exo_ic_fullscreen_enter"), 0.72f);
            case SHARE:
                return new ButtonDrawable(InlineVideos.whiteIcon(ctx, "ic_share_white_24dp"), 0.65f);
            default:
                return new ButtonDrawable(InlineVideos.whiteIcon(ctx, "ic_content_copy_white_24dp"), 0.65f);
        }
    }

    private static final class ButtonDrawable extends Drawable {
        private final Paint circle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Drawable icon;
        private final float iconScale;
        private boolean pressed;

        ButtonDrawable(Drawable icon, float iconScale) {
            this.icon = icon;
            this.iconScale = iconScale;
        }

        void setPressed(boolean on) {
            if (pressed == on) return;
            pressed = on;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            PlayerViews.drawButton(canvas, b.exactCenterX(), b.exactCenterY(), b.width() / 2f, circle, pressed,
                    icon, iconScale);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static int dp(int v) {
        return Math.round(v * Resources.getSystem().getDisplayMetrics().density);
    }
}
