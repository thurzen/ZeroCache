package id.zerocache.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import android.os.Build

private val Light = lightColorScheme(primary = Color(0xFF00897B), secondary = Color(0xFF455A64), error = Color(0xFFC62828))
private val Dark = darkColorScheme(primary = Color(0xFF4DB6AC), secondary = Color(0xFF90A4AE), error = Color(0xFFEF5350))

/** Gelap/terang mengikuti sistem; Android 12+ memakai warna dinamis dari wallpaper. */
@Composable
fun ZeroCacheTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
