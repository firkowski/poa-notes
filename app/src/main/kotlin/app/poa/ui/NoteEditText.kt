package app.poa.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.text.Editable
import android.text.Layout
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.appcompat.widget.AppCompatEditText
import kotlin.math.abs

/** A text field whose [TaskBox]es can be tapped, and whose cursor never ends up inside a [Marker]. */
class NoteEditText(context: Context, attributes: AttributeSet) : AppCompatEditText(context, attributes) {
    /** An editable field always has text once it is built; only the platform's signature says otherwise. */
    val content: Editable get() = text!!

    var onToggle: ((TaskBox) -> Unit)? = null
    var onSelect: (() -> Unit)? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var pressed: TaskBox? = null
    private var downX = 0f
    private var downY = 0f
    private var cursor = 0

    private var drawing = false

    override fun onDraw(canvas: Canvas) {
        drawing = true
        super.onDraw(canvas)
        drawing = false
    }

    /** Text fields cut their text off at the padding. This one shows it there, behind the format bar. */
    override fun getExtendedPaddingBottom(): Int = if (drawing) 0 else super.getExtendedPaddingBottom()

    @SuppressLint("ClickableViewAccessibility") // The task button does the same for screen readers.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = boxAt(event.x, event.y)
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_MOVE -> if (abs(event.x - downX) > slop || abs(event.y - downY) > slop) pressed = null
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> pressed = null
            MotionEvent.ACTION_UP -> {
                val box = pressed
                pressed = null
                if (box != null && event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()) {
                    // The field must not take this as a tap, which would move the cursor and open the keyboard.
                    val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                    super.onTouchEvent(cancel)
                    cancel.recycle()
                    onToggle?.invoke(box)
                    return true
                }
                return super.onTouchEvent(event).also { moveBehindMarker() }
            }
        }
        return super.onTouchEvent(event)
    }

    /** A tap on or before a bullet means the start of its text; typing before the bullet would break the list. */
    private fun moveBehindMarker() {
        val text = text ?: return
        val at = selectionStart
        if (at < 0 || at != selectionEnd) return
        val lineStart = text.lastIndexOf('\n', at - 1) + 1
        val lineEnd = text.indexOf('\n', at).let { if (it < 0) text.length else it }
        val end = text.getSpans(lineStart, lineEnd, Marker::class.java).maxOfOrNull(text::getSpanEnd) ?: return
        if (at < end && end <= lineEnd) setSelection(end)
    }

    /** The box at a point. The space beside it, out to the edge of the screen, counts too. */
    private fun boxAt(x: Float, y: Float): TaskBox? {
        val layout = layout ?: return null
        val text = text ?: return null
        val vertical = y.toInt() - totalPaddingTop + scrollY
        if (vertical < 0 || vertical >= layout.height) return null
        val line = layout.getLineForVertical(vertical)
        val from = layout.getLineStart(line)
        val box = text.getSpans(from, layout.getLineEnd(line), TaskBox::class.java)
            .firstOrNull { text.getSpanStart(it) >= from } ?: return null
        val edge = layout.getPrimaryHorizontal(text.getSpanEnd(box))
        val horizontal = x - totalPaddingLeft + scrollX
        val leftToRight = layout.getParagraphDirection(line) == Layout.DIR_LEFT_TO_RIGHT
        return box.takeIf { if (leftToRight) horizontal < edge else horizontal > edge }
    }

    override fun onSelectionChanged(start: Int, end: Int) {
        super.onSelectionChanged(start, end)
        onSelect?.invoke()
        val text = text ?: return
        val before = cursor
        cursor = end
        if (start != end || start < 0) return
        val marker = text.getSpans(start, start, Marker::class.java)
            .firstOrNull { text.getSpanStart(it) < start && start < text.getSpanEnd(it) } ?: return
        // Keyboards that move the cursor one character at a time have to be able to get past it.
        setSelection(if (before == text.getSpanEnd(marker)) text.getSpanStart(marker) else text.getSpanEnd(marker))
    }
}
