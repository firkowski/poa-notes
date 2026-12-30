package app.poa.ui

import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableString
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.view.View
import app.poa.core.Block
import app.poa.core.BlockType
import app.poa.core.RichText
import app.poa.core.Style
import androidx.core.graphics.ColorUtils

/**
 * Turns parsed Markdown into styled text. Shared by the reading view and the widget; without
 * [onLink] it uses only spans that can cross into the launcher's process.
 */
class RichTextStyler(
    private val textColor: Int,
    private val monospace: Boolean = false,
    private val linkColor: Int? = null,
    private val onLink: ((target: String, isNote: Boolean) -> Unit)? = null,
) {
    fun style(block: Block): CharSequence {
        val text = SpannableString(block.content.text)
        val all = 0 to text.length
        when (block.type) {
            BlockType.HEADING -> {
                text.add(StyleSpan(Typeface.BOLD), all)
                text.add(RelativeSizeSpan(HEADING_SIZES[(block.level - 1).coerceIn(0, 5)]), all)
            }
            BlockType.QUOTE -> text.add(StyleSpan(Typeface.ITALIC), all)
            BlockType.TASK -> if (block.checked) text.add(StrikethroughSpan(), all)
            else -> Unit
        }
        if (monospace || block.type == BlockType.CODE || block.type == BlockType.TABLE) {
            text.add(TypefaceSpan("monospace"), all)
        }
        applyInline(text, block.content)
        return text
    }

    private fun applyInline(text: Spannable, rich: RichText) {
        for (span in rich.spans) {
            val range = span.start to span.end
            when (span.style) {
                Style.BOLD -> text.add(StyleSpan(Typeface.BOLD), range)
                Style.ITALIC -> text.add(StyleSpan(Typeface.ITALIC), range)
                Style.STRIKE -> text.add(StrikethroughSpan(), range)
                Style.HIGHLIGHT -> text.add(BackgroundColorSpan(0x66F5C542), range)
                Style.CODE -> {
                    text.add(TypefaceSpan("monospace"), range)
                    text.add(BackgroundColorSpan(ColorUtils.setAlphaComponent(textColor, 0x22)), range)
                }
                Style.TAG -> text.add(ForegroundColorSpan(linkColor ?: ColorUtils.setAlphaComponent(textColor, 0xB0)), range)
                Style.LINK, Style.WIKILINK -> if (onLink == null) text.add(UnderlineSpan(), range) else {
                    text.add(Link(span.target.orEmpty(), span.style == Style.WIKILINK), range)
                }
            }
        }
    }

    private fun Spannable.add(what: Any, range: Pair<Int, Int>) {
        if (range.second > range.first) setSpan(what, range.first, range.second, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private inner class Link(private val target: String, private val isNote: Boolean) : ClickableSpan() {
        override fun onClick(widget: View) = onLink?.invoke(target, isNote) ?: Unit

        override fun updateDrawState(paint: TextPaint) {
            paint.color = linkColor ?: textColor
            paint.isUnderlineText = !isNote
        }
    }

    companion object {
        private val HEADING_SIZES = floatArrayOf(1.5f, 1.3f, 1.15f, 1.05f, 1f, 1f)
    }
}
