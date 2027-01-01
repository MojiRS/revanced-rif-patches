package app.revanced.extension.rif;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Looper;
import android.text.Editable;
import android.text.Html;
import android.text.Layout;
import android.text.Selection;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.ClickableSpan;
import android.text.style.ImageSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StyleSpan;
import android.text.style.URLSpan;
import android.util.Log;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.OverScroller;
import android.widget.TextView;

import org.xml.sax.XMLReader;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Markdown tables drawn inline. rif shows a table as its cells' text with a "[View formatted
 * table]" link to a popup; this replaces that link and text with one {@link TableSpan} that
 * draws the table (borders, header, alignment, wrapped cells, tappable links). A tap on the
 * table, off its links, opens rif's popup as the link did.
 *
 * <p>{@link #embed} runs on rif's background render thread, before {@link InlineImages#embed}
 * (which therefore never sees the table's links). The pure parts are in {@link TableModel}.
 */
public final class InlineTables {
    private InlineTables() {}

    private static final String TAG = "RifInlineTables";
    private static final String POPOUT_SPAN = "com.andrewshu.android.reddit.comments.spans.TablePopoutSpan";
    private static final String SPOILER_TAG = "spoilerx";
    /** Width of the fade at the right edge of a table that runs off it. */
    private static final float FADE_DP = 24f;
    /** Scroll positions of the last 128 scrolled tables, by body and table number (see embedOne). */
    private static final Map<String, Integer> SAVED_SCROLL = Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, Integer>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                    return size() > 128;
                }
            });

    // ---- background: embed ----------------------------------------------------

    /**
     * Replaces each "[View formatted table]" link and its flattened cells in [body] with an
     * inline table. [callback] is the Thing being rendered (its raw HTML gives the table's
     * cells). A table whose flattened text isn't found as expected is left alone.
     */
    public static void embed(Object callback, SpannableStringBuilder body) {
        try {
            if (callback == null || body == null || body.length() == 0) return;
            if (!Settings.inlineTables()) return;
            if (Looper.myLooper() == Looper.getMainLooper()) return;

            List<URLSpan> popouts = new ArrayList<>();
            for (URLSpan s : body.getSpans(0, body.length(), URLSpan.class)) {
                if (s.getClass().getName().equals(POPOUT_SPAN)) popouts.add(s);
            }
            if (popouts.isEmpty()) return;

            Object[] raw = rawBody(callback);
            if (raw == null) return;
            final String html = (String) raw[0];
            final boolean escaped = (Boolean) raw[1];
            // Last table first, so a replacement doesn't shift the ranges still to do.
            Collections.sort(popouts, (a, b) -> Integer.compare(body.getSpanStart(b), body.getSpanStart(a)));
            for (URLSpan popout : popouts) {
                try {
                    embedOne(body, popout, html, escaped);
                } catch (Throwable t) {
                    Log.w(TAG, "table left as it was", t);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "inline tables failed", t);
        }
    }

    private static void embedOne(SpannableStringBuilder body, URLSpan popout, String html, boolean escaped) {
        int start = body.getSpanStart(popout);
        int end = body.getSpanEnd(popout);
        int n = TableModel.popoutIndex(popout.getURL());
        if (start < 0 || n < 0) return;
        String cut = TableModel.cutTable(html, n, escaped);
        TableModel.Table table = cut == null ? null : TableModel.parse(cut);
        if (table == null) {
            Log.w(TAG, "table " + n + ": can't read it from the body HTML; left as it was");
            return;
        }
        List<List<CellData>> rows = new ArrayList<>();
        for (List<TableModel.Cell> row : table.rows) {
            List<CellData> out = new ArrayList<>();
            for (TableModel.Cell cell : row) out.add(buildCell(cell));
            rows.add(out);
        }
        int[] range = TableModel.flattenedRange(body, start, end, cellTexts(rows));
        if (range == null) {
            // "Fix broken markdown links" repaired the body (a ')' moved into a link, stray
            // placeholders gone, [label](u/name) cut to its label) before this ran, but the
            // cells come from the raw HTML: repair them the same way and look again.
            for (List<CellData> row : rows) {
                for (CellData data : row) BrokenLinks.repair(data.text);
            }
            range = TableModel.flattenedRange(body, start, end, cellTexts(rows));
        }
        if (range == null) {
            Log.w(TAG, "table " + n + ": the body's text doesn't match its cells; left as it was");
            return;
        }

        // Everything in the range goes: the link lines and the cells' spans. The cells' links
        // are kept to open on a tap.
        List<URLSpan> links = new ArrayList<>();
        Object[] inside = body.getSpans(range[0], range[1], Object.class);
        List<Object> sorted = new ArrayList<>(java.util.Arrays.asList(inside));
        Collections.sort(sorted, (a, b) -> Integer.compare(body.getSpanStart(a), body.getSpanStart(b)));
        for (Object o : sorted) {
            if (body.getSpanStart(o) < range[0] || body.getSpanEnd(o) > range[1]) continue; // reaches outside
            if (o instanceof URLSpan && o != popout) links.add((URLSpan) o);
            body.removeSpan(o);
        }
        // Keyed by the body's HTML and the table's number: rif renders a post's body again when its
        // row is re-bound after scrolling far away, and the new span picks the position back up.
        TableSpan span = new TableSpan(rows, table.columns, links, html.hashCode() + ":" + html.length() + "#" + n);
        body.replace(range[0], range[1], "\uFFFC");
        body.setSpan(span, range[0], range[0] + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        // Top priority so rif's movement method (which takes the first ClickableSpan under the
        // tap) picks this one.
        body.setSpan(new TableClickSpan(span, popout), range[0], range[0] + 1,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE | Spanned.SPAN_PRIORITY);
    }

    /** The cells' plain texts, row by row. */
    private static List<String> cellTexts(List<List<CellData>> rows) {
        List<String> texts = new ArrayList<>();
        for (List<CellData> row : rows) {
            for (CellData data : row) texts.add(data.text.toString());
        }
        return texts;
    }

    /**
     * Stub the patch rewrites to return the callback's raw body HTML (rif's
     * {@code BodyRenderTask.Callback} String getter, named per build). Never called unpatched.
     */
    public static String bodyHtml(Object callback) {
        return null;
    }

    /** Stub the patch rewrites: whether that HTML is itself HTML-escaped (the callback's boolean getter). */
    public static boolean bodyEscaped(Object callback) {
        return false;
    }

    /** The body's HTML and whether it's escaped, or null if there's no HTML. */
    private static Object[] rawBody(Object callback) {
        try {
            String html = bodyHtml(callback);
            if (html == null) return null;
            return new Object[]{html, bodyEscaped(callback)};
        } catch (Throwable t) {
            Log.w(TAG, "can't read the body HTML", t);
            return null;
        }
    }

    // ---- cells ------------------------------------------------------------------

    /** A cell: its styled text (links, bold, ...), header flag and alignment. */
    static final class CellData {
        final SpannableStringBuilder text;
        final int align;

        CellData(SpannableStringBuilder text, int align) {
            this.text = text;
            this.align = align;
        }
    }

    /** Hides its text behind a block of the text colour (a Reddit spoiler); the popup shows it. */
    private static final class SpoilerSpan extends CharacterStyle {
        @Override
        public void updateDrawState(TextPaint ds) {
            ds.bgColor = ds.getColor();
        }
    }

    private static final class Mark {}

    private static final Html.TagHandler SPOILERS = new Html.TagHandler() {
        @Override
        public void handleTag(boolean opening, String tag, Editable out, XMLReader reader) {
            if (!SPOILER_TAG.equalsIgnoreCase(tag)) return;
            int len = out.length();
            if (opening) {
                out.setSpan(new Mark(), len, len, Spanned.SPAN_MARK_MARK);
                return;
            }
            Mark[] marks = out.getSpans(0, len, Mark.class);
            if (marks.length == 0) return;
            Mark mark = marks[marks.length - 1];
            int from = out.getSpanStart(mark);
            out.removeSpan(mark);
            if (from >= 0 && from < len) out.setSpan(new SpoilerSpan(), from, len, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    };

    private static CellData buildCell(TableModel.Cell cell) {
        // Html.fromHtml knows <tt> (monospace) but not <code>, and <s> but not <del>.
        String html = cell.html.replace("<del>", "<s>").replace("</del>", "</s>")
                .replace("<code>", "<tt>").replace("</code>", "</tt>");
        if (html.contains("md-spoiler-text")) {
            html = html.replaceAll("(?i)<span[^>]*md-spoiler-text[^>]*>", "<" + SPOILER_TAG + ">")
                    .replaceAll("(?i)</span>", "</" + SPOILER_TAG + ">");
        }
        Spanned parsed = fromHtml(html);
        SpannableStringBuilder text = new SpannableStringBuilder(parsed);
        // No pictures in cells: Html would draw its broken-image icon.
        for (ImageSpan img : text.getSpans(0, text.length(), ImageSpan.class)) text.removeSpan(img);
        if (cell.header && text.length() > 0) {
            text.setSpan(new StyleSpan(Typeface.BOLD), 0, text.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        }
        return new CellData(text, cell.align);
    }

    private static Spanned fromHtml(String html) {
        if (Build.VERSION.SDK_INT >= 24) return fromHtmlN(html);
        return Html.fromHtml(html, null, SPOILERS);
    }

    @android.annotation.TargetApi(24)
    private static Spanned fromHtmlN(String html) {
        return Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY, null, SPOILERS);
    }

    // ---- main thread: attach, fit, taps -------------------------------------------

    /** True if [text] holds an inline table. */
    static boolean has(Spanned text) {
        return text.getSpans(0, text.length(), TableSpan.class).length > 0;
    }

    /**
     * Gives [text]'s tables [avail] px, less their indent, to lay out in; true if any changed size (their range is
     * re-set, so the TextView re-flows it).
     */
    static boolean fit(TextView tv, Spannable text, int avail) {
        boolean changed = false;
        // A body inside rif's body frame can scroll its tables sideways; any other TextView showing
        // the same (shared) spans, such as a feed card's preview, can't, so it gets the shrink layout.
        boolean marked = false;
        if (isBodyFrame(tv.getParent()) && !scrollHost(text)) {
            text.setSpan(new ScrollHost(), 0, text.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
            marked = true;
        }
        for (TableSpan span : text.getSpans(0, text.length(), TableSpan.class)) {
            if (!span.setAvailable(InlineImages.indentedWidth(text, span, avail)) && !marked) continue;
            changed = true;
            text.setSpan(span, text.getSpanStart(span), text.getSpanEnd(span), text.getSpanFlags(span));
        }
        return changed;
    }

    /** Marks a text that is shown in a view whose tables can scroll sideways (a span, so it travels with the text). */
    private static final class ScrollHost {}

    private static final String BODY_FRAME = "TextSelectionDelayFrameLayout";

    private static boolean isBodyFrame(ViewParent parent) {
        return parent != null && parent.getClass().getName().endsWith(BODY_FRAME);
    }

    /** True if [text] is the text of a view that can scroll its tables. */
    private static boolean scrollHost(CharSequence text) {
        return text instanceof Spanned && ((Spanned) text).getSpans(0, text.length(), ScrollHost.class).length > 0;
    }

    /** Where the last touch on [tv] fell in [span]'s table (x, y from its top left), or null. */
    static float[] hit(TextView tv, TableSpan span) {
        float[] touch = InlineImages.lastTouch(tv);
        if (touch == null || !span.drawn) return null;
        float rx = touch[0] - tv.getTotalPaddingLeft() + tv.getScrollX() - span.drawX;
        float ry = touch[1] - tv.getTotalPaddingTop() + tv.getScrollY() - span.drawY;
        if (rx < 0 || ry < 0 || rx > span.drawW || ry > span.drawH) return null;
        return new float[]{rx, ry};
    }

    /** True if the last touch on [tv] landed on one of its inline tables. */
    static boolean onTable(TextView tv) {
        CharSequence text = tv.getText();
        if (!(text instanceof Spanned)) return false;
        for (TableSpan span : ((Spanned) text).getSpans(0, text.length(), TableSpan.class)) {
            if (hit(tv, span) != null) return true;
        }
        return false;
    }

    /**
     * The tap handler over a table: a link in a cell opens like a body link; anywhere else on
     * the table opens rif's popup (the original link's own click).
     */
    private static final class TableClickSpan extends ClickableSpan {
        private final TableSpan table;
        private final URLSpan popout;

        TableClickSpan(TableSpan table, URLSpan popout) {
            this.table = table;
            this.popout = popout;
        }

        @Override
        public void updateDrawState(TextPaint ds) {
            // No link styling: the table draws itself.
        }

        @Override
        public void onClick(View widget) {
            try {
                if (!(widget instanceof TextView)) return;
                TextView tv = (TextView) widget;
                // rif's movement method highlighted this span's range on touch-down; clear it,
                // as the image taps do.
                CharSequence text = tv.getText();
                if (text instanceof Spannable) Selection.removeSelection((Spannable) text);
                float[] at = hit(tv, table);
                // A tap on text next to the table that resolved to this span: not ours.
                if (at == null) return;
                tv.cancelPendingInputEvents(); // drop the queued comment-select click
                URLSpan link = table.linkAt(text, at[0] + table.scrollOffset(text), at[1]);
                (link != null ? link : popout).onClick(tv);
            } catch (Throwable t) {
                Log.w(TAG, "table tap failed", t);
            }
        }
    }

    // ---- sideways scrolling ---------------------------------------------------------

    /*
     * rif's body frame (TextSelectionDelayFrameLayout) holds a touch back from the body TextView
     * for a while and only watches for vertical movement, so a sideways drag never reaches the
     * TextView in time. frameTouch runs first in the frame's dispatchTouchEvent. It never consumes
     * the DOWN (a tap, a link, a long press and selection all work as before); once a drag on a
     * wide table is clearly sideways it cancels rif's gesture and takes the rest of the touch.
     */

    /** True while frameTouch sends the frame its own synthetic CANCEL (the hook must let that through). */
    private static boolean dispatching;
    /** The touch in progress that began on a scrollable table, if any. */
    private static Drag drag;
    /** The fling in progress, if any (one table at a time). */
    private static Fling fling;
    private static final WeakHashMap<TextView, Runnable> REPAINTS = new WeakHashMap<>();

    /** A touch that went down on a table that scrolls; [taken] once it's known to be a sideways drag. */
    private static final class Drag {
        final WeakReference<ViewGroup> frame;
        final TextView tv;
        final TableSpan span;
        final float downX;
        final float downY;
        final VelocityTracker tracker = VelocityTracker.obtain();
        boolean taken;
        int pointerId;
        float lastX;

        Drag(ViewGroup frame, TextView tv, TableSpan span, MotionEvent down) {
            this.frame = new WeakReference<>(frame);
            this.tv = tv;
            this.span = span;
            this.downX = down.getX();
            this.downY = down.getY();
            this.pointerId = down.getPointerId(0);
            this.lastX = downX;
        }
    }

    /** A scrollable table under a point, with the TextView that shows it. */
    private static final class Found {
        final TextView tv;
        final TableSpan span;

        Found(TextView tv, TableSpan span) {
            this.tv = tv;
            this.span = span;
        }
    }

    /**
     * Hook at the entry of rif's body frame's dispatchTouchEvent. True: the touch is ours (the
     * frame doesn't see it); false: rif's code runs as usual.
     */
    public static boolean frameTouch(ViewGroup frame, MotionEvent e) {
        try {
            if (dispatching || frame == null || e == null) return false;
            return handleTouch(frame, e);
        } catch (Throwable t) {
            Log.w(TAG, "table scroll failed", t);
            endDrag();
            return false;
        }
    }

    private static boolean handleTouch(ViewGroup frame, MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            endDrag();
            boolean on = Settings.inlineTables() && Settings.inlineTablesScroll();
            Found found = on ? findTable(frame, e.getX(), e.getY()) : null;
            Fling flinging = fling;
            stopFling(); // any touch stops a fling
            if (found == null) return false;
            InlineImages.clearLongPress(found.tv); // a stale flag from the last touch isn't this one's
            Drag d = new Drag(frame, found.tv, found.span, e);
            d.tracker.addMovement(e);
            drag = d;
            if (flinging != null && flinging.span == found.span) {
                // A touch on a table that's still flying: it stops the table and is ours.
                d.taken = true;
                disallowIntercept(frame);
                return true;
            }
            return false;
        }
        Drag d = drag;
        if (d == null || d.frame.get() != frame) return false;
        d.tracker.addMovement(e);
        if (d.taken) {
            takenTouch(d, e, action);
            return true;
        }
        switch (action) {
            case MotionEvent.ACTION_MOVE:
                int i = e.findPointerIndex(d.pointerId);
                if (i < 0) return false;
                float x = e.getX(i);
                int slop = ViewConfiguration.get(frame.getContext()).getScaledTouchSlop();
                if (!TableModel.horizontalDrag(x - d.downX, e.getY(i) - d.downY, slop)) return false;
                if (InlineImages.longPressed(d.tv) || userSelection(d.tv, d.span)) { // not for this touch
                    endDrag();
                    return false;
                }
                // Take over. rif's frame gets a CANCEL (it stops its timer and cancels the TextView's
                // touch; it also lets the list intercept again, hence the disallow after it).
                MotionEvent cancel = MotionEvent.obtain(e);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                dispatching = true;
                try {
                    frame.dispatchTouchEvent(cancel);
                } finally {
                    dispatching = false;
                    cancel.recycle();
                }
                CharSequence text = d.tv.getText();
                if (text instanceof Spannable) Selection.removeSelection((Spannable) text);
                disallowIntercept(frame);
                d.taken = true;
                d.lastX = x;
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN: // two fingers: not a table drag
                endDrag();
                return false;
            default:
                return false;
        }
    }

    /** The rest of a touch we took: scroll with it, fling when it lifts. Everything is consumed. */
    private static void takenTouch(Drag d, MotionEvent e, int action) {
        switch (action) {
            case MotionEvent.ACTION_MOVE: {
                int i = e.findPointerIndex(d.pointerId);
                if (i < 0) return;
                float x = e.getX(i);
                d.span.scrollTo(d.span.scrollOffset() + Math.round(d.lastX - x));
                d.lastX = x;
                requestRepaint(d.tv);
                break;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                if (e.getPointerId(e.getActionIndex()) != d.pointerId) break;
                int to = e.getActionIndex() == 0 ? 1 : 0; // carry on with another finger
                d.pointerId = e.getPointerId(to);
                d.lastX = e.getX(to);
                break;
            }
            case MotionEvent.ACTION_UP: {
                ViewConfiguration vc = ViewConfiguration.get(d.tv.getContext());
                d.tracker.computeCurrentVelocity(1000, vc.getScaledMaximumFlingVelocity());
                float vx = d.tracker.getXVelocity(d.pointerId);
                TextView tv = d.tv;
                TableSpan span = d.span;
                endDrag();
                if (Math.abs(vx) >= vc.getScaledMinimumFlingVelocity() && span.maxScroll() > 0) {
                    startFling(tv, span, -vx);
                }
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                endDrag();
                break;
            default:
                break;
        }
    }

    private static void endDrag() {
        Drag d = drag;
        drag = null;
        if (d != null) d.tracker.recycle();
    }

    private static void disallowIntercept(ViewGroup frame) {
        ViewParent parent = frame.getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
    }

    /**
     * True if the TextView has a selection that isn't just the highlight rif's link movement
     * method puts on the table's own range at touch-down.
     */
    private static boolean userSelection(TextView tv, TableSpan span) {
        int s = tv.getSelectionStart();
        int e = tv.getSelectionEnd();
        if (s < 0 || e < 0 || s == e) return false;
        CharSequence text = tv.getText();
        return !(text instanceof Spanned && s == ((Spanned) text).getSpanStart(span)
                && e == ((Spanned) text).getSpanEnd(span));
    }

    /**
     * The table under ([x], [y]) in [frame]'s space that has something to scroll, found from the
     * body TextView's layout (not from where the span was last drawn: the span is shared with
     * other TextViews, such as the feed preview).
     */
    private static Found findTable(ViewGroup frame, float x, float y) {
        for (int i = 0; i < frame.getChildCount(); i++) {
            View child = frame.getChildAt(i);
            if (!(child instanceof TextView)) continue;
            TextView tv = (TextView) child;
            Layout layout = tv.getLayout();
            CharSequence text = tv.getText();
            if (layout == null || !(text instanceof Spanned)) continue;
            Spanned spanned = (Spanned) text;
            float lx = x - tv.getLeft() + tv.getScrollX() - tv.getTotalPaddingLeft();
            float ly = y - tv.getTop() + tv.getScrollY() - tv.getTotalPaddingTop();
            for (TableSpan span : spanned.getSpans(0, text.length(), TableSpan.class)) {
                if (span.maxScroll() <= 0) continue;
                int start = spanned.getSpanStart(span);
                if (start < 0 || start >= layout.getText().length()) continue;
                int line = layout.getLineForOffset(start);
                float left = layout.getPrimaryHorizontal(start);
                float baseline = layout.getLineBaseline(line);
                if (lx >= left && lx <= left + span.visibleWidth()
                        && ly >= baseline - span.boxHeight() && ly <= baseline) {
                    return new Found(tv, span);
                }
            }
        }
        return null;
    }

    /**
     * Redraws [tv] after its table moved, at most once a frame. A span change would re-lay out the
     * text, and invalidate() alone doesn't re-record the selectable body's cached display lists;
     * re-setting its own shadow values dirties them all without a layout pass.
     */
    private static void requestRepaint(TextView tv) {
        if (REPAINTS.containsKey(tv)) return;
        Runnable r = () -> {
            REPAINTS.remove(tv);
            repaint(tv);
        };
        REPAINTS.put(tv, r);
        tv.postOnAnimation(r);
    }

    private static void repaint(TextView tv) {
        try {
            tv.setShadowLayer(tv.getShadowRadius(), tv.getShadowDx(), tv.getShadowDy(), tv.getShadowColor());
        } catch (Throwable t) {
            Log.w(TAG, "table repaint failed", t);
        }
    }

    private static void startFling(TextView tv, TableSpan span, float velocity) {
        Fling f = new Fling(tv, span, velocity);
        fling = f;
        tv.postOnAnimation(f);
    }

    private static void stopFling() {
        fling = null;
    }

    /** A table coasting after a lift, until it stops, hits an end, or the touch/view/span goes away. */
    private static final class Fling implements Runnable {
        final WeakReference<TextView> view;
        final TableSpan span;
        final OverScroller scroller;

        Fling(TextView tv, TableSpan span, float velocity) {
            this.view = new WeakReference<>(tv);
            this.span = span;
            this.scroller = new OverScroller(tv.getContext());
            int at = span.scrollOffset();
            scroller.fling(at, 0, Math.round(velocity), 0, 0, span.maxScroll(), 0, 0);
        }

        @Override
        public void run() {
            try {
                TextView tv = view.get();
                if (fling != this) return; // a touch (or another fling) took over
                if (tv == null || !tv.isAttachedToWindow() || !holds(tv, span)) {
                    stopFling();
                    return;
                }
                boolean more = scroller.computeScrollOffset();
                span.scrollTo(scroller.getCurrX());
                repaint(tv);
                if (more) tv.postOnAnimation(this);
                else stopFling();
            } catch (Throwable t) {
                Log.w(TAG, "table fling failed", t);
                stopFling();
            }
        }
    }

    private static boolean holds(TextView tv, TableSpan span) {
        CharSequence text = tv.getText();
        return text instanceof Spanned && ((Spanned) text).getSpanStart(span) >= 0;
    }

    // ---- the table span ----------------------------------------------------------

    /**
     * Draws a table in place of one character. Sized for [avail] px (set by {@link #fit}); its
     * cells are laid out lazily, on the main thread, for the text paint it's measured with.
     */
    static final class TableSpan extends ReplacementSpan {
        private final List<List<CellData>> rows;
        private final int columns;
        // The cell's link (as rif's body renders it) for each link span in the cell texts.
        private final Map<URLSpan, URLSpan> linkOf = new IdentityHashMap<>();

        private final String key;
        private int avail;
        // The table laid out for the views that scroll it (the body) and for those that can't (the
        // feed preview): the span is shared, so both are kept. The latter is also the layout when
        // the setting is off.
        private volatile Built scrollBuilt;
        private volatile Built shrinkBuilt;
        // How far a wide table is scrolled sideways (px). Lives with the span, which rif's cached
        // body shares between its TextViews, so it survives the comment scrolling off and back.
        private volatile int scrollX;
        private int builtAvail;
        private float builtSize;
        private int builtColor;
        private int builtLink;
        private Typeface builtFace;
        // Where it was last drawn, in the TextView's text coordinates (for tap hit-testing).
        volatile boolean drawn;
        volatile float drawX;
        volatile float drawY;
        volatile int drawW;
        volatile int drawH;

        TableSpan(List<List<CellData>> rows, int columns, List<URLSpan> bodyLinks, String key) {
            this.rows = rows;
            this.columns = columns;
            this.key = key;
            Integer saved = SAVED_SCROLL.get(key);
            if (saved != null) scrollX = saved;
            this.avail = defaultWidth();
            List<URLSpan> inCells = new ArrayList<>();
            for (List<CellData> row : rows) {
                for (CellData cell : row) {
                    URLSpan[] ls = cell.text.getSpans(0, cell.text.length(), URLSpan.class);
                    List<URLSpan> sorted = new ArrayList<>(java.util.Arrays.asList(ls));
                    Collections.sort(sorted, (a, b) -> Integer.compare(
                            cell.text.getSpanStart(a), cell.text.getSpanStart(b)));
                    inCells.addAll(sorted);
                }
            }
            if (inCells.size() == bodyLinks.size()) { // same links in the same order
                for (int i = 0; i < inCells.size(); i++) linkOf.put(inCells.get(i), bodyLinks.get(i));
            } else { // by URL, each body link once
                List<URLSpan> free = new ArrayList<>(bodyLinks);
                for (URLSpan c : inCells) {
                    for (URLSpan b : free) {
                        if (b.getURL() != null && c.getURL() != null && b.getURL().endsWith(c.getURL())) {
                            linkOf.put(c, b);
                            free.remove(b);
                            break;
                        }
                    }
                }
            }
        }

        /** Before its TextView is laid out: the screen less the usual margins, as inline images. */
        private static int defaultWidth() {
            float d = Resources.getSystem().getDisplayMetrics().density;
            return Math.max(100, Resources.getSystem().getDisplayMetrics().widthPixels - Math.round(24 * d));
        }

        synchronized boolean setAvailable(int px) {
            if (px <= 0 || px == avail) return false;
            avail = px;
            return true;
        }

        /** How far the table can scroll in a view that scrolls it (0: it fits, or wide tables don't scroll). */
        int maxScroll() {
            Built b = scrollBuilt;
            return b != null && b.scrolling ? Math.max(0, b.width - b.visible) : 0;
        }

        /** The current scroll position, kept within 0..maxScroll(). */
        int scrollOffset() {
            return Math.min(scrollX, maxScroll());
        }

        /** The scroll position as drawn in the view showing [text]: 0 where the table doesn't scroll. */
        int scrollOffset(CharSequence text) {
            return useScroll(text) ? scrollOffset() : 0;
        }

        /** True if the view showing [text] lays its tables out for scrolling. */
        private static boolean useScroll(CharSequence text) {
            return Settings.inlineTablesScroll() && scrollHost(text);
        }

        void scrollTo(int x) {
            scrollX = Math.max(0, Math.min(x, maxScroll()));
            SAVED_SCROLL.put(key, scrollX);
        }

        /** Height and visible width of the table in a view that scrolls it, as last built (0 before). */
        int boxHeight() {
            Built b = scrollBuilt;
            return b == null ? 0 : b.height;
        }

        int visibleWidth() {
            Built b = scrollBuilt;
            return b == null ? 0 : b.visible;
        }

        /** The body link under (x, y) of the table as laid out for the view showing [text], or null. */
        synchronized URLSpan linkAt(CharSequence host, float x, float y) {
            Built b = useScroll(host) ? scrollBuilt : shrinkBuilt;
            if (b == null) return null;
            int r = indexOf(b.rowY, y);
            int c = indexOf(b.colX, x);
            if (r < 0 || c < 0 || r >= b.layouts.length || c >= b.layouts[r].length) return null;
            StaticLayout layout = b.layouts[r][c];
            float lx = x - (b.colX[c] + b.bw + b.padX);
            float ly = y - (b.rowY[r] + b.bw + b.padY);
            if (ly < 0 || ly > layout.getHeight()) return null;
            int line = layout.getLineForVertical((int) ly);
            if (lx < layout.getLineLeft(line) || lx > layout.getLineRight(line)) return null;
            int off = layout.getOffsetForHorizontal(line, lx);
            if (lx < layout.getPrimaryHorizontal(off) && off > 0) off--; // the character left of that edge
            Spanned text = (Spanned) layout.getText();
            for (URLSpan s : text.getSpans(off, off + 1, URLSpan.class)) {
                if (text.getSpanStart(s) <= off && off < text.getSpanEnd(s)) return linkOf.get(s);
            }
            return null;
        }

        /** Index i with edges[i] <= v < edges[i + 1], or -1. */
        private static int indexOf(int[] edges, float v) {
            for (int i = 0; i + 1 < edges.length; i++) if (v >= edges[i] && v < edges[i + 1]) return i;
            return -1;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            Built b = build(paint, text);
            if (fm != null) {
                // The table sits on the baseline and reaches up (like an inline image); the break
                // before it gives the gap above.
                float d = Resources.getSystem().getDisplayMetrics().density;
                fm.ascent = -b.height - Math.round(2 * d);
                fm.top = fm.ascent;
                fm.descent = 0;
                fm.bottom = 0;
            }
            return b.visible;
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y,
                         int bottom, Paint paint) {
            Built b = build(paint, text);
            float oy = y - b.height;
            drawX = x;
            drawY = oy;
            drawW = b.visible; // taps count on the visible part; cell positions stay the real ones
            drawH = b.height;
            drawn = true;
            boolean over = b.width > b.visible;
            if (over) {
                // Own layer, so the fade can erase to whatever the background is (light, dark, AMOLED).
                canvas.saveLayer(x, oy, x + b.visible, oy + b.height, null);
            } else {
                canvas.save();
            }
            canvas.translate(x, oy);
            if (over) canvas.clipRect(0, 0, b.visible, b.height);
            // Scrolled sideways (scrolling tables only): the content moves, the clip and fades stay.
            int sx = over && b.scrolling ? TableModel.clampScroll(scrollX, b.width, b.visible) : 0;
            int right = sx + b.visible; // the part of the table in view: sx..right
            canvas.translate(-sx, 0);
            float lineTo = b.scrolling ? Math.min(b.width, right) : b.width;
            for (int r = 0; r <= b.layouts.length; r++) {
                canvas.drawRect(sx, b.rowY[r], lineTo, b.rowY[r] + b.bw, b.border);
            }
            for (int c = 0; c <= columns; c++) {
                if (b.scrolling && (b.colX[c] + b.bw <= sx || b.colX[c] >= right)) continue;
                canvas.drawRect(b.colX[c], 0, b.colX[c] + b.bw, b.height, b.border);
            }
            for (int c = 0; c < columns; c++) {
                // Columns scrolled out of view aren't drawn at all.
                if (b.scrolling && (b.colX[c + 1] + b.bw <= sx || b.colX[c] >= right)) continue;
                for (int r = 0; r < b.layouts.length; r++) {
                    canvas.save();
                    canvas.translate(b.colX[c] + b.bw + b.padX, b.rowY[r] + b.bw + b.padY);
                    b.layouts[r][c].draw(canvas);
                    canvas.restore();
                }
            }
            canvas.translate(sx, 0);
            if (over) {
                float rightAlpha = 1f;
                float leftAlpha = 0f;
                if (b.scrolling) {
                    rightAlpha = TableModel.fadeRight(sx, b.width - b.visible, b.fade);
                    leftAlpha = TableModel.fadeLeft(sx, b.fade);
                }
                if (rightAlpha > 0f) {
                    b.fadeRight.setAlpha(Math.round(255 * rightAlpha));
                    canvas.drawRect(b.visible - b.fade, 0, b.visible, b.height, b.fadeRight);
                }
                if (leftAlpha > 0f) {
                    b.fadeLeft.setAlpha(Math.round(255 * leftAlpha));
                    canvas.drawRect(0, 0, b.fade, b.height, b.fadeLeft);
                }
            }
            canvas.restore();
        }

        /** An erasing gradient for the fade (opaque at [from], clear at [to]); its alpha is set per draw. */
        private static Paint fadePaint(float from, float to) {
            Paint p = new Paint();
            p.setShader(new LinearGradient(from, 0, to, 0, 0xFF000000, 0x00000000, Shader.TileMode.CLAMP));
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
            return p;
        }

        private static int linkColor(Paint paint) {
            if (paint instanceof TextPaint && ((TextPaint) paint).linkColor != 0) {
                return ((TextPaint) paint).linkColor;
            }
            return 0xFF66CCDD; // rif's dark theme link colour, as in its table popup
        }

        /** The laid-out table for [paint]'s text size, colours and the current width. */
        private synchronized Built build(Paint paint, CharSequence host) {
            float size = paint.getTextSize();
            int color = paint.getColor();
            int link = linkColor(paint);
            Typeface face = paint.getTypeface();
            // Scrolling layout only in a view that can scroll (the body), with the setting on.
            boolean scroll = useScroll(host);
            if (builtAvail != avail || builtSize != size || builtColor != color
                    || builtLink != link || builtFace != face) {
                scrollBuilt = null;
                shrinkBuilt = null;
                builtAvail = avail;
                builtSize = size;
                builtColor = color;
                builtLink = link;
                builtFace = face;
            }
            Built cached = scroll ? scrollBuilt : shrinkBuilt;
            if (cached != null) return cached;
            TextPaint tp = new TextPaint(paint);
            tp.linkColor = link;
            float d = Resources.getSystem().getDisplayMetrics().density;
            int bw = Math.max(1, Math.round(d));
            int padX = Math.round(5 * d);
            int padY = Math.round(3 * d);
            int[] natural = new int[columns];
            int[] whole = new int[columns]; // longest piece of a word between its break points
            int[] once = new int[columns]; // longest word broken at most once
            List<List<List<TableModel.WordPlan>>> plans = new ArrayList<>();
            for (List<CellData> row : rows) {
                List<List<TableModel.WordPlan>> rowPlans = new ArrayList<>();
                for (int c = 0; c < columns; c++) {
                    CharSequence t = row.get(c).text;
                    natural[c] = Math.max(natural[c], (int) Math.ceil(Layout.getDesiredWidth(t, 0, t.length(), tp)));
                    List<TableModel.WordPlan> words = wordPlans(t, tp);
                    for (TableModel.WordPlan p : words) {
                        whole[c] = Math.max(whole[c], p.whole);
                        once[c] = Math.max(once[c], p.minimum);
                    }
                    rowPlans.add(words);
                }
                plans.add(rowPlans);
            }
            for (int c = 0; c < columns; c++) {
                natural[c] += 2 * padX;
                whole[c] += 2 * padX;
                once[c] += 2 * padX;
            }
            int target = avail - (columns + 1) * bw;
            // Scrolling: columns keep their natural width (a huge cell is capped at the visible width,
            // never narrower than its longest word). Otherwise they shrink to fit (I-42, I-68).
            int[] widths = scroll ? TableModel.scrollWidths(natural, whole, avail - 2 * bw)
                    : TableModel.columnWidths(natural, whole, once, target);

            int[] colX = new int[columns + 1];
            for (int c = 0; c < columns; c++) colX[c + 1] = colX[c] + bw + widths[c];
            int width = colX[columns] + bw;
            StaticLayout[][] layouts = new StaticLayout[rows.size()][columns];
            int[] rowY = new int[rows.size() + 1];
            for (int r = 0; r < rows.size(); r++) {
                int h = 0;
                for (int c = 0; c < columns; c++) {
                    CellData cell = rows.get(r).get(c);
                    Layout.Alignment align = cell.align == TableModel.CENTER ? Layout.Alignment.ALIGN_CENTER
                            : cell.align == TableModel.RIGHT ? Layout.Alignment.ALIGN_OPPOSITE
                            : Layout.Alignment.ALIGN_NORMAL;
                    layouts[r][c] = layoutCell(cell.text, plans.get(r).get(c), tp,
                            Math.max(1, widths[c] - 2 * padX), align);
                    h = Math.max(h, layouts[r][c].getHeight());
                }
                rowY[r + 1] = rowY[r] + bw + h + 2 * padY;
            }
            Paint border = new Paint();
            border.setColor(Color.argb(0x66, Color.red(color), Color.green(color), Color.blue(color)));
            // Wider than the comment: report (and show) only the available width, so rif's own
            // layout isn't disturbed; the rest runs off the right edge, faded out.
            int visible = Math.min(width, avail);
            int fade = Math.round(Math.min(FADE_DP * d, visible));
            boolean over = width > visible;
            Built b = new Built(width, visible, rowY[rows.size()] + bw, colX, rowY, layouts, bw,
                    padX, padY, border, scroll, fade,
                    over ? fadePaint(visible, visible - fade) : null, over ? fadePaint(0, fade) : null);
            if (scroll) {
                scrollBuilt = b;
                scrollX = TableModel.clampScroll(scrollX, width, visible);
            } else {
                shrinkBuilt = b;
            }
            return b;
        }

        /**
         * A plan for each word of [t] (split on whitespace only): its widths and where it breaks
         * ({@link TableModel#planWord}). Measured with [tp] over the cell's own spans, so bold
         * and the like count.
         */
        private static List<TableModel.WordPlan> wordPlans(CharSequence t, TextPaint tp) {
            List<TableModel.WordPlan> out = new ArrayList<>();
            TableModel.Measure measure = new TableModel.Measure() {
                @Override
                public int width(int a, int b) {
                    return (int) Math.ceil(Layout.getDesiredWidth(t, a, b, tp));
                }

                @Override
                public int widthWithHyphen(int a, int b) {
                    // A copy of the text with the hyphen put in at b, as layoutCell does: inside a
                    // word it takes the style (bold, ...) of the text around it, so it measures the same.
                    // (The copy runs one character past b so a span reaching past it still covers b.)
                    SpannableStringBuilder s = new SpannableStringBuilder(t, a,
                            Math.min(t.length(), b + Character.charCount(Character.codePointAt(t, b))));
                    s.insert(b - a, String.valueOf(TableModel.HYPHEN));
                    return (int) Math.ceil(Layout.getDesiredWidth(s, 0, b - a + 1, tp));
                }
            };
            int i = 0;
            int n = t.length();
            while (i < n) {
                while (i < n && Character.isWhitespace(t.charAt(i))) i++;
                int from = i;
                while (i < n && !Character.isWhitespace(t.charAt(i))) i++;
                if (i == from) continue;
                out.add(TableModel.planWord(t, from, i, measure));
            }
            return out;
        }

        /**
         * One cell laid out [w] px wide. A word too wide for the column gets a zero-width space
         * at its chosen split point (into a copy of the text that keeps its spans, so links still
         * work), so it can always break there with each fragment fitting; where the split has no
         * punctuation before it, a hyphen goes in first. The platform's own break opportunities
         * (spaces, after hyphens) stay, and a greedy layout needs at most two lines for a word that
         * starts its own line. The hyphen is shown only if the layout does break there: it is tried,
         * checked, and the check repeated, as adding it can move the break.
         */
        private static StaticLayout layoutCell(SpannableStringBuilder text, List<TableModel.WordPlan> words,
                                               TextPaint tp, int w, Layout.Alignment align) {
            List<int[]> at = new ArrayList<>(); // {offset, hyphen point index or -1}
            int hyphenPoints = 0;
            for (TableModel.WordPlan p : words) {
                int b = TableModel.breakAt(p, w);
                if (b >= 0) at.add(new int[]{b, p.fallback ? hyphenPoints++ : -1});
            }
            if (at.isEmpty()) return new StaticLayout(text, tp, w, align, 1f, 0f, false);
            Collections.sort(at, (a, b) -> Integer.compare(a[0], b[0]));
            boolean[] hyphen = new boolean[hyphenPoints];
            StaticLayout layout = null;
            for (int attempt = 0; attempt < 4; attempt++) {
                SpannableStringBuilder s = new SpannableStringBuilder(text);
                int[] after = new int[hyphenPoints]; // where a line starts if it breaks at that point
                int shift = 0;
                for (int[] a : at) {
                    String ins = a[1] >= 0 && hyphen[a[1]]
                            ? "" + TableModel.HYPHEN + TableModel.ZWSP : "" + TableModel.ZWSP;
                    s.insert(a[0] + shift, ins);
                    shift += ins.length();
                    if (a[1] >= 0) after[a[1]] = a[0] + shift;
                }
                layout = new StaticLayout(s, tp, w, align, 1f, 0f, false);
                boolean changed = false;
                for (int i = 0; i < hyphenPoints; i++) {
                    boolean broke = false;
                    for (int line = 1; line < layout.getLineCount() && !broke; line++) {
                        broke = layout.getLineStart(line) == after[i];
                    }
                    if (broke != hyphen[i]) {
                        hyphen[i] = broke;
                        changed = true;
                    }
                }
                if (!changed) break;
            }
            return layout;
        }
    }

    /** A table laid out for one width and text style. Row i spans rowY[i]..rowY[i+1]. */
    private static final class Built {
        final int width; // the table's real width; may exceed the available width
        final int visible; // min(width, available): what's reported to the layout and shown
        final int height;
        final int[] colX;
        final int[] rowY;
        final StaticLayout[][] layouts;
        final int bw;
        final int padX;
        final int padY;
        final Paint border;
        final boolean scrolling; // wide tables scroll (else they only fade out at the right edge)
        final int fade; // width of the fades, px
        final Paint fadeRight; // erasing gradients, only for a table wider than it shows; alpha set per draw
        final Paint fadeLeft;

        Built(int width, int visible, int height, int[] colX, int[] rowY, StaticLayout[][] layouts, int bw,
              int padX, int padY, Paint border, boolean scrolling, int fade, Paint fadeRight, Paint fadeLeft) {
            this.scrolling = scrolling;
            this.fade = fade;
            this.fadeRight = fadeRight;
            this.fadeLeft = fadeLeft;
            this.width = width;
            this.visible = visible;
            this.height = height;
            this.colX = colX;
            this.rowY = rowY;
            this.layouts = layouts;
            this.bw = bw;
            this.padX = padX;
            this.padY = padY;
            this.border = border;
        }
    }
}
