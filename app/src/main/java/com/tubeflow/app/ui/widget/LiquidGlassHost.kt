package com.tubeflow.app.ui.widget

import android.graphics.RenderNode
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import com.google.android.material.color.MaterialColors
import java.util.WeakHashMap

/**
 * Records a hardware display list of the activity content that sits behind the floating
 * glass surfaces. The navigation glass references this RenderNode and applies its own
 * displacement/chromatic shader, so it refracts the live UI behind it.
 *
 * Direct [GlassCardView] children of the root (navigation and mini player) are skipped to
 * avoid recursive glass capture.
 */
class LiquidGlassHost(val rootView: ViewGroup) {

    private val snapshotNode = RenderNode("liquidGlassBackdrop")
    private val rootLocation = IntArray(2)
    private val childLocation = IntArray(2)
    private var drawListener: ViewTreeObserver.OnDrawListener? = null
    private var attached = false

    var hasSnapshot: Boolean = false
        private set

    val backdropNode: RenderNode
        get() = snapshotNode

    fun attach() {
        if (attached) return
        attached = true
        register(rootView, this)
        try {
            snapshotNode.setClipToBounds(true)
        } catch (_: Throwable) {
        }
        val listener = ViewTreeObserver.OnDrawListener { recordSnapshot() }
        drawListener = listener
        rootView.viewTreeObserver.addOnDrawListener(listener)
    }

    fun detach() {
        if (!attached) return
        attached = false
        unregister(rootView)
        val listener = drawListener
        drawListener = null
        if (listener != null) {
            val vto = rootView.viewTreeObserver
            if (vto.isAlive) {
                try {
                    vto.removeOnDrawListener(listener)
                } catch (_: Throwable) {
                }
            }
        }
        hasSnapshot = false
    }

    private fun recordSnapshot() {
        if (!attached) return
        if (!GlassBackdropStore.liquidEnabled) return
        val width = rootView.width
        val height = rootView.height
        if (width <= 0 || height <= 0) return
        snapshotNode.setPosition(0, 0, width, height)
        val canvas = snapshotNode.beginRecording()
        try {
            canvas.drawColor(
                MaterialColors.getColor(
                    rootView,
                    com.google.android.material.R.attr.colorSurface
                )
            )
            rootView.getLocationInWindow(rootLocation)
            for (index in 0 until rootView.childCount) {
                val child = rootView.getChildAt(index)
                if (child.visibility != View.VISIBLE) continue
                if (child is GlassCardView) continue
                canvas.save()
                child.getLocationInWindow(childLocation)
                canvas.translate(
                    (childLocation[0] - rootLocation[0]).toFloat(),
                    (childLocation[1] - rootLocation[1]).toFloat()
                )
                canvas.clipRect(0f, 0f, child.width.toFloat(), child.height.toFloat())
                child.draw(canvas)
                canvas.restore()
            }
        } catch (_: Throwable) {
        } finally {
            snapshotNode.endRecording()
        }
        if (!hasSnapshot) {
            hasSnapshot = true
            GlassBackdropStore.notifyGlassChanged()
        }
    }

    companion object {
        private val hosts = WeakHashMap<View, LiquidGlassHost>()

        private fun register(root: View, host: LiquidGlassHost) {
            hosts[root] = host
        }

        private fun unregister(root: View) {
            hosts.remove(root)
        }

        fun find(view: View): LiquidGlassHost? = hosts[view]
    }
}
