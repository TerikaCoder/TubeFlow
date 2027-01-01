package com.tubeflow.app.ui.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import android.view.ViewParent
import android.view.ViewTreeObserver
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.tubeflow.app.R
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Glass surface used for cards and the floating navigation pill.
 *
 * The glass is rendered into a small RenderNode containing the applied background image
 * behind the view, then processed with a RenderEffect chain: light frosted blur, 1.5x
 * saturation, and an AGSL displacement shader that neutralises the interior and bulges
 * the rim with a chromatic fringe. A dark tint gradient and thin rim highlight are drawn
 * on top as the glass dressing.
 *
 * Cards re-record the RenderNode as they move so the sampled background stays aligned
 * while scrolling. Navigation stays glass even without a background image using a simple
 * translucent glass pane. When liquid glass is disabled, or no background image is
 * applied for cards, the view falls back to a solid outlined box.
 */
class GlassCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.materialCardViewStyle
) : MaterialCardView(context, attrs, defStyleAttr) {

    /** Navigation stays glass even without a background image. */
    var alwaysGlass: Boolean = false

    /** Surface color used when liquid glass is disabled or unavailable. */
    var fallbackColorAttr: Int = com.google.android.material.R.attr.colorSurfaceContainerLow

    /** Scales the dark tint gradient (smaller lenses stay clearer). */
    var glassTintScale: Float = 1f

    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val simpleGlassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassMatrix = Matrix()
    private val clipPath = Path()
    private val viewLocation = IntArray(2)
    private val backgroundLocation = IntArray(2)

    private var host: LiquidGlassHost? = null
    private var backgroundView: View? = null
    private var effectNode: RenderNode? = null
    private var runtimeShader: RuntimeShader? = null
    private var cachedEffect: RenderEffect? = null
    private var effectWidth = 0
    private var effectHeight = 0
    private var effectRadius = -1f
    private var effectNight = false

    private var dressingWidth = 0
    private var dressingHeight = 0
    private var dressingRadius = -1f
    private var dressingNight = false
    private var dressingTintScale = -1f

    private var lastPreDrawX = Int.MIN_VALUE
    private var lastPreDrawY = Int.MIN_VALUE
    private val positionWatcher = ViewTreeObserver.OnPreDrawListener {
        if (width > 0 && height > 0) {
            getLocationInWindow(viewLocation)
            val x = viewLocation[0]
            val y = viewLocation[1]
            if (x != lastPreDrawX || y != lastPreDrawY) {
                lastPreDrawX = x
                lastPreDrawY = y
                if (isLiquidEnabled() && (alwaysGlass || hasBackdrop())) {
                    invalidate()
                }
            }
        }
        true
    }

    init {
        setWillNotDraw(false)
        // The glass dressing draws its own rim; fallback mode draws its own outline.
        strokeWidth = 0
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        host = findHost()
        backgroundView = rootView.findViewById(R.id.app_background_image)
        lastPreDrawX = Int.MIN_VALUE
        lastPreDrawY = Int.MIN_VALUE
        viewTreeObserver.addOnPreDrawListener(positionWatcher)
        GlassBackdropStore.addListener(this)
    }

    override fun onDetachedFromWindow() {
        GlassBackdropStore.removeListener(this)
        val observer = viewTreeObserver
        if (observer.isAlive) {
            observer.removeOnPreDrawListener(positionWatcher)
        }
        host = null
        backgroundView = null
        effectNode = null
        cachedEffect = null
        super.onDetachedFromWindow()
    }

    private fun findHost(): LiquidGlassHost? {
        var parentView: ViewParent? = parent
        while (parentView != null) {
            if (parentView is View) {
                LiquidGlassHost.find(parentView)?.let { return it }
                parentView = parentView.parent
            } else {
                break
            }
        }
        return null
    }

    internal fun onBackdropChanged() {
        invalidate()
    }

    private fun isLiquidEnabled(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && GlassBackdropStore.liquidEnabled

    private fun hasBackdrop(): Boolean {
        if (!GlassBackdropStore.hasBackgroundImage) return false
        val bitmap = GlassBackdropStore.backdropBitmap ?: return false
        return !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0
    }

    private fun isNight(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    override fun draw(canvas: Canvas) {
        if (!canvas.isHardwareAccelerated || !isLiquidEnabled()) {
            drawFallback(canvas)
            return
        }
        if (!alwaysGlass && !hasBackdrop()) {
            drawFallback(canvas)
            return
        }
        val w = width
        val h = height
        if (w <= 0 || h <= 0) {
            super.draw(canvas)
            return
        }
        val night = isNight()
        val radius = radius.coerceAtLeast(0f)
        val drewGlass = when {
            alwaysGlass && host?.hasSnapshot == true -> {
                drawRenderNodeGlass(canvas, w, h, radius, night)
            }
            hasBackdrop() -> drawRenderNodeGlass(canvas, w, h, radius, night)
            alwaysGlass -> drawSimpleGlass(canvas, w, h, radius, night)
            else -> false
        }
        if (!drewGlass) {
            drawFallback(canvas)
            return
        }
        super.draw(canvas)
    }

    /**
     * Self-contained glass for navigation surfaces when no background photo is applied:
     * a translucent surface-tinted pane with the same tint gradient and rim highlight.
     */
    private fun drawSimpleGlass(
        canvas: Canvas,
        w: Int,
        h: Int,
        radius: Float,
        night: Boolean
    ): Boolean {
        val surface = MaterialColors.getColor(
            this,
            com.google.android.material.R.attr.colorSurfaceContainerHigh
        )
        val alpha = if (night) 0xD0 else 0xD8
        simpleGlassPaint.color = (surface and 0x00FFFFFF) or (alpha shl 24)
        clipPath.reset()
        clipPath.addRoundRect(
            0f, 0f, w.toFloat(), h.toFloat(), radius, radius, Path.Direction.CW
        )
        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRoundRect(
            0f, 0f, w.toFloat(), h.toFloat(), radius, radius, simpleGlassPaint
        )
        ensureDressing(w, h, radius, night)
        drawDressing(canvas, w, h, radius)
        canvas.restoreToCount(save)
        return true
    }

    private fun drawRenderNodeGlass(
        canvas: Canvas,
        w: Int,
        h: Int,
        radius: Float,
        night: Boolean
    ): Boolean {
        val effect = ensureEffect(w, h, night) ?: return false
        val node = effectNode ?: run {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
            RenderNode("liquidGlassCard").also {
                it.setClipToBounds(true)
                effectNode = it
            }
        }
        if (!recordEffectNode(node, w, h, effect)) return false
        clipPath.reset()
        clipPath.addRoundRect(
            0f, 0f, w.toFloat(), h.toFloat(), radius, radius, Path.Direction.CW
        )
        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRenderNode(node)
        ensureDressing(w, h, radius, night)
        drawDressing(canvas, w, h, radius)
        canvas.restoreToCount(save)
        return true
    }

    private fun drawFallback(canvas: Canvas) {
        val w = width
        val h = height
        if (w > 0 && h > 0) {
            val r = radius.coerceAtLeast(0f)
            fallbackPaint.color = MaterialColors.getColor(this, fallbackColorAttr)
            canvas.drawRoundRect(0f, 0f, w.toFloat(), h.toFloat(), r, r, fallbackPaint)
            fallbackOutlinePaint.strokeWidth = resources.displayMetrics.density
            fallbackOutlinePaint.color = MaterialColors.getColor(
                this,
                com.google.android.material.R.attr.colorOutline
            )
            val inset = fallbackOutlinePaint.strokeWidth / 2f
            val strokeRadius = (r - inset).coerceAtLeast(0f)
            canvas.drawRoundRect(
                inset, inset, w - inset, h - inset,
                strokeRadius, strokeRadius, fallbackOutlinePaint
            )
        }
        super.draw(canvas)
    }

    private fun ensureEffect(w: Int, h: Int, night: Boolean): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val corner = radius.coerceAtLeast(0f)
        if (cachedEffect != null && effectWidth == w && effectHeight == h &&
            effectRadius == corner && effectNight == night
        ) {
            return cachedEffect
        }
        effectWidth = w
        effectHeight = h
        effectRadius = corner
        effectNight = night
        cachedEffect = buildGlassEffect(w, h, corner)
        return cachedEffect
    }

    private fun buildGlassEffect(w: Int, h: Int, corner: Float): RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val minSide = min(w, h).toFloat()
        // Keep the interior almost sharp so the magnification at the rim reads clearly.
        val blurPx = max(1.8f, minSide * 0.01f)
        val blur = try {
            RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
        } catch (_: Throwable) {
            return null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val shader = runtimeShader ?: RuntimeShader(LIQUID_GLASS_SHADER).also {
                    runtimeShader = it
                }
                shader.setFloatUniform("resolution", w.toFloat(), h.toFloat())
                shader.setFloatUniform("cornerRadius", corner)
                shader.setFloatUniform("borderInset", 0.07f * minSide)
                shader.setFloatUniform("mapBlur", max(0.035f * minSide, 1.5f * resources.displayMetrics.density))
                shader.setFloatUniform("dispScale", -0.33f * minSide)
                shader.setFloatUniform("chroma", 0.018f * minSide)
                val displacement = RenderEffect.createRuntimeShaderEffect(shader, "content")
                val saturation = RenderEffect.createColorFilterEffect(
                    ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.5f) })
                )
                return RenderEffect.createChainEffect(
                    saturation,
                    RenderEffect.createChainEffect(blur, displacement)
                )
            } catch (_: Throwable) {
                // Fall through to the plain frosted blur when AGSL is unavailable.
            }
        }
        return blur
    }

    private fun ensureDressing(w: Int, h: Int, radius: Float, night: Boolean) {
        if (dressingWidth == w && dressingHeight == h &&
            dressingRadius == radius && dressingNight == night &&
            dressingTintScale == glassTintScale
        ) {
            return
        }
        dressingWidth = w
        dressingHeight = h
        dressingRadius = radius
        dressingNight = night
        dressingTintScale = glassTintScale
        val density = resources.displayMetrics.density
        val tintScale = glassTintScale.coerceIn(0f, 2f)
        val tintTopAlpha = ((if (night) 46 else 20) * tintScale).toInt().coerceIn(0, 255)
        val tintBottomAlpha = ((if (night) 82 else 40) * tintScale).toInt().coerceIn(0, 255)
        tintPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(
                Color.argb(tintTopAlpha, 14, 14, 22),
                Color.argb(tintBottomAlpha, 14, 14, 22)
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        rimPaint.strokeWidth = max(1f, density * 0.5f)
        val rimTop = Color.argb(if (night) 104 else 132, 255, 255, 255)
        val rimMid = Color.argb(if (night) 24 else 44, 255, 255, 255)
        val rimLow = Color.argb(if (night) 30 else 52, 255, 255, 255)
        rimPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            intArrayOf(rimTop, rimMid, rimMid, rimLow),
            floatArrayOf(0f, 0.12f, 0.85f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun drawDressing(canvas: Canvas, w: Int, h: Int, radius: Float) {
        val wf = w.toFloat()
        val hf = h.toFloat()
        canvas.drawRoundRect(0f, 0f, wf, hf, radius, radius, tintPaint)
        val inset = rimPaint.strokeWidth / 2f
        val rimRadius = (radius - inset).coerceAtLeast(0f)
        canvas.drawRoundRect(
            inset, inset, wf - inset, hf - inset,
            rimRadius, rimRadius, rimPaint
        )
    }

    private fun recordEffectNode(
        node: RenderNode,
        w: Int,
        h: Int,
        effect: RenderEffect
    ): Boolean {
        var ok = true
        node.setPosition(0, 0, w, h)
        val canvas = node.beginRecording()
        try {
            if (alwaysGlass) {
                val liquidHost = host
                if (liquidHost == null || !liquidHost.hasSnapshot) {
                    ok = false
                } else {
                    getLocationInWindow(viewLocation)
                    liquidHost.rootView.getLocationInWindow(backgroundLocation)
                    val dx = (viewLocation[0] - backgroundLocation[0]).toFloat()
                    val dy = (viewLocation[1] - backgroundLocation[1]).toFloat()
                    canvas.translate(-dx, -dy)
                    canvas.drawRenderNode(liquidHost.backdropNode)
                }
            } else {
                val bitmap = GlassBackdropStore.backdropBitmap
                if (bitmap == null || bitmap.isRecycled || bitmap.width == 0 || bitmap.height == 0) {
                    ok = false
                } else {
                    val bg = backgroundView
                    val bgW: Float
                    val bgH: Float
                    var deltaX = 0f
                    var deltaY = 0f
                    if (bg != null && bg.width > 0 && bg.height > 0) {
                        bgW = bg.width.toFloat()
                        bgH = bg.height.toFloat()
                        getLocationInWindow(viewLocation)
                        bg.getLocationInWindow(backgroundLocation)
                        deltaX = (viewLocation[0] - backgroundLocation[0]).toFloat()
                        deltaY = (viewLocation[1] - backgroundLocation[1]).toFloat()
                    } else {
                        bgW = w.toFloat()
                        bgH = h.toFloat()
                    }
                    val bw = bitmap.width.toFloat()
                    val bh = bitmap.height.toFloat()
                    val scale = max(bgW / bw, bgH / bh)
                    val dx = (bgW - bw * scale) / 2f - deltaX
                    val dy = (bgH - bh * scale) / 2f - deltaY
                    glassMatrix.reset()
                    glassMatrix.postScale(scale, scale)
                    glassMatrix.postTranslate(dx, dy)
                    canvas.drawBitmap(bitmap, glassMatrix, glassPaint)
                    canvas.drawColor(GlassBackdropStore.scrimColor)
                }
            }
        } catch (_: Throwable) {
            ok = false
        } finally {
            node.endRecording()
        }
        if (!ok) return false
        return try {
            node.setRenderEffect(effect)
            true
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        private const val LIQUID_GLASS_SHADER = """
            uniform shader content;
            uniform float2 resolution;
            uniform float cornerRadius;
            uniform float borderInset;
            uniform float mapBlur;
            uniform float dispScale;
            uniform float chroma;

            float roundedRectSdf(float2 p, float2 halfSize, float r) {
                float2 q = abs(p) - halfSize + float2(r, r);
                return length(max(q, float2(0.0, 0.0))) + min(max(q.x, q.y), 0.0) - r;
            }

            half4 main(float2 coord) {
                float2 res = resolution;
                float2 p = coord - res * 0.5;
                float2 insetHalf = max(res * 0.5 - float2(borderInset), float2(0.0));
                float insetRadius = max(cornerRadius - borderInset, 2.0);
                float sdf = roundedRectSdf(p, insetHalf, insetRadius);
                float spread = max(mapBlur * 2.0, 1.0);
                float coverage = 1.0 - smoothstep(-spread, spread, sdf);
                float neutralMix = coverage * 0.93;

                float2 ramp = clamp(coord / res, float2(0.0, 0.0), float2(1.0, 1.0));
                float2 neutral = float2(0.502, 0.502);
                float2 map = mix(ramp, neutral, neutralMix);
                float2 delta = map - neutral;

                float s0 = dispScale;
                float s1 = dispScale + chroma;
                float s2 = dispScale + chroma * 2.0;
                float2 lo = float2(0.0, 0.0);
                float2 hi = res;

                float2 c0 = clamp(coord + delta * s0, lo, hi);
                float2 c1 = clamp(coord + delta * s1, lo, hi);
                float2 c2 = clamp(coord + delta * s2, lo, hi);

                float r = float(content.eval(c0).r);
                float g = float(content.eval(c1).g);
                float b = float(content.eval(c2).b);
                return half4(r, g, b, 1.0);
            }
        """.trimIndent()
    }
}

/**
 * Shared state for the glass surfaces: the selected background image, appearance flags and
 * scrim color. Kept in one place so every card reacts to appearance changes immediately.
 */
object GlassBackdropStore {
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<GlassCardView>()

    private var initialized = false
    private var loadedPath: String? = null
    private var generation = 0

    @Volatile
    var backdropBitmap: Bitmap? = null
        private set

    @Volatile
    var hasBackgroundImage: Boolean = false
        private set

    @Volatile
    var liquidEnabled: Boolean = true
        private set

    @Volatile
    var scrimColor: Int = 0
        private set

    fun update(context: Context, path: String?, scrimColor: Int, liquidEnabled: Boolean) {
        if (initialized && path == loadedPath) {
            val changed = this.scrimColor != scrimColor || this.liquidEnabled != liquidEnabled
            this.scrimColor = scrimColor
            this.liquidEnabled = liquidEnabled
            if (changed) notifyListeners()
            return
        }
        initialized = true
        loadedPath = path
        this.scrimColor = scrimColor
        this.liquidEnabled = liquidEnabled
        val requestGeneration = ++generation
        if (path == null) {
            hasBackgroundImage = false
            replaceBitmap(null)
            return
        }
        hasBackgroundImage = true
        replaceBitmap(null)
        val appContext = context.applicationContext
        executor.execute {
            val result = decodeBackdrop(path)
            mainHandler.post {
                if (requestGeneration != generation) {
                    result?.recycle()
                    return@post
                }
                replaceBitmap(result)
            }
        }
    }

    private fun decodeBackdrop(path: String): Bitmap? {
        val file = File(path)
        if (!file.isFile) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val maxDimension = 1024
            var sample = 1
            while (bounds.outWidth / sample > maxDimension ||
                bounds.outHeight / sample > maxDimension
            ) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(path, options)
        } catch (_: Throwable) {
            null
        }
    }

    private fun replaceBitmap(newBitmap: Bitmap?) {
        backdropBitmap = newBitmap
        notifyListeners()
    }

    fun addListener(view: GlassCardView) {
        if (!listeners.contains(view)) listeners.add(view)
        view.onBackdropChanged()
    }

    fun removeListener(view: GlassCardView) {
        listeners.remove(view)
    }

    fun notifyGlassChanged() {
        for (view in listeners) {
            view.onBackdropChanged()
        }
    }

    private fun notifyListeners() {
        for (view in listeners) {
            view.onBackdropChanged()
        }
    }
}
