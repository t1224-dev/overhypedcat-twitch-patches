package app.morphed.extension.twitch.danmaku;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Movie;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphed.extension.twitch.App;

/**
 * Decoded emote image ready to draw onto {@link DanmakuView}'s Canvas.
 *
 * <p>On Android 9+ (API 28+, covering all supported Twitch versions), {@link ImageDecoder} decodes
 * static and animated WEBP, GIF, and PNG into a software-allocated {@link Drawable} or
 * {@link AnimatedImageDrawable}. On Android 8.0–8.1 (API 26–27, matching {@code minSdk = 26}),
 * GIFs fall back to {@link Movie} and WEBP/PNG fall back to static {@link BitmapFactory}.
 */
public final class EmoteAsset {
    static final int MAX_DECODE_DIM = 128;

    private final Drawable drawable;
    private final Bitmap bitmap;
    @SuppressWarnings("deprecation")
    private final Movie movie;
    public final int intrinsicWidth;
    public final int intrinsicHeight;
    public final boolean animated;
    public final int estimatedBytes;

    private final Paint bitmapPaint;
    private final RectF dstRect;
    private final AtomicInteger displayRefs = new AtomicInteger();
    private final Runnable testStopHook;
    private final Runnable testDrawHook;

    private EmoteAsset(Drawable drawable, Bitmap bitmap,
                       @SuppressWarnings("deprecation") Movie movie,
                       int intrinsicWidth, int intrinsicHeight,
                       boolean animated, int estimatedBytes) {
        this(drawable, bitmap, movie, intrinsicWidth, intrinsicHeight, animated, estimatedBytes, null, null);
    }

    private EmoteAsset(Drawable drawable, Bitmap bitmap,
                       @SuppressWarnings("deprecation") Movie movie,
                       int intrinsicWidth, int intrinsicHeight,
                       boolean animated, int estimatedBytes, Runnable testStopHook, Runnable testDrawHook) {
        this.drawable = drawable;
        this.bitmap = bitmap;
        this.movie = movie;
        this.intrinsicWidth = intrinsicWidth;
        this.intrinsicHeight = intrinsicHeight;
        this.animated = animated;
        this.estimatedBytes = Math.max(4096, estimatedBytes);
        this.bitmapPaint = (bitmap != null || movie != null)
                ? new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG) : null;
        this.dstRect = bitmap != null ? new RectF() : null;
        this.testStopHook = testStopHook;
        this.testDrawHook = testDrawHook;
    }

    /** Test-only factory for JVM unit tests without Android Drawable/Bitmap. */
    static EmoteAsset createForTest(int width, int height, boolean animated, int estimatedBytes, Runnable onStop) {
        return createForTest(width, height, animated, estimatedBytes, onStop, null);
    }

    static EmoteAsset createForTest(int width, int height, boolean animated, int estimatedBytes,
                                    Runnable onStop, Runnable onDraw) {
        return new EmoteAsset(null, null, null, width, height, animated, estimatedBytes, onStop, onDraw);
    }

    /** Decodes raw image bytes on a background thread. Returns null if decoding fails. */
    public static EmoteAsset decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        if (Build.VERSION.SDK_INT >= 28) {
            return decodeApi28(bytes);
        }
        return decodeLegacy(bytes);
    }

    private static EmoteAsset decodeApi28(byte[] bytes) {
        try {
            ImageDecoder.Source source = ImageDecoder.createSource(ByteBuffer.wrap(bytes));
            final int[] dims = new int[2];
            Drawable decoded = ImageDecoder.decodeDrawable(source, (decoder, info, src) -> {
                // Software allocation keeps tiny emotes safe on any Canvas without hardware bitmap issues.
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int w = info.getSize().getWidth();
                int h = info.getSize().getHeight();
                if (w > 0 && h > 0) {
                    int[] capped = capDimensions(w, h, MAX_DECODE_DIM);
                    if (capped[0] != w || capped[1] != h) {
                        decoder.setTargetSize(capped[0], capped[1]);
                    }
                    dims[0] = capped[0];
                    dims[1] = capped[1];
                }
            });
            if (decoded == null) return null;
            boolean anim = decoded instanceof AnimatedImageDrawable;
            if (anim) {
                ((AnimatedImageDrawable) decoded).setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
            }
            int w = dims[0] > 0 ? dims[0] : decoded.getIntrinsicWidth();
            int h = dims[1] > 0 ? dims[1] : decoded.getIntrinsicHeight();
            if (w <= 0 || h <= 0) return null;
            int est = w * h * 4 * (anim ? 4 : 1) + (anim ? bytes.length : 0);
            return new EmoteAsset(decoded, null, null, w, h, anim, est);
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static EmoteAsset decodeLegacy(byte[] bytes) {
        try {
            if (isGifHeader(bytes)) {
                Movie m = Movie.decodeByteArray(bytes, 0, bytes.length);
                if (m != null && m.width() > 0 && m.height() > 0 && m.duration() > 0) {
                    int est = m.width() * m.height() * 4 * 2 + bytes.length;
                    return new EmoteAsset(null, null, m, m.width(), m.height(), true, est);
                }
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_DECODE_DIM);
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (bmp == null) return null;
            return new EmoteAsset(null, bmp, null, bmp.getWidth(), bmp.getHeight(),
                    false, bmp.getByteCount());
        } catch (Throwable t) {
            return null;
        }
    }

    /** Must be called on the UI thread inside {@link DanmakuView#onDraw}. */
    public void draw(Canvas canvas, float left, float top, float width, float height, int alpha, long nowMs) {
        int drawW = Math.max(1, Math.round(width));
        int drawH = Math.max(1, Math.round(height));
        int clampedAlpha = Math.max(0, Math.min(255, alpha));
        if (clampedAlpha == 0) return;

        if (testDrawHook != null) {
            testDrawHook.run();
            return;
        }

        if (drawable != null) {
            if (Build.VERSION.SDK_INT >= 28 && drawable instanceof AnimatedImageDrawable) {
                AnimatedImageDrawable anim = (AnimatedImageDrawable) drawable;
                if (!anim.isRunning()) anim.start();
            }
            drawable.setAlpha(clampedAlpha);
            int save = canvas.save();
            try {
                canvas.translate(left, top);
                drawable.setBounds(0, 0, drawW, drawH);
                drawable.draw(canvas);
            } finally {
                canvas.restoreToCount(save);
            }
            return;
        }

        if (movie != null) {
            int duration = Math.max(1, movie.duration());
            movie.setTime((int) (Math.abs(nowMs) % duration));
            bitmapPaint.setAlpha(clampedAlpha);
            int save = canvas.save();
            try {
                canvas.translate(left, top);
                canvas.scale(width / movie.width(), height / movie.height());
                movie.draw(canvas, 0f, 0f, bitmapPaint);
            } finally {
                canvas.restoreToCount(save);
            }
            return;
        }

        if (bitmap != null && !bitmap.isRecycled()) {
            bitmapPaint.setAlpha(clampedAlpha);
            dstRect.set(left, top, left + width, top + height);
            canvas.drawBitmap(bitmap, null, dstRect, bitmapPaint);
        }
    }

    /** Marks this asset as actively displayed by a flowing comment so cache eviction won't stop it. */
    void retainDisplay() {
        displayRefs.incrementAndGet();
    }

    /** Releases a flowing comment's hold; stops animation once no flowing comment displays it. */
    void releaseDisplay() {
        int remaining = displayRefs.decrementAndGet();
        if (remaining < 0) {
            displayRefs.compareAndSet(remaining, 0);
        }
        if (remaining <= 0) {
            stopAnimationIfUnused();
        }
    }

    int displayRefCount() {
        return displayRefs.get();
    }

    /** Stops animation only when no flowing comment is currently displaying this asset. */
    void stopAnimationIfUnused() {
        if (displayRefs.get() > 0) return;
        if (testStopHook != null) {
            if (displayRefs.get() <= 0) testStopHook.run();
            return;
        }
        if (Build.VERSION.SDK_INT >= 28 && drawable instanceof AnimatedImageDrawable) {
            AnimatedImageDrawable anim = (AnimatedImageDrawable) drawable;
            App.onMain(() -> {
                if (displayRefs.get() <= 0 && anim.isRunning()) anim.stop();
            });
        }
    }

    /** Stops any running animation; safe to call from any thread. */
    public void stopAnimation() {
        if (testStopHook != null) {
            testStopHook.run();
            return;
        }
        if (Build.VERSION.SDK_INT >= 28 && drawable instanceof AnimatedImageDrawable) {
            AnimatedImageDrawable anim = (AnimatedImageDrawable) drawable;
            App.onMain(() -> {
                if (anim.isRunning()) anim.stop();
            });
        }
    }

    static int[] capDimensions(int w, int h, int maxDim) {
        if (w <= maxDim && h <= maxDim) return new int[]{w, h};
        float scale = Math.min(maxDim / (float) w, maxDim / (float) h);
        return new int[]{
                Math.max(1, Math.round(w * scale)),
                Math.max(1, Math.round(h * scale))
        };
    }

    private static int sampleSize(int w, int h, int maxDim) {
        int sample = 1;
        while (w / sample > maxDim * 2 || h / sample > maxDim * 2) {
            sample *= 2;
        }
        return sample;
    }

    private static boolean isGifHeader(byte[] bytes) {
        return bytes.length >= 6
                && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F'
                && bytes[3] == '8' && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a';
    }
}
