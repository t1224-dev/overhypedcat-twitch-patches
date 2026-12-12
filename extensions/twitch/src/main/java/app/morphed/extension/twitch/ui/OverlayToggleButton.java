package app.morphed.extension.twitch.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Semi-transparent circular quick-toggle button rendered inside Twitch's player controls
 * (for Danmaku chat "弾" and Live transcription "字").
 *
 * <p>Clearly distinguishes ON (Twitch purple fill, bright border, crisp white label), OFF
 * (dark translucent fill, muted border &amp; label), DOWNLOADING (circular progress arc + %),
 * LOADING (purple ring over dark purple fill), and ERROR (crimson tint + red border).
 */
final class OverlayToggleButton extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final float density;
    private ToggleButtonState state;

    OverlayToggleButton(Context context, ToggleButtonState initial) {
        super(context);
        // Generated id (< 0x01000000) prevents ConstraintLayout transitions from throwing on id-less children
        // and will not be mistaken for an app resource id (0x7f......).
        setId(View.generateViewId());
        this.density = context.getResources().getDisplayMetrics().density;
        this.state = initial;

        fill.setStyle(Paint.Style.FILL);
        ring.setStyle(Paint.Style.STROKE);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        pressed.setStyle(Paint.Style.FILL);
        pressed.setColor(0x33FFFFFF);

        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(TwitchFonts.semiBold(context));

        setClickable(true);
        setFocusable(false);
        setContentDescription(initial.contentDescription);
    }

    void setState(ToggleButtonState next) {
        if (next == null || next.equals(this.state)) return;
        this.state = next;
        setContentDescription(next.contentDescription);
        invalidate();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float outerRadius = Math.min(w, h) / 2f;
        float strokeWidth;

        switch (state.visual) {
            case ON:
                fill.setColor(0xD99147FF); // translucent Twitch purple
                ring.setColor(0xD9FFFFFF);
                strokeWidth = 1.5f * density;
                text.setColor(0xFFFFFFFF);
                break;
            case DOWNLOADING:
                fill.setColor(0xB8000000);
                ring.setColor(0x4DFFFFFF);
                strokeWidth = 2.2f * density;
                arc.setColor(0xFFA970FF);
                arc.setStrokeWidth(strokeWidth);
                text.setColor(0xFFFFFFFF);
                break;
            case LOADING:
                fill.setColor(0xB83B1D6E);
                ring.setColor(0xFFA970FF);
                strokeWidth = 1.8f * density;
                text.setColor(0xE6FFFFFF);
                break;
            case ERROR:
                fill.setColor(0xCC7A1C1C);
                ring.setColor(0xFFFF6B6B);
                strokeWidth = 1.8f * density;
                text.setColor(0xFFFFFFFF);
                break;
            case OFF:
            default:
                fill.setColor(0x80000000);
                ring.setColor(0x59FFFFFF);
                strokeWidth = 1.2f * density;
                text.setColor(0x99FFFFFF);
                break;
        }

        float bgRadius = Math.max(1f, outerRadius - strokeWidth / 2f);
        canvas.drawCircle(cx, cy, bgRadius, fill);

        ring.setStrokeWidth(strokeWidth);
        canvas.drawCircle(cx, cy, bgRadius, ring);

        if (state.visual == ToggleButtonState.Visual.DOWNLOADING && state.progress > 0) {
            arcRect.set(cx - bgRadius, cy - bgRadius, cx + bgRadius, cy + bgRadius);
            float sweep = Math.min(360f, Math.max(12f, state.progress * 3.6f));
            canvas.drawArc(arcRect, -90f, sweep, false, arc);
        }

        if (isPressed()) {
            canvas.drawCircle(cx, cy, bgRadius, pressed);
        }

        String label = state.label;
        if (label != null && !label.isEmpty()) {
            float sizePx = label.length() >= 3
                    ? outerRadius * 0.54f
                    : label.length() == 2
                    ? outerRadius * 0.64f
                    : outerRadius * 0.86f;
            text.setTextSize(sizePx);
            Paint.FontMetrics fm = text.getFontMetrics();
            float baseline = cy - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(label, cx, baseline, text);
        }
    }
}
