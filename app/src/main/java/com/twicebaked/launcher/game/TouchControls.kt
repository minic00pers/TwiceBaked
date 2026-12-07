package com.twicebaked.launcher.game

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.twicebaked.plugin.VirtualPad
import kotlin.math.hypot
import kotlin.math.min

/**
 * Floating touch sticks, drawn over the game during waves.
 *
 * Touching one half of the screen drops a movement stick under the thumb; the other half
 * drops an attack-direction stick ([swapSides] flips them). Both feed [VirtualPad], so
 * Brotato sees a gamepad: the left stick moves, the right stick aims when the game's
 * "Manual aim" option is on. A pause button sits in the top-right corner.
 *
 * Outside waves ([active] false: menus, shop, level-ups, pause) every touch falls through
 * to the game, where it works as a tap.
 */
@SuppressLint("ViewConstructor")
class TouchControls(context: Context, private val swapSides: Boolean) : View(context) {

    private val dp = resources.displayMetrics.density
    private val baseRadius = 64 * dp
    private val knobRadius = 28 * dp
    private val pauseSize = 48 * dp
    private val margin = 20 * dp

    private class Stick(val axisX: Int, val axisY: Int, val color: Int) {
        var pointerId = -1
        var originX = 0f
        var originY = 0f
        var knobX = 0f
        var knobY = 0f
        val held get() = pointerId != -1
    }

    private val move = Stick(VirtualPad.AXIS_LEFT_X, VirtualPad.AXIS_LEFT_Y, Color.WHITE)
    private val aim = Stick(VirtualPad.AXIS_RIGHT_X, VirtualPad.AXIS_RIGHT_Y, Color.rgb(255, 140, 120))
    private var pausePointer = -1

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * dp }

    /** True while a wave is being played. */
    var active = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) releaseAll()
            invalidate()
        }

    private val pauseRect get() = RectF(width - margin - pauseSize, margin, width - margin, margin + pauseSize)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val anyHeld = move.held || aim.held || pausePointer != -1
        if (!active && !anyHeld) return false // let the game have it
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (!active) return true
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val x = e.getX(i)
                val y = e.getY(i)
                if (pauseRect.contains(x, y)) {
                    pausePointer = id
                } else {
                    val leftHalf = x < width / 2f
                    val stick = if (leftHalf != swapSides) move else aim
                    if (!stick.held) {
                        stick.pointerId = id
                        stick.originX = x; stick.originY = y
                        stick.knobX = x; stick.knobY = y
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                val id = e.getPointerId(i)
                for (stick in arrayOf(move, aim)) if (stick.pointerId == id) drag(stick, e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                if (id == pausePointer) {
                    pausePointer = -1
                    if (active && pauseRect.contains(e.getX(i), e.getY(i))) VirtualPad.tap(VirtualPad.BUTTON_START)
                }
                for (stick in arrayOf(move, aim)) if (stick.pointerId == id) release(stick)
            }
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
        invalidate()
        return true
    }

    private fun drag(stick: Stick, x: Float, y: Float) {
        val dx = x - stick.originX
        val dy = y - stick.originY
        val len = hypot(dx, dy)
        val scale = if (len > baseRadius) baseRadius / len else 1f
        stick.knobX = stick.originX + dx * scale
        stick.knobY = stick.originY + dy * scale
        // Brotato's stick actions have a 0.5 deadzone that it rescales from (like a real
        // pad: half a tilt does nothing). Start past it, so the stick responds from the
        // first few pixels and reaches full speed at the rim.
        val tilt = min(len / baseRadius, 1f)
        if (len < 1f || tilt < 0.08f) {
            send(stick, 0f, 0f)
        } else {
            val magnitude = 0.5f + 0.5f * tilt
            send(stick, dx / len * magnitude, dy / len * magnitude)
        }
    }

    private fun send(stick: Stick, x: Float, y: Float) {
        VirtualPad.axis(stick.axisX, x)
        VirtualPad.axis(stick.axisY, y)
    }

    private fun release(stick: Stick) {
        stick.pointerId = -1
        send(stick, 0f, 0f)
    }

    private fun releaseAll() {
        if (move.held) release(move)
        if (aim.held) release(aim)
        pausePointer = -1
    }

    override fun onDraw(canvas: Canvas) {
        if (!active) return
        for (stick in arrayOf(move, aim)) if (stick.held) {
            fill.color = stick.color; fill.alpha = 40
            stroke.color = stick.color; stroke.alpha = 120
            canvas.drawCircle(stick.originX, stick.originY, baseRadius, fill)
            canvas.drawCircle(stick.originX, stick.originY, baseRadius, stroke)
            fill.alpha = 150
            canvas.drawCircle(stick.knobX, stick.knobY, knobRadius, fill)
        }
        // Pause: a round button with two bars.
        val r = pauseRect
        fill.color = Color.BLACK; fill.alpha = if (pausePointer != -1) 140 else 80
        canvas.drawCircle(r.centerX(), r.centerY(), pauseSize / 2, fill)
        fill.color = Color.WHITE; fill.alpha = 200
        val barW = pauseSize * 0.12f
        val barH = pauseSize * 0.4f
        val gap = pauseSize * 0.1f
        canvas.drawRect(r.centerX() - gap - barW, r.centerY() - barH / 2, r.centerX() - gap, r.centerY() + barH / 2, fill)
        canvas.drawRect(r.centerX() + gap, r.centerY() - barH / 2, r.centerX() + gap + barW, r.centerY() + barH / 2, fill)
    }
}
