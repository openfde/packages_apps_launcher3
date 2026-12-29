package com.android.launcher3.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.util.LruCache;

import androidx.annotation.Nullable;

/**
 * Renders desktop application icons into the same 192px canonical grid used by the dock.
 *
 * Desktop icons used to be drawn from pre-generated bitmaps of varying size (or scaled to
 * 64x64 for Linux apps), which left them visibly soft when BubbleTextView drew them at
 * workspace icon size. This helper rasterizes the original drawable (high-density Android
 * icon, SVG, or full-resolution PNG) onto a fixed 192x192 canvas and fits its visible
 * content into the central 176x176 box, matching the dock's IconNormalizer. Results are
 * cached because BubbleTextView binds icons on the main thread.
 */
public final class DesktopIconNormalizer {
    private static final String TAG = "DesktopIconNormalizer";

    /** Keep in sync with the dock's IconNormalizer (TaskPlugin). */
    public static final int CANONICAL_SIZE = 192;
    public static final int CONTENT_SIZE = 176;

    private static final int ALPHA_THRESHOLD = 8;
    /** Same rounded-corner look the desktop icons had before (16px on ~140px bitmaps). */
    private static final float CORNER_RADIUS_RATIO = 0.12f;
    private static final int CACHE_BYTES = 24 * 1024 * 1024;

    private static final LruCache<String, Bitmap> sCache =
            new LruCache<String, Bitmap>(CACHE_BYTES) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };

    private DesktopIconNormalizer() {
    }

    @Nullable
    public static Bitmap getCached(@Nullable String cacheKey) {
        return cacheKey == null ? null : sCache.get(cacheKey);
    }

    @Nullable
    public static Bitmap normalize(Context context, @Nullable Drawable source,
            @Nullable String cacheKey, boolean roundCorners) {
        return normalize(context, source, cacheKey, roundCorners, 0);
    }

    /**
     * Normalizes {@code source} and optionally overlays the platform badge
     * {@code badgeResId} at the bottom-right corner (used by Linux app icons).
     */
    @Nullable
    public static Bitmap normalize(Context context, @Nullable Drawable source,
            @Nullable String cacheKey, boolean roundCorners, int badgeResId) {
        if (source == null) {
            return null;
        }
        String effectiveKey = cacheKey;
        if (effectiveKey == null) {
            Object state = source.getConstantState();
            effectiveKey = "desktop-state:" + System.identityHashCode(state != null ? state : source)
                    + ":" + roundCorners + ":" + badgeResId;
        } else if (badgeResId != 0) {
            effectiveKey = effectiveKey + ":badge" + badgeResId;
        }
        Bitmap cached = sCache.get(effectiveKey);
        if (cached != null) {
            return cached;
        }
        Bitmap rendered = render(context, source, roundCorners, badgeResId);
        if (rendered != null) {
            sCache.put(effectiveKey, rendered);
        }
        return rendered;
    }

    @Nullable
    private static Bitmap render(Context context, Drawable source, boolean roundCorners,
            int badgeResId) {
        try {
            if (source instanceof BitmapDrawable) {
                ((BitmapDrawable) source).setFilterBitmap(true);
            }
            Bitmap raster = Bitmap.createBitmap(CANONICAL_SIZE, CANONICAL_SIZE,
                    Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(raster);

            int intrinsicWidth = source.getIntrinsicWidth();
            int intrinsicHeight = source.getIntrinsicHeight();
            if (intrinsicWidth > 0 && intrinsicHeight > 0
                    && intrinsicWidth != intrinsicHeight) {
                float scale = Math.min(
                        (float) CANONICAL_SIZE / intrinsicWidth,
                        (float) CANONICAL_SIZE / intrinsicHeight);
                int width = Math.max(1, Math.round(intrinsicWidth * scale));
                int height = Math.max(1, Math.round(intrinsicHeight * scale));
                int left = (CANONICAL_SIZE - width) / 2;
                int top = (CANONICAL_SIZE - height) / 2;
                source.setBounds(left, top, left + width, top + height);
            } else {
                source.setBounds(0, 0, CANONICAL_SIZE, CANONICAL_SIZE);
            }
            source.draw(canvas);

            int[] pixels = new int[CANONICAL_SIZE * CANONICAL_SIZE];
            raster.getPixels(pixels, 0, CANONICAL_SIZE, 0, 0,
                    CANONICAL_SIZE, CANONICAL_SIZE);
            int left = CANONICAL_SIZE;
            int top = CANONICAL_SIZE;
            int right = -1;
            int bottom = -1;
            int index = 0;
            for (int y = 0; y < CANONICAL_SIZE; y++) {
                for (int x = 0; x < CANONICAL_SIZE; x++) {
                    if ((pixels[index] >>> 24) >= ALPHA_THRESHOLD) {
                        if (x < left) left = x;
                        if (y < top) top = y;
                        if (x > right) right = x;
                        if (y > bottom) bottom = y;
                    }
                    index++;
                }
            }
            if (right < left || bottom < top) {
                raster.recycle();
                return null;
            }

            int contentWidth = right - left + 1;
            int contentHeight = bottom - top + 1;
            float scale = Math.min(
                    (float) CONTENT_SIZE / contentWidth,
                    (float) CONTENT_SIZE / contentHeight);
            int dstWidth = Math.max(1, Math.round(contentWidth * scale));
            int dstHeight = Math.max(1, Math.round(contentHeight * scale));
            int dstLeft = (CANONICAL_SIZE - dstWidth) / 2;
            int dstTop = (CANONICAL_SIZE - dstHeight) / 2;

            Bitmap output = Bitmap.createBitmap(CANONICAL_SIZE, CANONICAL_SIZE,
                    Bitmap.Config.ARGB_8888);
            Canvas outCanvas = new Canvas(output);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            Rect dst = new Rect(dstLeft, dstTop, dstLeft + dstWidth, dstTop + dstHeight);
            outCanvas.drawBitmap(raster, new Rect(left, top, right + 1, bottom + 1), dst, paint);
            raster.recycle();

            if (roundCorners) {
                Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                maskPaint.setColor(0xFFFFFFFF);
                maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
                float radius = Math.min(dstWidth, dstHeight) * CORNER_RADIUS_RATIO;
                outCanvas.drawRoundRect(new RectF(dst), radius, radius, maskPaint);
            }

            if (badgeResId != 0 && context != null) {
                try {
                    Drawable badge = context.getDrawable(badgeResId);
                    if (badge != null) {
                        int badgeSize = Math.round(CONTENT_SIZE * 0.32f);
                        int rightEdge = (CANONICAL_SIZE + CONTENT_SIZE) / 2;
                        int bottomEdge = rightEdge;
                        int leftEdge = rightEdge - badgeSize;
                        int topEdge = bottomEdge - badgeSize;
                        badge.setBounds(leftEdge, topEdge, rightEdge, bottomEdge);
                        badge.draw(outCanvas);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "draw badge failed", t);
                }
            }
            return output;
        } catch (Throwable t) {
            Log.w(TAG, "normalize failed", t);
            return null;
        }
    }
}
