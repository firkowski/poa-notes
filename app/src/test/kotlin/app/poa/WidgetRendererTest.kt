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
import app.poa.widget.WidgetContent
import app.poa.widget.WidgetRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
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
                align = WidgetSettings.Align.CENTER, showTitle = false, hideDone = true, monospace = true,
            ),
            SAMPLE, "light",
        )
        assertEquals(View.GONE, host.findViewById<View>(R.id.widget_title).visibility)
        assertEquals(102, host.findViewById<ImageView>(R.id.widget_background).imageAlpha)
        val rows = rows(host)
        assertEquals(listOf("Plan", "Bike repair"), rows.take(2).map { text(it).text.toString() })
        assertEquals(Color.BLACK, text(rows[0]).currentTextColor)
        assertEquals(40f, text(rows[0]).textSize)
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
