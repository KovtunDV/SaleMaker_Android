package ru.kovtun.salemaker

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** Рамка области распознавания: затемнение, уголки и бегущая линия. */
class ScanOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val dim = Paint().apply { color = 0x88000000.toInt() }
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4CFFB0.toInt(); style = Paint.Style.STROKE; strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x884CFFB0.toInt(); style = Paint.Style.FILL
    }
    private val readLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF4D5E.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
    }

    private var phase = REST_PHASE
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2000
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    private val box = RectF()

    /**
     * Идёт ли считывание прямо сейчас. Линия бежит только во время сканирования:
     * в режиме «по тапу» — от тапа до конца цикла, в режиме текста — пока распознаётся строка.
     */
    var scanning: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) startRun() else stopRun()
        }

    /** 0 — узкая строка, 1 — широкий бар. */
    /** Множитель высоты зоны (0.5…2.0). */
    var sizeFactor: Float = 1f
        set(value) {
            if (field != value) {
                field = value
                recalc()
                invalidate()
            }
        }

    /** Режим текста: зона сжимается до одной строки. */
    var textMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                recalc()
                invalidate()
            }
        }

    /** Показывать красную линию считывания (режим текста). */
    var showReadLine: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var mode: Int = 0
        set(value) {
            if (field != value) {
                field = value
                recalc()
                invalidate()
            }
        }

    private fun startRun() {
        if (!animator.isStarted) animator.start()
        invalidate()
    }

    /** Остановка: линия (зелёная или красная) остаётся в середине зоны. */
    private fun stopRun() {
        if (animator.isStarted) animator.cancel()
        phase = REST_PHASE
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (scanning) startRun() else stopRun()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recalc()
    }

    private fun recalc() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val bw = w * if (mode == 0) 0.92f else 0.94f
        val base = when {
            textMode -> 0.07f
            mode == 0 -> 0.10f
            else -> 0.30f
        }
        val bh = h * base * sizeFactor
        val cx = w / 2f
        val cy = h * 0.42f
        box.set(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (box.isEmpty) return
        canvas.drawRect(0f, 0f, width.toFloat(), box.top, dim)
        canvas.drawRect(0f, box.bottom, width.toFloat(), height.toFloat(), dim)
        canvas.drawRect(0f, box.top, box.left, box.bottom, dim)
        canvas.drawRect(box.right, box.top, width.toFloat(), box.bottom, dim)

        val len = minOf(box.width(), box.height()) * 0.22f
        val r = 10f
        canvas.drawLine(box.left, box.top + r, box.left, box.top + len, frame)
        canvas.drawLine(box.left + r, box.top, box.left + len, box.top, frame)
        canvas.drawLine(box.right, box.top + r, box.right, box.top + len, frame)
        canvas.drawLine(box.right - r, box.top, box.right - len, box.top, frame)
        canvas.drawLine(box.left, box.bottom - r, box.left, box.bottom - len, frame)
        canvas.drawLine(box.left + r, box.bottom, box.left + len, box.bottom, frame)
        canvas.drawLine(box.right, box.bottom - r, box.right, box.bottom - len, frame)
        canvas.drawLine(box.right - r, box.bottom, box.right - len, box.bottom, frame)

        if (showReadLine) {
            // режим текста: красная линия бежит, пока идёт распознавание, иначе стоит по центру
            val y = if (scanning) box.top + box.height() * phase else box.centerY()
            canvas.drawLine(box.left - 6f, y, box.right + 6f, y, readLine)
            canvas.drawLine(box.left - 6f, y - 12f, box.left - 6f, y + 12f, readLine)
            canvas.drawLine(box.right + 6f, y - 12f, box.right + 6f, y + 12f, readLine)
        } else if (scanning) {
            // зелёная линия видна только во время активного считывания
            val y = box.top + box.height() * phase
            canvas.drawRect(box.left + 12f, y - 1.5f, box.right - 12f, y + 1.5f, line)
        }
    }

    private companion object {
        /** Позиция линии в покое — середина зоны сканирования. */
        const val REST_PHASE = 0.5f
    }
}
