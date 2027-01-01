package com.tubeflow.app.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.min

/**
 * Hosts the floating navigation pill's selected-item lens.
 *
 * Taps still go to the buttons and change destinations normally. Horizontal drags are
 * intercepted in [dispatchTouchEvent]: the button press is cancelled, the lens follows
 * the finger at a slower parallax rate without changing tabs, and on release it springs
 * back to the currently selected button.
 */
class LiquidNavBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    /** Invoked when a drag is released over a different tab. */
    var onTabPicked: ((Int) -> Unit)? = null

    private var indicator: View? = null
    private var buttons: List<View> = emptyList()
    private var selectedIndex = 0
    private var laidOut = false
    private var targetTranslationX = 0f
    private var frameScheduled = false

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    private val followFrame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            val view = indicator ?: return
            if (!dragging) return
            val current = view.translationX
            val delta = targetTranslationX - current
            val next = if (abs(delta) <= 0.1f) {
                targetTranslationX
            } else {
                current + delta * FOLLOW_RATE
            }
            view.translationX = next
            val stretch = min(abs(delta) / (width.coerceAtLeast(1) * 8f), 0.08f)
            view.scaleX = 1f + stretch
            view.scaleY = 1f - stretch * 0.6f
            // Force the glass to re-sample the live backdrop every frame so its
            // refraction/reflection stays in sync while it moves.
            view.invalidate()
            if (abs(targetTranslationX - next) > 0.1f) scheduleFollow()
        }
    }

    fun bind(indicator: View, buttons: List<View>) {
        indicator.animate().cancel()
        this.indicator = indicator
        this.buttons = buttons
        laidOut = false
        if (buttons.isNotEmpty()) {
            selectedIndex = selectedIndex.coerceIn(0, buttons.lastIndex)
        }
        requestLayout()
    }

    fun setSelectedIndex(index: Int, animate: Boolean = true) {
        if (index !in buttons.indices) return
        // A drop already selected and started animating this tab; keep that motion going.
        if (laidOut && index == selectedIndex) return
        val changed = index != selectedIndex
        selectedIndex = index
        if (!laidOut) return
        val target = targetPosition(index)
        val view = indicator ?: return
        if (dragging) return
        view.animate().cancel()
        if (animate && changed) {
            view.animate()
                .translationX(target)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(SELECT_DURATION_MS)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        } else {
            view.translationX = target
            view.scaleX = 1f
            view.scaleY = 1f
        }
    }

    private fun targetPosition(index: Int): Float {
        val indicator = indicator ?: return 0f
        val button = buttons.getOrNull(index) ?: return 0f
        val parent = button.parent as? View
        val offsetInBar = (parent?.left ?: 0) + button.left
        return offsetInBar + (button.width - indicator.width) / 2f - indicator.left
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (buttons.isEmpty() || indicator == null) return
        if (buttons.any { it.width == 0 } || indicator!!.width == 0) return
        laidOut = true
        val target = targetPosition(selectedIndex)
        if (!dragging) {
            indicator?.animate()?.cancel()
            indicator?.translationX = target
            indicator?.scaleX = 1f
            indicator?.scaleY = 1f
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (indicator == null || buttons.isEmpty()) return super.dispatchTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                indicator?.animate()?.cancel()
                return super.dispatchTouchEvent(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                        dragging = true
                        cancelChildPress(ev)
                        parent?.requestDisallowInterceptTouchEvent(true)
                        beginDrag()
                        updateDrag(ev.x)
                        return true
                    }
                    return super.dispatchTouchEvent(ev)
                }
                updateDrag(ev.x)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    dragging = false
                    releaseDrag(ev.x)
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    releaseDrag(downX)
                    return true
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (dragging) {
                    dragging = false
                    releaseDrag(downX)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun cancelChildPress(ev: MotionEvent) {
        val cancel = MotionEvent.obtain(ev)
        cancel.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun beginDrag() {
        val view = indicator ?: return
        view.animate().cancel()
        targetTranslationX = view.translationX
        view.scaleX = 1f
        view.scaleY = 1f
    }

    private fun dragTargetFor(x: Float): Float {
        val view = indicator ?: return 0f
        val maxX = (width - view.width).coerceAtLeast(0).toFloat()
        // The lens settles exactly under the finger; the frame callback below closes
        // 80% of the remaining distance each frame so motion trails slightly while moving.
        return (x - view.width / 2f - view.left).coerceIn(0f, maxX)
    }

    private fun updateDrag(x: Float) {
        targetTranslationX = dragTargetFor(x)
        scheduleFollow()
    }

    private fun scheduleFollow() {
        if (!frameScheduled && dragging) {
            frameScheduled = true
            Choreographer.getInstance().postFrameCallback(followFrame)
        }
    }

    private fun stopFollow() {
        Choreographer.getInstance().removeFrameCallback(followFrame)
        frameScheduled = false
    }

    private fun nearestIndexTo(x: Float): Int {
        var bestIndex = selectedIndex
        var bestDistance = Float.MAX_VALUE
        buttons.forEachIndexed { index, button ->
            val parent = button.parent as? View
            val center = (parent?.left ?: 0) + button.left + button.width / 2f
            val distance = kotlin.math.abs(center - x)
            if (distance < bestDistance) {
                bestDistance = distance
                bestIndex = index
            }
        }
        return bestIndex
    }

    private fun releaseDrag(x: Float) {
        stopFollow()
        val view = indicator ?: return
        val targetIndex = nearestIndexTo(x)
        val changed = targetIndex != selectedIndex
        selectedIndex = targetIndex
        val target = targetPosition(targetIndex)
        view.animate()
            .translationX(target)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(RELEASE_DURATION_MS)
            .setInterpolator(OvershootInterpolator(1.1f))
            .start()
        if (changed) {
            onTabPicked?.invoke(targetIndex)
        }
    }

    private companion object {
        /** Per-frame catch-up rate: the lens closes 80% of the remaining gap each frame. */
        const val FOLLOW_RATE = 0.8f
        const val SELECT_DURATION_MS = 240L
        const val RELEASE_DURATION_MS = 320L
    }
}
