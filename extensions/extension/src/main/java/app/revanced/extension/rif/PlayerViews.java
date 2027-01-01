package app.revanced.extension.rif;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.View;

/** The views of the new player controls (I-73): round buttons and the time pill. */
final class PlayerViews {

    private PlayerViews() {}

    /** Behind everything drawn on inline media: buttons, album arrows and counter, time. Black at 50 %. */
    static final int BACKGROUND = 0x80000000;
    // Lighter than that on any picture.
    private static final int BACKGROUND_PRESSED = 0xCC808080;

    /** A white icon on a dark circle; [iconScale] is the icon's share of the button's size. */
    static final class RoundButton extends View {
        private final Paint circle = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float iconScale;
        private Drawable icon;

        RoundButton(Context ctx, float iconScale) {
            super(ctx);
            this.iconScale = iconScale;
            setClickable(true);
            setFocusable(true);
        }

        void setIcon(Drawable drawable, CharSequence description) {
            if (drawable != icon) {
                icon = drawable;
                invalidate();
            }
            if (description != null && !description.toString().contentEquals(
                    getContentDescription() == null ? "" : getContentDescription())) {
                setContentDescription(description);
            }
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return "android.widget.Button";
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            drawButton(canvas, cx, cy, Math.min(cx, cy), circle, isPressed(), icon, iconScale);
        }
    }

    /** A button of radius [r] around [cx], [cy]; also for the buttons on images (MediaToggle). */
    static void drawButton(Canvas canvas, float cx, float cy, float r, Paint circle, boolean pressed,
                           Drawable icon, float iconScale) {
        circle.setColor(pressed ? BACKGROUND_PRESSED : BACKGROUND);
        canvas.drawCircle(cx, cy, r, circle);
        if (icon == null) return;
        int half = Math.round(r * iconScale);
        int x = Math.round(cx), y = Math.round(cy);
        icon.setBounds(x - half, y - half, x + half, y + half);
        icon.draw(canvas);
    }

    /** "0:14 / 0:42" on a dark pill. */
    static final class TimePill extends View {
        private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private String shown = "";

        TimePill(Context ctx) {
            super(ctx);
            pill.setColor(BACKGROUND);
            text.setColor(0xFFFFFFFF);
            // Capped so a large font size doesn't outgrow the pill.
            float density = ctx.getResources().getDisplayMetrics().density;
            text.setTextSize(Math.min(16 * density, TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 12, ctx.getResources().getDisplayMetrics())));
            text.setTextAlign(Paint.Align.CENTER);
        }

        /** The pill's width for [value]. */
        int widthFor(String value) {
            return (int) Math.ceil(text.measureText(value))
                    + Math.round(16 * Resources.getSystem().getDisplayMetrics().density);
        }

        void setText(String value) {
            if (value.equals(shown)) return;
            shown = value;
            setContentDescription(value);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            bounds.set(0, 0, getWidth(), getHeight());
            canvas.drawRoundRect(bounds, getHeight() / 2f, getHeight() / 2f, pill);
            canvas.drawText(shown, getWidth() / 2f, getHeight() / 2f - (text.ascent() + text.descent()) / 2, text);
        }
    }

    /** The "replay" arrow (rif has none): a circle with an arrow head, in a 24 x 24 box. */
    static final class ReplayIcon extends Drawable {
        private final Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        ReplayIcon() {
            white.setColor(0xFFFFFFFF);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            path.reset();
            path.moveTo(12, 5);
            path.lineTo(12, 1);
            path.lineTo(7, 6);
            path.lineTo(12, 11);
            path.lineTo(12, 7);
            path.cubicTo(15.31f, 7, 18, 9.69f, 18, 13);
            path.cubicTo(18, 16.31f, 15.31f, 19, 12, 19);
            path.cubicTo(8.69f, 19, 6, 16.31f, 6, 13);
            path.lineTo(4, 13);
            path.cubicTo(4, 17.42f, 7.58f, 21, 12, 21);
            path.cubicTo(16.42f, 21, 20, 17.42f, 20, 13);
            path.cubicTo(20, 8.58f, 16.42f, 5, 12, 5);
            path.close();
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(b.width() / 24f, b.height() / 24f);
            canvas.drawPath(path, white);
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            white.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            white.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
