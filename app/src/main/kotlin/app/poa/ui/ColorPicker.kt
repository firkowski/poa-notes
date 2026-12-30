package app.poa.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.widget.doAfterTextChanged
import app.poa.R
import app.poa.databinding.DialogColorBinding
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

private val SWATCHES = listOf(
    0xFF000000, 0xFF1E1F24, 0xFF5F6368, 0xFFBDC1C6, 0xFFFFFFFF, 0xFFFFF4C7, 0xFFF9C846,
    0xFFF57C00, 0xFFD93025, 0xFFE85D9A, 0xFF8E5BD0, 0xFF3367D6, 0xFF1A9BA8, 0xFF1E8E3E,
).map { it.toInt() }

/** Swatches, hue/saturation/brightness sliders and a hex field, all kept in step. Colors are opaque. */
fun Activity.pickColor(title: Int, initial: Int, onPicked: (Int) -> Unit) {
    val binding = DialogColorBinding.inflate(layoutInflater)
    val hsv = FloatArray(3)
    Color.colorToHSV(initial, hsv)
    var color = initial or Color.BLACK
    var updating = false

    fun show(typing: Boolean = false) {
        updating = true
        binding.sample.backgroundTintList = ColorStateList.valueOf(color)
        binding.hue.value = hsv[0].coerceIn(0f, 360f)
        binding.saturation.value = hsv[1].coerceIn(0f, 1f)
        binding.brightness.value = hsv[2].coerceIn(0f, 1f)
        if (!typing) binding.hex.setText(String.format("%06X", color and 0xFFFFFF))
        updating = false
    }
    listOf(binding.hue, binding.saturation, binding.brightness).forEachIndexed { index, slider ->
        slider.addOnChangeListener { _, value, _ ->
            if (updating) return@addOnChangeListener
            hsv[index] = value
            color = Color.HSVToColor(hsv)
            show()
        }
    }
    binding.hex.doAfterTextChanged { text ->
        val value = text.toString().removePrefix("#")
        if (updating || value.length != 6) return@doAfterTextChanged
        color = value.toIntOrNull(16)?.let { it or Color.BLACK } ?: return@doAfterTextChanged
        Color.colorToHSV(color, hsv)
        show(typing = true)
    }
    for (swatch in SWATCHES) binding.swatches.addView(swatchView(swatch) {
        color = swatch
        Color.colorToHSV(color, hsv)
        show()
    })
    show()
    MaterialAlertDialogBuilder(this).setTitle(title).setView(binding.root)
        .setPositiveButton(android.R.string.ok) { _, _ -> onPicked(color) }
        .setNegativeButton(android.R.string.cancel, null).show()
}

private fun Activity.swatchView(color: Int, onClick: () -> Unit): View {
    val density = resources.displayMetrics.density
    val size = (44 * density).toInt()
    val dot = View(this).apply { background = colorDot(this, color) }
    return FrameLayout(this).apply {
        layoutParams = ViewGroup.LayoutParams(size, size)
        val inset = (6 * density).toInt()
        setPadding(inset, inset, inset, inset)
        addView(dot)
        contentDescription = String.format(getString(R.string.color_hex), color and 0xFFFFFF)
        setOnClickListener { onClick() }
    }
}

/** A filled circle with an outline, so that black on black or white on white stays visible. */
fun colorDot(view: View, color: Int) = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(color)
    setStroke(
        (1.5f * view.resources.displayMetrics.density).toInt(),
        MaterialColors.getColor(view, com.google.android.material.R.attr.colorOutline),
    )
}
