package com.rareanswers.app

import android.app.Application
import com.rareanswers.app.data.Prefs

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
    }

    companion object {
        lateinit var prefs: Prefs
            private set
    }
}
