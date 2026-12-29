package com.rareanswers.app.data

import org.json.JSONObject

/** The part of a GitHub release that the updater needs. */
data class Release(val version: Int, val notes: String, val apiUrl: String, val publicUrl: String, val size: Long) {
    companion object {
        private val code = Regex("versionCode=(\\d+)")

        /** Returns null when the release has no build number or no APK. */
        fun parse(text: String): Release? {
            val json = JSONObject(text)
            val body = json.optString("body")
            val version = code.find(body)?.groupValues?.get(1)?.toIntOrNull() ?: return null
            val assets = json.optJSONArray("assets") ?: return null
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk") && it.optString("state", "uploaded") == "uploaded" } ?: return null
            val notes = body.replace(code, "").trim()
            return Release(version, notes, apk.getString("url"), apk.optString("browser_download_url"), apk.optLong("size"))
        }
    }
}
