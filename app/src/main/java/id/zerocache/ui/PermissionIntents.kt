package id.zerocache.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

fun Context.openUsageAccess() = launch(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName")),
    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))

fun Context.openAccessibility() = launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

fun Context.openAllFilesAccess() = launch(
    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
)

fun Context.openAppInfo(pkg: String) = launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))

fun Context.openDefaultAppsSettings() = launch(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS), Intent(Settings.ACTION_SETTINGS))

/** Coba intent satu per satu; beberapa vendor tidak punya halaman tertentu. */
private fun Context.launch(vararg intents: Intent) {
    for (i in intents) {
        if (runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}
