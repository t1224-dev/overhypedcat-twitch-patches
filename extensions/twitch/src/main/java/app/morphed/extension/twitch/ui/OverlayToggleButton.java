package app.morphed.extension.twitch.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;

/**
 * Icon-only quick-toggle button rendered inside Twitch's player controls
 * (for Danmaku chat and Live transcription, drawn as vector icons on a 24-unit grid with a
 * subtle dark drop shadow and no background circle, matching Twitch's own player glyphs).
 *
 * <p>Distinguishes ON (crisp white icon), OFF (translucent gray icon), DOWNLOADING (progress arc
 * and percentage only, without a background ring), LOADING (light Twitch purple icon), and ERROR
 * (error red icon).
 */
final class OverlayToggleButton extends View {
    private static final int COLOR_ON = 0xFFFFFFFF;
    private static final int COLOR_OFF = 0x99A8A8A8;
    private static final int COLOR_LOADING = 0xFFA970FF;
    private static final int COLOR_PROGRESS = 0xFFA970FF;
    private static final int COLOR_ERROR = 0xFFFF6B6B;
    private static final int SHADOW_COLOR = 0x8C000000;
    private static final int SHADOW_COLOR_MUTED = 0x59000000;

    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressed = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();
    private final RectF iconRect = new RectF();
    private final Path iconPath = new Path();
    private final float density;
    private final float shadowRadius;
    private final float shadowDy;
    private int iconShadowColor;
    private ToggleButtonState state;

    OverlayToggleButton(Context context, ToggleButtonState initial) {
        super(context);
        // Generated id (< 0x01000000) prevents ConstraintLayout transitions from throwing on id-less children
        // and will not be mistaken for an app resource id (0x7f......).
        setId(View.generateViewId());
        this.density = context.getResources().getDisplayMetrics().density;
        this.shadowRadius = 2.0f * density;
        this.shadowDy = 0.75f * density;
        this.state = initial;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            // Paint.setShadowLayer on paths/arcs requires software rendering before API 28.
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        arc.setColor(COLOR_PROGRESS);
        arc.setShadowLayer(shadowRadius, 0f, shadowDy, SHADOW_COLOR);

        pressed.setStyle(Paint.Style.FILL);
        pressed.setColor(0x26FFFFFF);

        icon.setStyle(Paint.Style.STROKE);
        icon.setStrokeCap(Paint.Cap.ROUND);
        icon.setStrokeJoin(Paint.Join.ROUND);
        iconShadowColor = SHADOW_COLOR;
        icon.setShadowLayer(shadowRadius, 0f, shadowDy, iconShadowColor);

        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(TwitchFonts.semiBold(context));
        text.setShadowLayer(shadowRadius, 0f, shadowDy, SHADOW_COLOR);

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

        if (isPressed()) {
            canvas.drawCircle(cx, cy, outerRadius, pressed);
        }

        if (state.visual == ToggleButtonState.Visual.DOWNLOADING) {
            float strokeWidth = 2.2f * density;
            float shadowPad = 3.0f * density;
            float arcRadius = Math.max(1f, outerRadius - strokeWidth / 2f - shadowPad);
            if (state.progress > 0) {
                arc.setStrokeWidth(strokeWidth);
                arcRect.set(cx - arcRadius, cy - arcRadius, cx + arcRadius, cy + arcRadius);
                float sweep = Math.min(360f, Math.max(12f, state.progress * 3.6f));
                canvas.drawArc(arcRect, -90f, sweep, false, arc);
            }
            if (state.progress >= 0) {
                String pctText = state.progress + "%";
                float sizePx;
                if (pctText.length() >= 4) {
                    sizePx = arcRadius * 0.54f;
                } else if (pctText.length() == 3) {
                    sizePx = arcRadius * 0.62f;
                } else {
                    sizePx = arcRadius * 0.72f;
                }
                text.setColor(COLOR_ON);
                text.setTextSize(sizePx);
                Paint.FontMetrics fm = text.getFontMetrics();
                float baseline = cy - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(pctText, cx, baseline, text);
                return;
            }
        }

        int fgColor;
        int nextShadowColor = SHADOW_COLOR;
        switch (state.visual) {
            case ON:
                fgColor = COLOR_ON;
                break;
            case LOADING:
                fgColor = COLOR_LOADING;
                break;
            case ERROR:
                fgColor = COLOR_ERROR;
                break;
            case OFF:
            default:
                fgColor = COLOR_OFF;
                nextShadowColor = SHADOW_COLOR_MUTED;
                break;
        }

        if (state.icon != null) {
            float iconSize = outerRadius * 1.25f;
            float u = iconSize / 24f;
            float left = cx - iconSize / 2f;
            float top = cy - iconSize / 2f;
            icon.setColor(fgColor);
            if (iconShadowColor != nextShadowColor) {
                iconShadowColor = nextShadowColor;
                icon.setShadowLayer(shadowRadius, 0f, shadowDy, iconShadowColor);
            }
            icon.setStrokeWidth(Math.max(1.2f * density, 1.9f * u));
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
