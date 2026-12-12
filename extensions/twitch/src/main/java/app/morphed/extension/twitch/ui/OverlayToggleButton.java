package app.morphed.extension.twitch.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Semi-transparent circular quick-toggle button rendered inside Twitch's player controls
 * (for Danmaku chat and Live transcription, drawn as vector icons on a 24-unit grid).
 *
 * <p>Clearly distinguishes ON (Twitch purple fill, bright border, crisp white icon), OFF
 * (dark translucent fill, muted border &amp; icon), DOWNLOADING (circular progress arc + %),
 * LOADING (purple ring over dark purple fill), and ERROR (crimson tint + red border).
 */
final class OverlayToggleButton extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final RectF iconRect = new RectF();
    private final Path iconPath = new Path();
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

        icon.setStyle(Paint.Style.STROKE);
        icon.setStrokeCap(Paint.Cap.ROUND);
        icon.setStrokeJoin(Paint.Join.ROUND);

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
        int fgColor;

        switch (state.visual) {
            case ON:
                fill.setColor(0xD99147FF); // translucent Twitch purple
                ring.setColor(0xD9FFFFFF);
                strokeWidth = 1.5f * density;
                fgColor = 0xFFFFFFFF;
                break;
            case DOWNLOADING:
                fill.setColor(0xB8000000);
                ring.setColor(0x4DFFFFFF);
                strokeWidth = 2.2f * density;
                arc.setColor(0xFFA970FF);
                arc.setStrokeWidth(strokeWidth);
                fgColor = 0xFFFFFFFF;
                break;
            case LOADING:
                fill.setColor(0xB83B1D6E);
                ring.setColor(0xFFA970FF);
                strokeWidth = 1.8f * density;
                fgColor = 0xE6FFFFFF;
                break;
            case ERROR:
                fill.setColor(0xCC7A1C1C);
                ring.setColor(0xFFFF6B6B);
                strokeWidth = 1.8f * density;
                fgColor = 0xFFFFFFFF;
                break;
            case OFF:
            default:
                fill.setColor(0x80000000);
                ring.setColor(0x59FFFFFF);
                strokeWidth = 1.2f * density;
                fgColor = 0x99FFFFFF;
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

        if (state.visual == ToggleButtonState.Visual.DOWNLOADING && state.progress >= 0) {
            String pctText = state.progress + "%";
            float sizePx = pctText.length() >= 3
                    ? outerRadius * 0.54f
                    : outerRadius * 0.64f;
            text.setColor(fgColor);
            text.setTextSize(sizePx);
            Paint.FontMetrics fm = text.getFontMetrics();
            float baseline = cy - (fm.ascent + fm.descent) / 2f;
            canvas.drawText(pctText, cx, baseline, text);
            return;
        }

        if (state.icon != null) {
            float iconSize = outerRadius * 1.20f;
            float u = iconSize / 24f;
            float left = cx - iconSize / 2f;
            float top = cy - iconSize / 2f;
            icon.setColor(fgColor);
            icon.setStrokeWidth(Math.max(1.1f * density, 1.85f * u));
            if (state.icon == ToggleButtonState.Icon.DANMAKU) {
                drawDanmakuIcon(canvas, left, top, u);
            } else if (state.icon == ToggleButtonState.Icon.TRANSCRIPTION) {
                drawTranscriptionIcon(canvas, left, top, u);
            }
        }
    }

    private void drawDanmakuIcon(Canvas canvas, float left, float top, float u) {
        // Three staggered horizontal comment streams flowing right-to-left,
        // with a left-pointing chevron on the leading middle stream.
        iconPath.reset();
        iconPath.moveTo(left + 10.2f * u, top + 6.0f * u);
        iconPath.lineTo(left + 20.6f * u, top + 6.0f * u);

        iconPath.moveTo(left + 4.0f * u, top + 12.0f * u);
        iconPath.lineTo(left + 17.8f * u, top + 12.0f * u);

        iconPath.moveTo(left + 7.2f * u, top + 9.0f * u);
        iconPath.lineTo(left + 4.0f * u, top + 12.0f * u);
        iconPath.lineTo(left + 7.2f * u, top + 15.0f * u);

        iconPath.moveTo(left + 9.0f * u, top + 18.0f * u);
        iconPath.lineTo(left + 19.2f * u, top + 18.0f * u);
        canvas.drawPath(iconPath, icon);
    }

    private void drawTranscriptionIcon(Canvas canvas, float left, float top, float u) {
        // Rounded subtitle frame with two centered caption lines in the lower half (no letters).
        iconPath.reset();
        iconRect.set(left + 2.5f * u, top + 4.5f * u, left + 21.5f * u, top + 19.5f * u);
        float cornerRadius = 2.8f * u;
        iconPath.addRoundRect(iconRect, cornerRadius, cornerRadius, Path.Direction.CW);

        iconPath.moveTo(left + 6.2f * u, top + 12.0f * u);
        iconPath.lineTo(left + 17.8f * u, top + 12.0f * u);

        iconPath.moveTo(left + 8.0f * u, top + 15.8f * u);
        iconPath.lineTo(left + 16.0f * u, top + 15.8f * u);
        canvas.drawPath(iconPath, icon);
    }
}
