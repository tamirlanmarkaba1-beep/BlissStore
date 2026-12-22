package com.tomatik.blissstore

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.tomatik.blissstore.download.Downloads
import com.tomatik.blissstore.ui.BlissRoot
import com.tomatik.blissstore.ui.BlissTheme

class MainActivity : ComponentActivity() {
    private var installRequest: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        if (savedInstanceState == null) installRequest = intent.getStringExtra(EXTRA_INSTALL)
        setContent { BlissTheme { BlissRoot() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        installRequest = intent.getStringExtra(EXTRA_INSTALL)
    }

    override fun onStart() { super.onStart(); BlissApp.inForeground = true }
    override fun onStop() { BlissApp.inForeground = false; super.onStop() }

    override fun onResume() {
        super.onResume()
        BlissApp.inForeground = true
        installRequest?.let { Downloads.install(it) }
        installRequest = null
    }

    companion object { const val EXTRA_INSTALL = "install_app_id" }
}
