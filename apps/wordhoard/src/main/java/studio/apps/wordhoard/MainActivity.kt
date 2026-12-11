package studio.apps.wordhoard

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : ComponentActivity() {
    private lateinit var sounds: Sounds

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sounds = Sounds(applicationContext)
        val prefs = getSharedPreferences("wordhoard", Context.MODE_PRIVATE)
        sounds.enabled = prefs.getBoolean("sound", true)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        volumeControlStream = AudioManager.STREAM_MUSIC

        val assetText: (String) -> String = { path ->
            assets.open(path).bufferedReader().use { it.readText() }
        }

        setContent {
            val scope = rememberCoroutineScope()
            val table = remember { Table(sounds, prefs, scope, assetText) }
            val haptics = LocalHapticFeedback.current
            table.onImpact = { strong ->
                haptics.performHapticFeedback(
                    if (strong) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove,
                )
            }
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Palette.gold,
                    onPrimary = Palette.ink,
                    background = Palette.bgBottom,
                    surface = Palette.panel,
                ),
            ) {
                GameScreen(table)
            }
        }
    }

    override fun onDestroy() {
        sounds.release()
        super.onDestroy()
    }
}

object Palette {
    val bgTop = Color(0xFF241A13)
    val bgBottom = Color(0xFF0D0A08)
    val panel = Color(0xFF2B2119)
    val panelEdge = Color(0xFF4D3C2D)
    val gold = Color(0xFFE2B252)
    val goldDeep = Color(0xFF9C7226)
    val text = Color(0xFFF3E9D6)
    val dim = Color(0xFFA8977F)
    val faint = Color(0xFF5E4E3E)
    val ivory = Color(0xFFF4E8CF)
    val ivoryShade = Color(0xFFD9C6A0)
    val ivoryRare = Color(0xFFF6DC9A)
    val ink = Color(0xFF2A1C10)
    val win = Color(0xFF7FD69A)
    val lose = Color(0xFFE5766B)

    // One color per stack pattern, for the live highlights.
    fun pattern(id: String): Color = when (id) {
        "column" -> Color(0xFF4CC9B0)
        "chain" -> Color(0xFFE77F98)
        "ladder" -> Color(0xFFA690F2)
        "acrostic" -> gold
        else -> Color(0xFF9FB7D9)
    }
}
