package com.tubeflow.app.ui.appearance

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.widget.ImageView
import androidx.core.graphics.ColorUtils
import coil3.load
import coil3.request.crossfade
import com.google.android.material.color.MaterialColors
import com.tubeflow.app.data.settings.AppSettings
import com.tubeflow.app.ui.widget.GlassBackdropStore
import java.io.File

/**
 * Renders the optional app background image and its readability scrim. Blur is applied
 * with RenderEffect on Android 12+ and keeps the image edges filled by slightly scaling
 * the ImageView.
 */
class AppBackgroundController(
    private val root: View,
    private val imageView: ImageView,
    private val scrimView: View
) {
    private var loadedPath: String? = null
    private var lastBlurEnabled: Boolean? = null
    private var lastBlurStrength: Int? = null

    fun render(settings: AppSettings) {
        val path = settings.backgroundImagePath?.takeIf { it.isNotBlank() && File(it).isFile }
        val hasImage = path != null

        if (path != loadedPath) {
            loadedPath = path
            if (path == null) {
                imageView.setImageDrawable(null)
            } else {
                imageView.load(File(path)) {
                    crossfade(false)
                }
            }
        }

        imageView.visibility = if (hasImage) View.VISIBLE else View.GONE
        scrimView.visibility = if (hasImage) View.VISIBLE else View.GONE
        if (!hasImage) {
            GlassBackdropStore.update(root.context, null, 0, settings.liquidGlassEnabled)
            resetBlur()
            return
        }

        val surface = MaterialColors.getColor(
            root,
            com.google.android.material.R.attr.colorSurface
        )
        val isNight = (root.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val scrimAlpha = if (isNight) 0.56f else 0.64f
        val scrimColor = ColorUtils.setAlphaComponent(surface, (scrimAlpha * 255f).toInt())
        scrimView.setBackgroundColor(scrimColor)
        GlassBackdropStore.update(root.context, path, scrimColor, settings.liquidGlassEnabled)

        applyBlur(settings.blurBackground, settings.blurStrength.coerceIn(0, 100))
    }

    private fun applyBlur(enabled: Boolean, strength: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (enabled == lastBlurEnabled && strength == lastBlurStrength) return
        lastBlurEnabled = enabled
        lastBlurStrength = strength
        if (enabled && strength > 0) {
            val density = root.resources.displayMetrics.density
            val radius = (strength / 100f) * 30f * density
            imageView.setRenderEffect(
                RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            )
            imageView.scaleX = 1.04f
            imageView.scaleY = 1.04f
        } else {
            imageView.setRenderEffect(null)
            imageView.scaleX = 1f
            imageView.scaleY = 1f
        }
    }

    private fun resetBlur() {
        lastBlurEnabled = null
        lastBlurStrength = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            imageView.setRenderEffect(null)
        }
        imageView.scaleX = 1f
        imageView.scaleY = 1f
    }
}
