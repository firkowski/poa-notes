package app.poa.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import app.poa.R
import app.poa.core.Block
import app.poa.core.BlockType
import app.poa.core.Markdown
import app.poa.core.NoteNames
import app.poa.data.WidgetSettings
import app.poa.ui.RichTextStyler
import kotlin.math.roundToInt

/** What the widget has to show. */
sealed interface WidgetContent {
    data class Note(val text: String) : WidgetContent
    data class Message(val text: String, val opensSetup: Boolean) : WidgetContent
}

/** Builds the widget. Also used, with [interactive] off, for the live preview while customizing. */
class WidgetRenderer(private val context: Context, private val interactive: Boolean = true) {

    fun render(id: Int, settings: WidgetSettings, content: WidgetContent): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget)
        views.tint(R.id.widget_background, settings.background, settings.opacity / 100f)

        val titled = settings.showTitle && settings.path.isNotEmpty()
        views.setViewVisibility(R.id.widget_header, if (titled) View.VISIBLE else View.GONE)
        views.setViewPadding(R.id.widget_content, 0, if (titled) 0 else dp(10), 0, 0)
        views.setTextViewText(R.id.widget_title, NoteNames.title(settings.path))
        views.setTextColor(R.id.widget_title, settings.textColor)
        views.setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, settings.textSize.toFloat())
        views.setInt(R.id.widget_title, "setGravity", settings.align.gravity)

        val message = when (content) {
            is WidgetContent.Message -> content.text
            is WidgetContent.Note -> {
                val rows = rows(settings, content.text)
                views.setRemoteAdapter(R.id.widget_list, rows.build())
                if (count == 0) context.getString(R.string.widget_empty) else null
            }
        }
        views.setViewVisibility(R.id.widget_list, if (message == null) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_message, if (message == null) View.GONE else View.VISIBLE)
        views.setTextViewText(R.id.widget_message, message.orEmpty())
        views.setTextColor(R.id.widget_message, settings.fadedText(0.7f))
        views.setTextViewTextSize(R.id.widget_message, TypedValue.COMPLEX_UNIT_SP, settings.textSize.toFloat())

        val adds = settings.showAdd && content is WidgetContent.Note
        views.setViewVisibility(R.id.widget_add, if (adds) View.VISIBLE else View.GONE)
        views.tint(R.id.widget_add, settings.textColor, 1f)
        // As wide as the button on the other side, or a centered title would be off.
        val start = if (adds && settings.align == WidgetSettings.Align.CENTER) 52f else 14f
        views.setViewLayoutMargin(R.id.widget_title, RemoteViews.MARGIN_START, start, TypedValue.COMPLEX_UNIT_DIP)
        views.setViewLayoutMargin(R.id.widget_title, RemoteViews.MARGIN_END, if (adds) 0f else 14f, TypedValue.COMPLEX_UNIT_DIP)
        val corner = adds && !titled
        views.setViewVisibility(R.id.widget_add_corner, if (corner) View.VISIBLE else View.GONE)
        views.tint(R.id.widget_add_corner, settings.textColor, 1f)
        // Solid, as it lies on top of the text.
        val circle = ColorUtils.blendARGB(settings.background, settings.textColor, 0.2f)
        views.setColorStateList(R.id.widget_add_corner, "setBackgroundTintList", ColorStateList.valueOf(circle))
        // Room for the scrollbar beside the text, and for the last rows to scroll out from under the button.
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        views.setViewPadding(R.id.widget_list, if (rtl) dp(6) else 0, 0, if (rtl) 0 else dp(6), dp(if (corner) 44 else 2))

        if (interactive) {
            val setup = content is WidgetContent.Message && content.opensSetup
            views.setOnClickPendingIntent(R.id.widget_root, if (setup) setupIntent(id) else openIntent(id, settings.path))
            for (button in listOf(R.id.widget_add, R.id.widget_add_corner)) {
                views.setOnClickPendingIntent(button, addIntent(id, settings.path))
            }
            views.setPendingIntentTemplate(R.id.widget_list, rowTemplate(id))
        }
        return views
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()

    private var count = 0

    private fun rows(settings: WidgetSettings, text: String): RemoteViews.RemoteCollectionItems.Builder {
        val items = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(ROW_LAYOUTS)
        val styler = RichTextStyler(settings.textColor, settings.monospace)
        var characters = 0
        count = 0
        for (block in Markdown.parse(text, MAX_ROWS + 1)) {
            if (settings.hideDone && block.type == BlockType.TASK && block.checked) continue
            characters += block.content.text.length
            // A widget update has to fit through a size-limited channel to the launcher.
            if (count == MAX_ROWS || characters > MAX_CHARACTERS) {
                items.addItem(count.toLong(), textRow(settings, context.getString(R.string.widget_truncated), 0, 0.6f))
                count++
                break
            }
            items.addItem(count.toLong(), row(settings, styler, block))
            count++
        }
        return items
    }

    private fun row(settings: WidgetSettings, styler: RichTextStyler, block: Block): RemoteViews = when (block.type) {
        BlockType.TASK -> RemoteViews(context.packageName, R.layout.widget_row_task).apply {
            setImageViewResource(R.id.row_check, if (block.checked) R.drawable.ic_check_box else R.drawable.ic_check_box_blank)
            tint(R.id.row_check, settings.textColor, if (block.checked) DONE_ALPHA else 1f)
            setContentDescription(
                R.id.row_check,
                context.getString(if (block.checked) R.string.mark_not_done else R.string.mark_done, block.content.text),
            )
            setText(settings, styler.style(block), if (block.checked) DONE_ALPHA else 1f)
            indent(block.level)
            setOnClickFillInIntent(
                R.id.row_check,
                Intent().putExtra(WidgetClickActivity.EXTRA_TASK_LINE, block.line)
                    .putExtra(WidgetClickActivity.EXTRA_TASK_SOURCE, block.source)
                    .putExtra(WidgetClickActivity.EXTRA_PATH, settings.path),
            )
            opensNote(settings.path)
        }
        BlockType.BULLET, BlockType.ORDERED -> RemoteViews(context.packageName, R.layout.widget_row_list).apply {
            setTextViewText(R.id.row_marker, block.marker)
            setTextColor(R.id.row_marker, settings.fadedText(0.7f))
            setTextViewTextSize(R.id.row_marker, TypedValue.COMPLEX_UNIT_SP, settings.textSize.toFloat())
            setText(settings, styler.style(block), 1f)
            indent(block.level)
            opensNote(settings.path)
        }
        BlockType.RULE -> RemoteViews(context.packageName, R.layout.widget_row_rule).apply {
            tint(R.id.row_rule, settings.textColor, 0.3f)
            opensNote(settings.path)
        }
        BlockType.QUOTE -> textRow(settings, styler.style(block), block.level, 0.75f)
        else -> textRow(settings, styler.style(block), 0, 1f)
    }

    private fun textRow(settings: WidgetSettings, text: CharSequence, level: Int, alpha: Float) =
        RemoteViews(context.packageName, R.layout.widget_row_text).apply {
            setText(settings, text, alpha)
            indent(level)
            opensNote(settings.path)
        }

    private fun RemoteViews.setText(settings: WidgetSettings, text: CharSequence, alpha: Float) {
        setTextViewText(R.id.row_text, text)
        setTextColor(R.id.row_text, settings.fadedText(alpha))
        setTextViewTextSize(R.id.row_text, TypedValue.COMPLEX_UNIT_SP, settings.textSize.toFloat())
        setInt(R.id.row_text, "setGravity", settings.align.gravity)
    }

    private fun RemoteViews.tint(view: Int, color: Int, alpha: Float) {
        setInt(view, "setColorFilter", color)
        setInt(view, "setImageAlpha", (alpha * 255).roundToInt())
    }

    private fun RemoteViews.indent(level: Int) =
        setViewLayoutMargin(R.id.row_content, RemoteViews.MARGIN_START, level * 18f, TypedValue.COMPLEX_UNIT_DIP)

    private fun RemoteViews.opensNote(path: String) =
        setOnClickFillInIntent(R.id.row_root, Intent().putExtra(WidgetClickActivity.EXTRA_PATH, path))

    private fun clickIntent(id: Int, path: String?) = Intent(context, WidgetClickActivity::class.java)
        .setData(Uri.parse("poa:widget/$id/${if (path == null) "row" else "open"}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        .apply { if (path != null) putExtra(WidgetClickActivity.EXTRA_PATH, path) }

    private fun openIntent(id: Int, path: String) = PendingIntent.getActivity(
        context, id, clickIntent(id, path), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Mutable because each row fills in its own line; the target is fixed and not exported. */
    private fun rowTemplate(id: Int) = PendingIntent.getActivity(
        context, id, clickIntent(id, null), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    private fun addIntent(id: Int, path: String) = PendingIntent.getActivity(
        context, id, AddItemActivity.intent(context, id, path), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun setupIntent(id: Int) = PendingIntent.getActivity(
        context, id, WidgetConfigActivity.intent(context, id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val ROW_LAYOUTS = 4
        const val MAX_ROWS = 250
        const val MAX_CHARACTERS = 30_000
        private const val DONE_ALPHA = 0.5f
    }
}
