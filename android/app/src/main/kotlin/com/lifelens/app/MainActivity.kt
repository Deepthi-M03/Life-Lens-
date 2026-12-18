package com.lifelens.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.lifelens.app.ui.LifeLensApp
import com.lifelens.app.ui.theme.LifeLensTheme
import com.lifelens.core.security.session.ParentSessionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var sessions: ParentSessionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LifeLensTheme {
                LifeLensApp()
            }
        }
    }

    /** Leaving LifeLens (home, app switch, screen off) ends the parent session. Rotation does not. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) sessions.lock()
    }
}
