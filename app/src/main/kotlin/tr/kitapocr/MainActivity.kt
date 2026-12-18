package tr.kitapocr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import tr.kitapocr.ui.AppNav
import tr.kitapocr.ui.KitapOcrTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val c = (application as KitapOcrApp).container
        setContent {
            var mode by remember { mutableIntStateOf(c.prefs.dark) }
            KitapOcrTheme(mode) { AppNav(c) { mode = it; c.prefs.dark = it } }
        }
    }
}
