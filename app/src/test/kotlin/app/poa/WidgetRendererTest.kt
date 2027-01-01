package app.poa

import android.app.Application
import android.appwidget.AppWidgetHostView
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.Parcel
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ListView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.poa.data.WidgetSettings
import app.poa.widget.AddItemActivity
import app.poa.widget.WidgetContent
import app.poa.widget.WidgetRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class WidgetRendererTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun show(settings: WidgetSettings, text: String, name: String? = null): AppWidgetHostView {
        val views = WidgetRenderer(context).render(1, settings.copy(path = "Lists/Weekend.md"), WidgetContent.Note(text))
        val host = AppWidgetHostView(context)
        // Robolectric stubs updateAppWidget, so this does what the real one does.
        host.addView(sendToLauncher(views).apply(context, host))
        shadowOf(Looper.getMainLooper()).idle()
        val size = View.MeasureSpec.makeMeasureSpec(560, View.MeasureSpec.EXACTLY)
        host.measure(size, size)
        host.layout(0, 0, 560, 560)
        if (name != null) {
            val bitmap = Bitmap.createBitmap(560, 560, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).run {
                drawColor(Color.rgb(90, 140, 170))
                host.draw(this)
            }
            File("build/widget-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return host
    }

    /** Real widgets reach the launcher as bytes, which not every kind of styling survives. */
    private fun sendToLauncher(views: RemoteViews): RemoteViews {
        val parcel = Parcel.obtain()
        views.writeToParcel(parcel, 0)
        parcel.setDataPosition(0)
        return RemoteViews.CREATOR.createFromParcel(parcel).also { parcel.recycle() }
    }

    private fun rows(host: View): List<ViewGroup> = host.findViewById<ListView>(R.id.widget_list).let { list ->
        (0 until list.childCount).map { list.getChildAt(it) as ViewGroup }
    }

    private fun text(row: View) = row.findViewById<TextView>(R.id.row_text)

    @Test fun `renders markdown`() {
        val host = show(WidgetSettings(), SAMPLE, "dark")
        assertEquals("Weekend", host.findViewById<TextView>(R.id.widget_title).text.toString())
        val rows = rows(host)
        assertEquals(listOf("Plan", "Water the plants", "Bike repair", "Front tyre"), rows.take(4).map { text(it).text.toString() })
        assertTrue((text(rows[0]).text as Spanned).getSpans(0, 4, StyleSpan::class.java).isNotEmpty())
    }

    @Test fun `applies the chosen look`() {
        val host = show(
            WidgetSettings(
                background = Color.rgb(255, 244, 199), opacity = 40, textColor = Color.BLACK, textSize = 20,
                align = WidgetSettings.Align.CENTER, showTitle = false, hideDone = true, showAdd = false, monospace = true,
            ),
            SAMPLE, "light",
        )
        assertEquals(View.GONE, host.findViewById<View>(R.id.widget_header).visibility)
        assertEquals(View.GONE, host.findViewById<View>(R.id.widget_add_corner).visibility)
        assertEquals(102, host.findViewById<ImageView>(R.id.widget_background).imageAlpha)
        val rows = rows(host)
        assertEquals(listOf("Plan", "Bike repair"), rows.take(2).map { text(it).text.toString() })
        assertEquals(Color.BLACK, text(rows[0]).currentTextColor)
        assertEquals(40f, text(rows[0]).textSize)
    }

    @Test fun `the add button sits by the title, or in the corner without one`() {
        fun buttons(settings: WidgetSettings, content: WidgetContent = WidgetContent.Note("")): List<View> {
            val host = WidgetRenderer(context).render(1, settings.copy(path = "a.md"), content).apply(context, AppWidgetHostView(context))
            return listOf(R.id.widget_add, R.id.widget_add_corner).map { host.findViewById<View>(it) }.filter(::visible)
        }
        for ((showTitle, id) in listOf(true to R.id.widget_add, false to R.id.widget_add_corner)) {
            val button = buttons(WidgetSettings(showTitle = showTitle)).single()
            assertEquals(id, button.id)
            button.performClick()
            val started = shadowOf(context).nextStartedActivity
            assertEquals(AddItemActivity::class.java.name, started.component!!.className)
            assertTrue(started.filterEquals(AddItemActivity.intent(context, 1, "a.md")))
            assertEquals(emptyList<View>(), buttons(WidgetSettings(showTitle = showTitle, showAdd = false)))
            assertEquals(emptyList<View>(), buttons(WidgetSettings(showTitle = showTitle), WidgetContent.Message("gone", true)))
        }
    }

    /** Whether neither the view nor anything around it is hidden. */
    private fun visible(view: View): Boolean =
        view.visibility == View.VISIBLE && (view.parent as? View)?.let(::visible) != false

    @Test fun `the list fades out only where there is more`() {
        /** How strongly the list fades at its top and bottom, from 0 to 1. */
        fun fading(list: ListView) = listOf("getTopFadingEdgeStrength", "getBottomFadingEdgeStrength")
            .map { ReflectionHelpers.callInstanceMethod<Float>(list, it) }
        for (showTitle in listOf(true, false)) {
            val settings = WidgetSettings(showTitle = showTitle)
            val short = show(settings, "- [ ] one\n- [ ] two").findViewById<ListView>(R.id.widget_list)
            assertTrue(short.isVerticalFadingEdgeEnabled)
            assertEquals(listOf(0f, 0f), fading(short))
            val long = show(settings, "- [ ] one\n".repeat(30)).findViewById<ListView>(R.id.widget_list)
            assertEquals(listOf(0f, 1f), fading(long))
            while (long.canScrollList(1)) long.scrollListBy(50)
            assertEquals(listOf(1f, 0f), fading(long))
        }
    }

    @Test fun `fully transparent background draws nothing`() {
        show(WidgetSettings(opacity = 0), SAMPLE, "clear")
    }

    @Test fun `huge notes are cut off rather than failing`() {
        val views = WidgetRenderer(context).render(
            1, WidgetSettings(path = "a.md"), WidgetContent.Note("- [ ] **bold** and [[link]] and `code`\n".repeat(20_000)),
        )
        val parcel = Parcel.obtain()
        views.writeToParcel(parcel, 0)
        println("largest widget update: ${parcel.dataSize()} bytes")
        assertTrue("${parcel.dataSize()} bytes", parcel.dataSize() < 700_000)
        parcel.recycle()
    }

    private companion object {
        val SAMPLE = """
            ---
            tags: [home]
            ---
            ## Plan
            - [x] Water the plants
            - [ ] Bike repair
              - [ ] Front tyre
            - Bring the **blue** bag
            1. Call [[Sam]]
            > Shop closes at *six*
            ---
            Then ==rest== and `sleep` #weekend
        """.trimIndent()
    }
}
