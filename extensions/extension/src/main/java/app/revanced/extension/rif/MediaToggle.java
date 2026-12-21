package app.revanced.extension.rif;

import android.content.Context;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.Editable;
import android.text.Selection;
import android.text.Spannable;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;
import android.util.Log;
import android.view.MotionEvent;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/**
 * Inline media shown and hidden on demand (I-73).
 *
 * <ul>
 *   <li><b>Hide button</b> ("Hide button on inline media"): a small box with rif's post-body collapse
 *   arrow, centred on each inline image's, album's or video's top-right corner. Tapping it takes the
 *   media out of the body (rif's cached text, and every TextView showing it) and puts an
 *   {@link ExpandClickSpan} on its link; tapping the link puts the same spans back (no reload).</li>
 *   <li><b>Tap to expand</b> ("Tap media links to show them inline"): embed() puts an
 *   {@link ExpandClickSpan} without media on links that may be media of a kind that's switched off;
 *   a tap loads it inline ({@link InlineImages#expand}).</li>
 * </ul>
 *
 * The button can't be drawn in the text: TextView clips its drawing to the text area, and the corner
 * sticks out past it (by half the button, to the right and above; the media gets a gap of half the
 * button above it, so that half doesn't cover the line above). So it is a drawable in the
 * ViewOverlay of the nearest ancestor that holds it whole (the comment's column, or the post body's
 * padded frame), placed from where the span was last drawn. Its taps are caught wherever they land:
 * in the TextView (InlineImages' touch listener), over a video (the overlay box), or beside the
 * TextView (a TouchDelegate on the ancestors up to that one, which only get touches no child took).
 */
final class MediaToggle {

    private MediaToggle() {}

    private static final String TAG = "RifInlineImages";

    // Visible box (rif's: an 18 dp ImageView), touch area, and the "small media" limit, in dp.
    private static final int BUTTON_DP = 18;
    private static final int TOUCH_DP = 32;
    private static final int SMALL_DP = 64;
    // How many ancestors up the button's host may be.
    private static final int MAX_HOST_DEPTH = 4;

    // ---- whether a button shows ------------------------------------------------------------

    /**
     * The one place that decides whether [span] in [tv] gets a hide button: {@link #wantsButton},
     * once the span has been drawn (its place is known).
     */
    static boolean showsButton(TextView tv, InlineImages.FitImageSpan span) {
        return span.drawn && wantsButton(tv, span);
    }

    /** Whether [span] in [tv] should have a hide button (and the gap above it that makes room). */
    private static boolean wantsButton(TextView tv, InlineImages.FitImageSpan span) {
        if (!Settings.inlineMediaHideButton()) return false;
        if (span instanceof InlineImages.PlaceholderSpan || span.placement == null) return false;
        // Feed previews: a tap there opens the post (and tap to expand isn't offered there either).
        if (InlineImages.isHeightLimited(tv)) return false;
        if (Settings.hideButtonNoSmall()) {
            int min = dp(SMALL_DP);
            if (span.width() < min || span.height() < min) return false;
        }
        if (Settings.hideButtonSelectedOnly() && !inSelectedComment(tv)) return false;
        return true;
    }

    // ---- the selected comment ---------------------------------------------------------------

    private static int navId = -1;

    /**
     * False only for a comment that isn't rif's selected one. rif's comment rows hold a nav row
     * (DONE / HIDE / PREV / NEXT, R.id.comment_nav) that CommentBinder shows only in the selected
     * comment; the post body (and any text outside a comment row) has none and counts as selected.
     * Looks only within [tv]'s list row: the RecyclerView itself would find another row's nav.
     */
    private static boolean inSelectedComment(TextView tv) {
        if (navId == -1) {
            navId = tv.getResources().getIdentifier("comment_nav", "id", tv.getContext().getPackageName());
        }
        if (navId == 0) return true;
        View v = tv;
        for (int depth = 0; depth < 10; depth++) {
            ViewParent p = v.getParent();
            if (!(p instanceof View) || isRecycler(p)) break;
            v = (View) p;
        }
        View nav = v.findViewById(navId);
        return nav == null || nav.getVisibility() == View.VISIBLE;
    }

    private static boolean isRecycler(Object o) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            if ("androidx.recyclerview.widget.RecyclerView".equals(c.getName())) return true;
        }
        return false;
    }

    // The TextView each span was last set into (InlineImages.attach), which decides its gap.
    private static final WeakHashMap<InlineImages.FitImageSpan, WeakReference<TextView>> BOUND = new WeakHashMap<>();

    /** [tv]'s text was just set (or changed): its spans' gaps follow it from now on. */
    static void bound(TextView tv) {
        CharSequence text = tv.getText();
        if (!(text instanceof Spanned) || InlineImages.isHeightLimited(tv)) return;
        Spanned sp = (Spanned) text;
        WeakReference<TextView> ref = new WeakReference<>(tv);
        for (InlineImages.FitImageSpan span : sp.getSpans(0, sp.length(), InlineImages.FitImageSpan.class)) {
            BOUND.put(span, ref);
        }
    }

    /**
     * {@link #update} after the current bind: rif sets a comment's text first and its nav row
     * (selected or not) afterwards, so the first update can see the old selection.
     */
    static void updateLater(TextView tv) {
        if (!Settings.inlineMediaHideButton() || !Settings.hideButtonSelectedOnly()) return;
        WeakReference<TextView> ref = new WeakReference<>(tv);
        InlineImages.MAIN.post(() -> {
            TextView t = ref.get();
            if (t != null) update(t);
        });
    }

    /**
     * Gives [tv]'s media the gap above it that its button needs (none without one), re-flowing the
     * text if any changed: true if it did (the spans are drawn again, and buttons follow). Feed
     * previews never change it (a span there may be the comments page's too).
     */
    private static boolean fitGaps(TextView tv, Spannable sp) {
        if (InlineImages.isHeightLimited(tv)) return false;
        int gap = dp(BUTTON_DP) / 2;
        boolean changed = false;
        for (InlineImages.FitImageSpan span : sp.getSpans(0, sp.length(), InlineImages.FitImageSpan.class)) {
            // The gap is the span's, so only the TextView it was last set into decides it: when rif
            // re-binds a comment (selected or not) into a new row, the old row stays attached while
            // it animates out, with the old selection.
            WeakReference<TextView> last = BOUND.get(span);
            TextView owner = last == null ? null : last.get();
            if (owner != null && owner != tv && owner.isAttachedToWindow()) continue;
            int want = wantsButton(tv, span) ? gap : 0;
            if (span.gapTop == want) continue;
            span.gapTop = want;
            changed = true;
            // A span change makes the TextView re-flow that range.
            sp.setSpan(span, sp.getSpanStart(span), sp.getSpanEnd(span), sp.getSpanFlags(span));
        }
        if (changed) {
            tv.requestLayout();
            // Re-records every block of selectable text (see InlineImages.fill).
            tv.setShadowLayer(tv.getShadowRadius(), tv.getShadowDx(), tv.getShadowDy(), tv.getShadowColor());
            tv.invalidate();
        }
        return changed;
    }

    // ---- the buttons of one TextView -------------------------------------------------------

    private static final class Button {
        final InlineImages.FitImageSpan span;
        final float cx, cy; // centre, in the TextView's coordinates
        Drawable drawable;

        Button(InlineImages.FitImageSpan span, float cx, float cy) {
            this.span = span;
            this.cx = cx;
            this.cy = cy;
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

    /** Main thread: puts [tv]'s hide buttons where its media is now (none if none qualifies). */
    static void update(TextView tv) {
        try {
            Buttons old = BUTTONS.remove(tv);
            if (old != null) clear(old);
            CharSequence text = tv.getText();
            if (!(text instanceof Spanned) || !tv.isAttachedToWindow()) return;
            Spanned sp = (Spanned) text;
            if (sp instanceof Spannable && fitGaps(tv, (Spannable) sp)) return;
            if (!Settings.inlineMediaHideButton()) return;
            Buttons buttons = new Buttons();
            float ox = tv.getTotalPaddingLeft() - tv.getScrollX();
            float oy = tv.getTotalPaddingTop() - tv.getScrollY();
            for (InlineImages.FitImageSpan span : sp.getSpans(0, sp.length(), InlineImages.FitImageSpan.class)) {
                if (!showsButton(tv, span)) continue;
                buttons.list.add(new Button(span, ox + span.drawnX + span.width(), oy + span.drawnY));
            }
            if (buttons.list.isEmpty()) return;

            // The host: the nearest ancestor that holds every button whole.
            int half = dp(BUTTON_DP) / 2;
            float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            for (Button b : buttons.list) {
                minX = Math.min(minX, b.cx - half);
                minY = Math.min(minY, b.cy - half);
                maxX = Math.max(maxX, b.cx + half);
                maxY = Math.max(maxY, b.cy + half);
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
                Drawable d = newButtonDrawable(ctx);
                if (d == null) return;
                int l = Math.round(b.cx + offset[0]) - half, t = Math.round(b.cy + offset[1]) - half;
                d.setBounds(l, t, l + 2 * half, t + 2 * half);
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
            delegate(host, tv);
            BUTTONS.put(tv, buttons);
        } catch (Throwable t) {
            Log.w(TAG, "hide button update failed", t);
        }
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

    // ---- taps on a button -------------------------------------------------------------------

    // The button a touch went down on, per view that got the touch (the TextView, a video's box, an ancestor).
    private static final WeakHashMap<View, InlineImages.FitImageSpan> GESTURES = new WeakHashMap<>();

    /** The span whose button's touch area holds the touch at screen [rawX], [rawY], or null. */
    private static InlineImages.FitImageSpan hit(TextView tv, float rawX, float rawY) {
        Buttons buttons = BUTTONS.get(tv);
        if (buttons == null) return null;
        int[] loc = new int[2];
        tv.getLocationOnScreen(loc);
        float x = rawX - loc[0], y = rawY - loc[1];
        float half = dp(TOUCH_DP) / 2f;
        for (Button b : buttons.list) {
            if (Math.abs(x - b.cx) <= half && Math.abs(y - b.cy) <= half) return b.span;
        }
        return null;
    }

    /**
     * A touch on the TextView itself (InlineImages' touch listener, which never consumes): true while
     * it is a tap on a hide button; on the lift that completes one, the media is hidden and the caller
     * turns the lift into a cancel.
     */
    static boolean textTouch(TextView tv, MotionEvent ev) {
        return track(tv, tv, ev);
    }

    /** The touch on [v] was cancelled (or became a long press). */
    static void textCancel(View v) {
        GESTURES.remove(v);
    }

    /**
     * A touch on a view other than the TextView that may cover part of [tv]'s buttons (a video's box,
     * an ancestor's TouchDelegate): true = it's ours, consume it.
     */
    static boolean hostTouch(View host, MotionEvent ev, TextView tv) {
        try {
            return track(host, tv, ev);
        } catch (Throwable t) {
            Log.w(TAG, "hide button touch failed", t);
            return false;
        }
    }

    private static boolean track(View owner, TextView tv, MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                InlineImages.FitImageSpan span = hit(tv, ev.getRawX(), ev.getRawY());
                if (span == null) {
                    GESTURES.remove(owner);
                    return false;
                }
                GESTURES.put(owner, span);
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                return GESTURES.containsKey(owner);
            case MotionEvent.ACTION_UP: {
                InlineImages.FitImageSpan span = GESTURES.remove(owner);
                if (span == null) return false;
                if (hit(tv, ev.getRawX(), ev.getRawY()) == span) {
                    // After this touch is dispatched: hiding changes the text under it.
                    tv.post(() -> hide(tv, span));
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                return GESTURES.remove(owner) != null;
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
            return tv != null && hostTouch(owner, event, tv);
        }
    }

    private static void delegate(ViewGroup g, TextView tv) {
        TouchDelegate current = g.getTouchDelegate();
        if (current instanceof HideDelegate && ((HideDelegate) current).textView.get() == tv) return;
        // Never replace someone else's.
        if (current == null || current instanceof HideDelegate) g.setTouchDelegate(new HideDelegate(g, tv));
    }

    // ---- hide and show ----------------------------------------------------------------------

    /** Takes [span]'s media out of its body and every TextView showing it; its link shows instead. */
    static void hide(TextView tv, InlineImages.FitImageSpan span) {
        try {
            InlineImages.Placement pl = span.placement;
            if (pl == null) return;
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

    /** rif's post-body collapse button: its box drawable with the up arrow, tinted like rif's. */
    private static Drawable newButtonDrawable(Context ctx) {
        Drawable background = themeDrawable(ctx, "collapseSelftextButtonBackground", "collapse_selftext_button_background_dark");
        Drawable icon = themeDrawable(ctx, "collapseSelftextButtonDrawable", "ic_expand_less_white_18dp");
        if (background == null && icon == null) return null;
        if (icon != null) {
            icon = icon.mutate();
            Integer tint = themeColor(ctx, "selftextStrokeColor");
            if (tint != null) icon.setTint(tint);
        }
        return new ButtonDrawable(background, icon);
    }

    private static Drawable themeDrawable(Context ctx, String attr, String fallback) {
        try {
            Resources res = ctx.getResources();
            int id = res.getIdentifier(attr, "attr", ctx.getPackageName());
            if (id != 0) {
                TypedArray a = ctx.obtainStyledAttributes(new int[]{id});
                try {
                    Drawable d = a.getDrawable(0);
                    if (d != null) return d;
                } finally {
                    a.recycle();
                }
            }
            int drawable = res.getIdentifier(fallback, "drawable", ctx.getPackageName());
            return drawable == 0 ? null : ctx.getDrawable(drawable);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Integer themeColor(Context ctx, String attr) {
        try {
            int id = ctx.getResources().getIdentifier(attr, "attr", ctx.getPackageName());
            if (id == 0) return null;
            TypedArray a = ctx.obtainStyledAttributes(new int[]{id});
            try {
                return a.hasValue(0) ? a.getColor(0, 0) : null;
            } finally {
                a.recycle();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static final class ButtonDrawable extends Drawable {
        private final Drawable background;
        private final Drawable icon;

        ButtonDrawable(Drawable background, Drawable icon) {
            this.background = background;
            this.icon = icon;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (background != null) {
                background.setBounds(b);
                background.draw(canvas);
            }
            if (icon != null) {
                icon.setBounds(b);
                icon.draw(canvas);
            }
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
