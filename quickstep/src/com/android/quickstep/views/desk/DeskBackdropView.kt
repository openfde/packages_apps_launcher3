/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.quickstep.views.desk

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.util.AttributeSet
import android.util.Log
import android.view.Display
import android.view.SurfaceControl
import android.view.View
import android.view.WindowManagerGlobal
import android.window.ScreenCaptureInternal
import androidx.core.graphics.ColorUtils
import com.android.launcher3.R
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR
import kotlin.math.max

/**
 * Full screen frosted backdrop shown behind the desk overview.
 *
 * It draws a heavily downscaled capture of the wallpaper (a downscale + bilinear upscale is a
 * cheap low pass filter, i.e. the Gaussian look) with a translucent scrim on top, so the desk
 * strip and the windows of the desk read well while the screen keeps the colours of the
 * wallpaper.
 *
 * The capture is taken once, when overview is shown, through
 * [WindowManagerGlobal.mirrorWallpaperSurface], which mirrors only the wallpaper layer of the
 * display: nothing is captured from the windows on top of it and no screen recording permission is
 * involved. When the capture is unavailable (for example on a build where the wallpaper is not
 * mirrored) the view falls back to soft gradients built from the wallpaper colours, so the layout
 * never depends on the capture succeeding.
 */
class DeskBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var wallpaper: Bitmap? = null

    /** Part of [wallpaper] that actually holds the wallpaper, see [findWallpaperContentBounds]. */
    private var wallpaperSource: Rect? = null
    private var wallpaperRequested = false
    private var fallbackBuilt = false

    private val wallpaperPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scrimPaint = Paint()

    /** 不透明底色：窗口是 TRANSPARENT 格式时，用来挡住 launcher 下层的窗口。 */
    private val opaqueBasePaint = Paint()
    private var opaqueBaseColor = 0

    private val captureBounds = Rect()
    private val drawRect = RectF()

    // Fallback colours, in case the wallpaper cannot be captured.
    private var fallbackBase: Shader? = null
    private var fallbackBlob: Shader? = null
    private var fallbackBlob2: Shader? = null

    init {
        setWillNotDraw(false)
        visibility = GONE
    }

    /**
     * Reveals or hides the backdrop. Driven by the overview content alpha, exactly like the desk
     * strip, so the whole overview fades in and out as one surface.
     */
    fun setRevealProgress(progress: Float) {
        val bounded = progress.coerceIn(0f, 1f)
        alpha = bounded
        visibility = if (bounded > 0f) VISIBLE else GONE
        if (bounded > 0f) {
            ensureWallpaper()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fallbackBuilt = false
        fallbackBase = null
        fallbackBlob = null
        fallbackBlob2 = null
        // A real Gaussian blur on top of the wallpaper capture: the capture keeps the colours of
        // the wallpaper, the render effect is what turns it into frosted glass instead of a merely
        // soft image. It is only recomputed when the view is redrawn, i.e. never during scrolling.
        val radius = resources.getDimensionPixelSize(R.dimen.desk_backdrop_blur_radius).toFloat()
        // View has no getRenderEffect(), so the property syntax is not available here.
        setRenderEffect(
            if (w > 0 && h > 0 && radius > 0f) {
                RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            } else {
                null
            }
        )
        // Only a light veil: the blur alone has to carry the effect, the wallpaper keeps its
        // brightness. Slightly stronger behind the strip so the cards keep their contrast.
        scrimPaint.shader =
            LinearGradient(
                0f,
                0f,
                0f,
                h.toFloat(),
                intArrayOf(SCRIM_TOP_COLOR, SCRIM_MIDDLE_COLOR, SCRIM_BOTTOM_COLOR),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP,
            )
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // launcher 的窗口是 fmt=TRANSPARENT，这里只要有透着的像素，下层就会被看到：
        // desk 概览里下层是正在被 shell 呈现的全屏窗口，于是"桌面卡里透出实时画面"。
        // 先铺一层不透明底色，磨砂壁纸再画在上面，背景就完全不透了（被呈现的窗口是从
        // LiveTileView 挖的洞里透出来的，和这里无关）。
        if (opaqueBaseColor == 0) {
            opaqueBaseColor = readWallpaperColors()[0] or OPAQUE_MASK
        }
        opaqueBasePaint.color = opaqueBaseColor
        canvas.drawRect(0f, 0f, w, h, opaqueBasePaint)

        val bitmap = wallpaper
        if (bitmap != null && !bitmap.isRecycled) {
            drawRect.set(0f, 0f, w, h)
            val source = wallpaperSource
            if (source != null) {
                // The wallpaper window is scaled and offset while overview is showing (wallpaper
                // zoom out), so the capture can contain a dark border. Only the part of the capture
                // that actually holds the wallpaper is stretched over the whole backdrop.
                canvas.drawBitmap(bitmap, source, drawRect, wallpaperPaint)
            } else {
                canvas.drawBitmap(bitmap, null, drawRect, wallpaperPaint)
            }
        } else {
            drawFallback(canvas, w, h)
        }
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
    }

    private fun drawFallback(canvas: Canvas, w: Float, h: Float) {
        ensureFallbackShaders(w, h)
        fallbackPaint.shader = fallbackBase
        canvas.drawRect(0f, 0f, w, h, fallbackPaint)
        fallbackPaint.shader = fallbackBlob
        canvas.drawRect(0f, 0f, w, h, fallbackPaint)
        fallbackPaint.shader = fallbackBlob2
        canvas.drawRect(0f, 0f, w, h, fallbackPaint)
        fallbackPaint.shader = null
    }

    private fun ensureFallbackShaders(w: Float, h: Float) {
        if (fallbackBuilt) return
        fallbackBuilt = true
        val colors = readWallpaperColors()
        val primary = colors[0]
        val secondary = colors[1]
        val tertiary = colors[2]
        // A diagonal wash of the wallpaper colours with two soft blobs reproduces the feel of a
        // blurred wallpaper closely enough to be a good fallback.
        fallbackBase =
            LinearGradient(
                0f,
                0f,
                w,
                h,
                intArrayOf(
                    ColorUtils.blendARGB(primary, Color.BLACK, 0.35f),
                    ColorUtils.blendARGB(secondary, Color.BLACK, 0.5f),
                    ColorUtils.blendARGB(tertiary, Color.BLACK, 0.45f),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        fallbackBlob =
            RadialGradient(
                w * 0.18f,
                h * 0.85f,
                max(w, h) * 0.55f,
                intArrayOf(withAlpha(primary, BLOB_ALPHA), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP,
            )
        fallbackBlob2 =
            RadialGradient(
                w * 0.88f,
                h * 0.25f,
                max(w, h) * 0.5f,
                intArrayOf(withAlpha(tertiary, BLOB_ALPHA / 2), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP,
            )
    }

    private fun readWallpaperColors(): IntArray {
        val fallbackColor = resources.getColor(R.color.desk_backdrop_fallback_color, context.theme)
        val fallback = intArrayOf(fallbackColor, fallbackColor, fallbackColor)
        val colors =
            try {
                WallpaperManager.getInstance(context)
                    .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            } catch (t: Throwable) {
                Log.w(TAG, "readWallpaperColors failed", t)
                null
            } ?: return fallback
        val primary = colors.primaryColor?.toArgb() ?: return fallback
        return intArrayOf(
            primary,
            colors.secondaryColor?.toArgb() ?: primary,
            colors.tertiaryColor?.toArgb() ?: primary,
        )
    }

    /**
     * Captures the wallpaper once. The mirror has to be created on the main thread, the capture
     * itself is a blocking binder call and runs on a background executor.
     */
    private fun ensureWallpaper() {
        if (wallpaperRequested || wallpaper != null) return
        if (width <= 0 || height <= 0) {
            // Not laid out yet: try again on the next reveal.
            post { ensureWallpaper() }
            return
        }
        wallpaperRequested = true

        val displayId = display?.displayId ?: Display.DEFAULT_DISPLAY
        val captureWidth = width
        val captureHeight = height
        val mirror =
            try {
                WindowManagerGlobal.getInstance()?.mirrorWallpaperSurface(displayId)
            } catch (t: Throwable) {
                Log.w(TAG, "mirrorWallpaperSurface failed", t)
                null
            }
        if (mirror == null || !mirror.isValid) {
            mirror?.release()
            return
        }
        val root =
            SurfaceControl.Builder().setName(WALLPAPER_CAPTURE_NAME).build()
        captureBounds.set(0, 0, captureWidth, captureHeight)
        UI_HELPER_EXECUTOR.execute {
            var captured: Bitmap? = null
            try {
                SurfaceControl.Transaction()
                    .reparent(mirror, root)
                    .setLayer(mirror, 0)
                    .apply(true)
                val buffer =
                    ScreenCaptureInternal.captureLayers(
                        root,
                        captureBounds,
                        WALLPAPER_CAPTURE_SCALE,
                    )
                captured = buffer?.asBitmap()
            } catch (t: Throwable) {
                Log.w(TAG, "captureLayers failed", t)
            } finally {
                root.release()
                mirror.release()
            }
            val result = captured
            if (result != null) {
                // The capture is a hardware bitmap: it has to be copied before its pixels can be
                // read, and a failure here must never stop the wallpaper from being applied.
                val content =
                    try {
                        findWallpaperContentBounds(result)
                    } catch (t: Throwable) {
                        Log.w(TAG, "content bounds failed", t)
                        null
                    }
                MAIN_EXECUTOR.execute {
                    wallpaper = result
                    wallpaperSource = content
                    Log.d(
                        TAG,
                        "wallpaper captured: " + result.width + "x" + result.height
                            + " content=" + content,
                    )
                    invalidate()
                }
            } else {
                Log.w(TAG, "wallpaper capture unavailable, using wallpaper colours")
            }
        }
    }

    /**
     * Finds the part of the capture that actually contains the wallpaper.
     *
     * The wallpaper window is scaled and offset while overview shows (the wallpaper zooms out with
     * the workspace), so the capture can have a dark border where the surface does not reach. Only
     * that inner part is drawn, stretched over the whole backdrop, which keeps the frosted layer
     * evenly bright instead of leaving a darker band at one side.
     */
    private fun findWallpaperContentBounds(bitmap: Bitmap): Rect? {
        // getPixel() is not available on hardware bitmaps, so scan a software copy.
        val readable =
            if (bitmap.config == Bitmap.Config.HARDWARE) {
                bitmap.copy(Bitmap.Config.ARGB_8888, /* isMutable= */ false)
            } else {
                bitmap
            } ?: return null
        try {
            val step = 2
            var minX = Int.MAX_VALUE
            var minY = Int.MAX_VALUE
            var maxX = -1
            var maxY = -1
            var y = 0
            while (y < readable.height) {
                var x = 0
                while (x < readable.width) {
                    val color = readable.getPixel(x, y)
                    val maxChannel = maxOf(android.graphics.Color.red(color),
                        android.graphics.Color.green(color), android.graphics.Color.blue(color))
                    if (maxChannel > EMPTY_CHANNEL_THRESHOLD) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                    x += step
                }
                y += step
            }
            if (maxX < 0 || maxY < 0) {
                return null
            }
            val content = Rect(
                minX,
                minY,
                (maxX + step).coerceAtMost(readable.width),
                (maxY + step).coerceAtMost(readable.height),
            )
            val widthRatio = content.width().toFloat() / readable.width
            val heightRatio = content.height().toFloat() / readable.height
            // Ignore the result unless a clear border was found: stretching a full capture would
            // only zoom the wallpaper for no reason.
            val hasBorder = widthRatio < 0.97f || heightRatio < 0.97f
            return if (hasBorder && widthRatio > 0.4f && heightRatio > 0.4f) content else null
        } finally {
            if (readable !== bitmap) {
                readable.recycle()
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        ColorUtils.setAlphaComponent(color, (alpha * 255).toInt())

    companion object {
        private const val TAG = "DeskBackdropView"

        /** 把壁纸主色强制成不透明（窗口是 TRANSPARENT 格式，背景必须自己画满）。 */
        private const val OPAQUE_MASK = 0xFF000000.toInt()
        private const val WALLPAPER_CAPTURE_NAME = "Desk overview wallpaper"
        /** Capture at a fraction of the screen: upscaling is what makes the blur. */
        private const val WALLPAPER_CAPTURE_SCALE = 0.16f
        private const val BLOB_ALPHA = 0.55f

        private const val SCRIM_TOP_COLOR = 0x33000000
        private const val SCRIM_MIDDLE_COLOR = 0x1A000000
        private const val SCRIM_BOTTOM_COLOR = 0x0D000000
        /** Pixels darker than this in every channel count as "no wallpaper" in a capture. */
        private const val EMPTY_CHANNEL_THRESHOLD = 24
    }
}
