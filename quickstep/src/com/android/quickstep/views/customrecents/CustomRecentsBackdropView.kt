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

package com.android.quickstep.views.customrecents

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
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
import android.widget.FrameLayout
import android.window.ScreenCaptureInternal
import androidx.core.graphics.ColorUtils
import com.android.launcher3.R
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR
import kotlin.math.max

/**
 * Full-screen Gaussian-blurred wallpaper backdrop with razor-sharp transparent cutouts for live
 * windows presented beneath the Launcher window.
 *
 * Architecture:
 * - An inner [BlurSurfaceView] draws the 100% opaque wallpaper (mirrored from the system wallpaper
 *   layer, with wallpaper-color gradient fallback) and applies a GPU [RenderEffect.createBlurEffect].
 * - This parent [FrameLayout] clips out the exact rounded-rect cutouts in [dispatchDraw] *after*
 *   the child's blur RenderEffect finishes. That avoids any blur halo bleeding into window edges,
 *   guarantees zero ghosting outside the cutouts (since the backdrop is fully opaque everywhere
 *   else), and exposes the live WM Shell task surfaces cleanly through the transparent holes.
 */
class CustomRecentsBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    private val blurChild = BlurSurfaceView(context)
    private val cutoutRects = ArrayList<RectF>()
    private val cutoutPath = Path()
    private var cutoutCornerRadiusPx: Float = 0f

    /** Invoked on the main thread when the wallpaper bitmap finishes capturing. */
    var onWallpaperLoaded: ((Bitmap) -> Unit)? = null

    // Subtle frosted darkening behind the top strip + crisp 1px bottom divider (matching virt4).
    private var stripBottomY: Float = 0f
    private val stripOverlayPaint = Paint().apply {
        color = Color.argb(56, 12, 18, 28)
    }
    private val dividerPaint = Paint().apply {
        color = Color.argb(90, 255, 255, 255)
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val dividerShadowPaint = Paint().apply {
        color = Color.argb(55, 0, 0, 0)
        strokeWidth = 1f * resources.displayMetrics.density
    }

    init {
        setWillNotDraw(false)
        blurChild.onWallpaperCaptured = { bitmap ->
            invalidate()
            onWallpaperLoaded?.invoke(bitmap)
        }
        addView(
            blurChild,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
    }

    /** Ensures the wallpaper mirror bitmap is captured (refreshing when overview opens). */
    fun refreshWallpaper() {
        blurChild.ensureWallpaper(forceRefresh = false)
    }

    /** Sets the bottom Y of the top desktop strip for the frosted bar scrim & 1px divider. */
    fun setStripBottomY(bottomY: Float) {
        if (stripBottomY != bottomY) {
            stripBottomY = bottomY
            invalidate()
        }
    }

    /**
     * Updates the transparent rounded-rect holes punched through the blurred wallpaper so live
     * windows beneath Launcher shine through cleanly. Pass an empty list during slide animations
     * or empty desks so the entire screen is covered by the opaque blurred wallpaper.
     */
    fun setLiveCutouts(rects: List<RectF>, cornerRadiusPx: Float) {
        cutoutRects.clear()
        for (r in rects) {
            if (!r.isEmpty) {
                cutoutRects.add(RectF(r))
            }
        }
        cutoutCornerRadiusPx = cornerRadiusPx
        rebuildCutoutPath()
        invalidate()
    }

    /** Clears all live window cutouts (makes the entire blurred backdrop solid/opaque). */
    fun clearLiveCutouts() {
        if (cutoutRects.isEmpty()) return
        cutoutRects.clear()
        cutoutPath.reset()
        invalidate()
    }

    /** Returns the captured wallpaper bitmap (if available) for painting mini desk thumbnails. */
    fun getWallpaperBitmap(): Bitmap? = blurChild.wallpaperBitmap

    /** Returns wallpaper-derived fallback colors [primary, secondary, tertiary]. */
    fun getWallpaperAccentColors(): IntArray = blurChild.getAccentColors()

    private fun rebuildCutoutPath() {
        cutoutPath.reset()
        for (r in cutoutRects) {
            cutoutPath.addRoundRect(
                r,
                cutoutCornerRadiusPx,
                cutoutCornerRadiusPx,
                Path.Direction.CW,
            )
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        val saveCount = canvas.save()
        if (!cutoutPath.isEmpty) {
            canvas.clipOutPath(cutoutPath)
        }
        super.dispatchDraw(canvas)
        if (stripBottomY > 0f) {
            val w = width.toFloat()
            canvas.drawRect(0f, 0f, w, stripBottomY, stripOverlayPaint)
            val divH = dividerPaint.strokeWidth
            canvas.drawRect(0f, stripBottomY - divH, w, stripBottomY, dividerPaint)
            canvas.drawRect(0f, stripBottomY, w, stripBottomY + divH, dividerShadowPaint)
        }
        canvas.restoreToCount(saveCount)
    }

    /** Inner view holding the GPU blur RenderEffect so cutouts happen outside the blur pass. */
    private class BlurSurfaceView(context: Context) : View(context) {

        var wallpaperBitmap: Bitmap? = null
            private set
        var onWallpaperCaptured: ((Bitmap) -> Unit)? = null
        private var wallpaperSource: Rect? = null
        private var wallpaperRequested = false
        private var fallbackBuilt = false

        private val wallpaperPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val scrimPaint = Paint()
        private val opaqueBasePaint = Paint()
        private var opaqueBaseColor = 0
        private val drawRect = RectF()
        private var cachedColors: IntArray? = null

        private var fallbackBase: Shader? = null
        private var fallbackBlob: Shader? = null
        private var fallbackBlob2: Shader? = null

        init {
            setWillNotDraw(false)
        }

        fun getAccentColors(): IntArray = cachedColors ?: readWallpaperColors().also { cachedColors = it }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            fallbackBuilt = false
            fallbackBase = null
            fallbackBlob = null
            fallbackBlob2 = null
            val radius = resources.getDimensionPixelSize(R.dimen.desk_backdrop_blur_radius).toFloat()
            setRenderEffect(
                if (w > 0 && h > 0 && radius > 0f) {
                    RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
                } else {
                    null
                }
            )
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
            ensureWallpaper(forceRefresh = false)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            // Fully opaque base prevents any pixel leak through Launcher's TRANSPARENT window.
            if (opaqueBaseColor == 0) {
                opaqueBaseColor = getAccentColors()[0] or OPAQUE_MASK
            }
            opaqueBasePaint.color = opaqueBaseColor
            canvas.drawRect(0f, 0f, w, h, opaqueBasePaint)

            val bitmap = wallpaperBitmap
            if (bitmap != null && !bitmap.isRecycled) {
                drawRect.set(0f, 0f, w, h)
                val source = wallpaperSource
                if (source != null) {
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
            val colors = getAccentColors()
            val primary = colors[0]
            val secondary = colors[1]
            val tertiary = colors[2]
            fallbackBase =
                LinearGradient(
                    0f,
                    0f,
                    w,
                    h,
                    intArrayOf(
                        ColorUtils.blendARGB(primary, Color.BLACK, 0.30f),
                        ColorUtils.blendARGB(secondary, Color.BLACK, 0.45f),
                        ColorUtils.blendARGB(tertiary, Color.BLACK, 0.40f),
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
            fallbackBlob =
                RadialGradient(
                    w * 0.18f,
                    h * 0.85f,
                    max(w, h) * 0.55f,
                    intArrayOf(ColorUtils.setAlphaComponent(primary, BLOB_ALPHA), Color.TRANSPARENT),
                    null,
                    Shader.TileMode.CLAMP,
                )
            fallbackBlob2 =
                RadialGradient(
                    w * 0.88f,
                    h * 0.25f,
                    max(w, h) * 0.5f,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(tertiary, BLOB_ALPHA / 2),
                        Color.TRANSPARENT,
                    ),
                    null,
                    Shader.TileMode.CLAMP,
                )
        }

        private fun readWallpaperColors(): IntArray {
            val fallbackColor =
                resources.getColor(R.color.desk_backdrop_fallback_color, context.theme)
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

        fun ensureWallpaper(forceRefresh: Boolean) {
            if (!forceRefresh && (wallpaperRequested || wallpaperBitmap != null)) return
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return
            wallpaperRequested = true
            val displayId = display?.displayId ?: Display.DEFAULT_DISPLAY
            val mirror =
                try {
                    WindowManagerGlobal.getInstance()?.mirrorWallpaperSurface(displayId)
                } catch (t: Throwable) {
                    Log.w(TAG, "mirrorWallpaperSurface failed", t)
                    null
                }
            if (mirror == null || !mirror.isValid) {
                mirror?.release()
                wallpaperRequested = false
                return
            }
            val root = SurfaceControl.Builder().setName("CustomRecentsWallpaper").build()
            val bounds = Rect(0, 0, w, h)
            UI_HELPER_EXECUTOR.execute {
                val captured = captureMirror(root, mirror, bounds)
                MAIN_EXECUTOR.execute {
                    wallpaperRequested = false
                    if (captured != null) {
                        wallpaperBitmap = captured
                        wallpaperSource = findWallpaperContentBounds(captured)
                        invalidate()
                        onWallpaperCaptured?.invoke(captured)
                    }
                }
            }
        }

        private fun captureMirror(
            root: SurfaceControl,
            mirror: SurfaceControl,
            bounds: Rect,
        ): Bitmap? {
            return try {
                // mirrorWallpaperSurface returns an unparented mirror layer; reparenting it under
                // a temporary root (with synchronous apply) is required by SurfaceFlinger's
                // captureLayers, otherwise it fails with error -2.
                SurfaceControl.Transaction()
                    .reparent(mirror, root)
                    .setLayer(mirror, 0)
                    .apply(/* sync= */ true)
                val buffer = ScreenCaptureInternal.captureLayers(root, bounds, CAPTURE_SCALE)
                    ?: return null
                val hwBitmap = buffer.asBitmap() ?: return null
                val swBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                hwBitmap.recycle()
                swBitmap
            } catch (t: Throwable) {
                Log.w(TAG, "captureLayers failed", t)
                null
            } finally {
                root.release()
                mirror.release()
            }
        }

        /** Strips dark letterbox borders if the wallpaper surface was zoomed/offset. */
        private fun findWallpaperContentBounds(bitmap: Bitmap): Rect? {
            val w = bitmap.width
            val h = bitmap.height
            if (w < 8 || h < 8) return null
            val midX = w / 2
            val midY = h / 2
            var left = 0
            while (left < w / 4 && isNearBlack(bitmap.getPixel(left, midY))) left++
            var right = w
            while (right > w * 3 / 4 && isNearBlack(bitmap.getPixel(right - 1, midY))) right--
            var top = 0
            while (top < h / 4 && isNearBlack(bitmap.getPixel(midX, top))) top++
            var bottom = h
            while (bottom > h * 3 / 4 && isNearBlack(bitmap.getPixel(midX, bottom - 1))) bottom--
            return if (left > 0 || top > 0 || right < w || bottom < h) {
                Rect(left, top, right, bottom)
            } else {
                null
            }
        }

        private fun isNearBlack(color: Int): Boolean {
            val a = Color.alpha(color)
            if (a < 16) return true
            return Color.red(color) < 8 && Color.green(color) < 8 && Color.blue(color) < 8
        }
    }

    companion object {
        private const val TAG = "CustomRecentsBackdrop"
        private const val CAPTURE_SCALE = 0.25f
        private const val OPAQUE_MASK = 0xFF000000.toInt()
        private const val BLOB_ALPHA = 110
        private const val SCRIM_TOP_COLOR = 0x38000000
        private const val SCRIM_MIDDLE_COLOR = 0x18000000
        private const val SCRIM_BOTTOM_COLOR = 0x26000000
    }
}
