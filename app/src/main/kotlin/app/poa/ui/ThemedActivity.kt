package app.poa.ui

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import app.poa.R
import app.poa.data.Prefs

/** Follows the system's light or dark theme, with dark turned pitch black if the user prefers that. */
abstract class ThemedActivity : AppCompatActivity() {
    private var black = false

    override fun onCreate(savedInstanceState: Bundle?) {
        black = wantsBlack()
        if (black) theme.applyStyle(R.style.ThemeOverlay_Poa_Black, true)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        super.onCreate(savedInstanceState)
    }

    override fun onStart() {
        super.onStart()
        // The setting was changed on another screen.
        if (black != wantsBlack()) recreate()
    }

    private fun wantsBlack(): Boolean {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return night == Configuration.UI_MODE_NIGHT_YES && Prefs(this).pitchBlack
    }
}
