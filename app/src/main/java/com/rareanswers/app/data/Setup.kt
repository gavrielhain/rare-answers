package com.rareanswers.app.data

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.rareanswers.app.live.LiveService

data class Browser(val pkg: String, val label: String)

/** Checks and opens the system permissions that the bubble needs. */
object Setup {
    fun canOverlay(c: Context) = Settings.canDrawOverlays(c)

    fun accessibilityOn(c: Context): Boolean {
        val me = ComponentName(c, LiveService::class.java)
        val on = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        return on.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun batteryFree(c: Context) =
        c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

    fun browsers(c: Context): List<Browser> {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        return c.packageManager.queryIntentActivities(i, PackageManager.MATCH_ALL)
            .filter { it.activityInfo.packageName != c.packageName }
            .map { Browser(it.activityInfo.packageName, it.loadLabel(c.packageManager).toString()) }
            .distinctBy { it.pkg }
            .sortedBy { it.label }
    }

    fun openAccessibility(c: Context) = open(c, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    fun openOverlay(c: Context) = open(c, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, self(c)))

    fun openAppInfo(c: Context) = open(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self(c)))

    @SuppressLint("BatteryLife") // Sideloaded personal app, the user asks for it explicitly.
    fun askBattery(c: Context) = open(c, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, self(c)))

    fun openSite(c: Context, pkg: String?, site: String) {
        val url = if (site == "wazari.co.il") "https://wazari.co.il/sumo" else "https://$site"
        open(c, Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(pkg))
    }

    private fun self(c: Context) = Uri.parse("package:${c.packageName}")

    fun open(c: Context, i: Intent) {
        runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { runCatching { c.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }
}
