package com.rareanswers.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.rareanswers.app.core.Box
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** User settings. Screen content is never written here. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _browser = MutableStateFlow(sp.getString("browser", null))
    val browser: StateFlow<String?> = _browser.asStateFlow()
    fun setBrowser(pkg: String) {
        sp.edit { putString("browser", pkg) }
        _browser.value = pkg
    }

    private val _rarity = MutableStateFlow(sp.getInt("rarity", 5))
    val rarity: StateFlow<Int> = _rarity.asStateFlow()
    fun setRarity(level: Int) {
        sp.edit { putInt("rarity", level.coerceIn(1, 7)) }
        _rarity.value = level.coerceIn(1, 7)
    }

    /** Address the browser must show before anything is read; empty means any page. */
    private val _site = MutableStateFlow(sp.getString("site", "wazari.co.il").orEmpty())
    val site: StateFlow<String> = _site.asStateFlow()
    fun setSite(value: String) {
        val v = value.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('/')
        sp.edit { putString("site", v) }
        _site.value = v
    }

    /** Question area marked by the user, as fractions (per mille) of the screen. */
    private val _region = MutableStateFlow(sp.getString("region", null)?.let(::parseRegion))
    val region: StateFlow<Box?> = _region.asStateFlow()

    /** The marked area, if it was marked with the phone held the same way as now. */
    fun regionFor(landscape: Boolean): Box? = _region.value?.takeIf { sp.getBoolean("regionLandscape", false) == landscape }
    fun setRegion(perMille: Box?, landscape: Boolean = false) {
        sp.edit { putString("region", perMille?.run { "$left,$top,$right,$bottom" }).putBoolean("regionLandscape", landscape) }
        _region.value = perMille
    }

    private val _online = MutableStateFlow(sp.getBoolean("online", true))
    val online: StateFlow<Boolean> = _online.asStateFlow()
    fun setOnline(value: Boolean) {
        sp.edit { putBoolean("online", value) }
        _online.value = value
    }

    var agreed: Boolean
        get() = sp.getBoolean("agreed", false)
        set(value) = sp.edit { putBoolean("agreed", value) }

    var githubToken: String
        get() = sp.getString("token", "").orEmpty()
        set(value) = sp.edit { putString("token", value.trim()) }

    /** When the bubble was last known to be on, 0 after the user turned it off. */
    var bubbleOnAt: Long
        get() = sp.getLong("bubbleOnAt", 0)
        set(value) = sp.edit { putLong("bubbleOnAt", value) }

    var bubbleX: Int
        get() = sp.getInt("bubbleX", 0)
        set(value) = sp.edit { putInt("bubbleX", value) }
    var bubbleY: Int
        get() = sp.getInt("bubbleY", -1)
        set(value) = sp.edit { putInt("bubbleY", value) }

    private fun parseRegion(s: String): Box? {
        val p = s.split(',').mapNotNull { it.toIntOrNull() }
        return if (p.size == 4) Box(p[0], p[1], p[2], p[3]) else null
    }
}
