package app.poa.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Spanned
import android.text.style.ReplacementSpan
import app.poa.R

/** Draws a list marker as what it stands for. The text underneath stays Markdown. */
abstract class Marker(private val width: Float) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, metrics: Paint.FontMetricsInt?): Int {
        // Without this, a line holding nothing but the marker would have no height.
        if (metrics != null) paint.getFontMetricsInt(metrics)
        return (paint.textSize * width).toInt()
    }

    final override fun draw(
        canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint,
    ) = draw(canvas, x + paint.textSize * width / 2, y + (paint.ascent() + paint.descent()) / 2, paint.textSize)

    protected abstract fun draw(canvas: Canvas, centerX: Float, centerY: Float, textSize: Float)

    companion object {
        /** Start of the marker that ends at [end], or -1. */
        fun endingAt(text: Spanned, end: Int): Int =
            text.getSpans(end - 1, end, Marker::class.java).firstOrNull { text.getSpanEnd(it) == end }
                ?.let(text::getSpanStart) ?: -1
    }
}

/** The space before a nested item. As text, a tab would be only a few pixels wide. */
class Indent(val columns: Int) : Marker(columns * 0.375f) {
    override fun draw(canvas: Canvas, centerX: Float, centerY: Float, textSize: Float) = Unit
}

/** A task such as `- [ ] `. */
class TaskBox(context: Context, val checked: Boolean, color: Int) : Marker(1.5f) {
    private val icon = context.getDrawable(if (checked) R.drawable.ic_check_box else R.drawable.ic_check_box_blank)!!
        .mutate().apply { setTint(color) }

    init {
        contentDescription = context.getString(if (checked) R.string.task_done else R.string.task_open)
    }

    override fun draw(canvas: Canvas, centerX: Float, centerY: Float, textSize: Float) {
        // The icon has some empty space around the box itself.
        val size = (textSize * 1.35f).toInt()
        val left = (centerX - size / 2f).toInt()
        val top = (centerY - size / 2f).toInt()
        icon.setBounds(left, top, left + size, top + size)
        icon.draw(canvas)
    }
}

/** A plain list item: `- `, `* ` or `+ `. */
class Bullet(color: Int) : Marker(1f) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    init {
        contentDescription = "•"
    }

    override fun draw(canvas: Canvas, centerX: Float, centerY: Float, textSize: Float) =
        canvas.drawCircle(centerX, centerY, textSize * 0.16f, fill)
}
