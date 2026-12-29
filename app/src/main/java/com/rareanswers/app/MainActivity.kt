package com.rareanswers.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.rareanswers.app.data.Updater
import com.rareanswers.app.ui.AppRoot
import com.rareanswers.app.ui.AppTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && App.prefs.agreed) Updater.check(silent = true)
        setContent { AppTheme { AppRoot() } }
    }
}
