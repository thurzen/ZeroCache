package id.zerocache

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import id.zerocache.service.HarshCleanerAccessibilityService
import id.zerocache.ui.MainScreen
import id.zerocache.ui.OnboardingScreen
import id.zerocache.ui.theme.ZeroCacheTheme

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()
    /** Naik tiap onResume, supaya status izin di UI dicek ulang setelah user kembali dari Pengaturan. */
    private var resumeTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        var onboarded by mutableStateOf(prefs.getBoolean("onboarded", false))
        setContent {
            ZeroCacheTheme {
                val tick = resumeTick
                val perms = Permissions(
                    usage = vm.scanner.hasUsageAccess(),
                    accessibility = HarshCleanerAccessibilityService.isEnabled,
                    files = vm.scanner.hasAllFilesAccess(),
                    tick = tick,
                )
                if (!onboarded) {
                    OnboardingScreen(perms) {
                        prefs.edit().putBoolean("onboarded", true).apply()
                        onboarded = true
                    }
                } else {
                    MainScreen(vm, perms)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
        vm.refresh()
    }
}

data class Permissions(val usage: Boolean, val accessibility: Boolean, val files: Boolean, val tick: Int = 0)
