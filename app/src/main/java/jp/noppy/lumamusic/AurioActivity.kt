package jp.noppy.lumamusic

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import jp.noppy.lumamusic.ui.*
import jp.noppy.lumamusic.update.OpenAurioUpdate

class AurioActivity : ComponentActivity() {
    private val model by viewModels<LumaViewModel>()
    private lateinit var standby: StandbyController
    private var showingLaunch by mutableStateOf(false)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.localizedContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        volumeControlStream = AudioManager.STREAM_MUSIC
        standby = StandbyController(this)
        if (intent.action == OpenAurioUpdate) model.updateRequested.value = true
        val app = application as LumaApp
        showingLaunch = app.launchMotion.enter(intent.getBooleanExtra(FromMusicLauncher, false), savedInstanceState != null)
        val launchPreferences = app.settings.preferences
        setContent {
            ReportDrawnWhen { !showingLaunch }
            RaffisonLaunch(showingLaunch, launchPreferences, onFinished = { showingLaunch = false }) {
                LumaScreen(model, standby)
            }
        }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showingLaunch = false
        if (intent.action == OpenAurioUpdate) model.updateRequested.value = true
    }
    override fun onResume() {
        super.onResume()
        if (::standby.isInitialized) standby.foreground(true)
        model.refreshIfStale()
        model.updates.foreground()
    }
    override fun onPause() {
        showingLaunch = false
        if (::standby.isInitialized) standby.foreground(false)
        super.onPause()
    }
    override fun onDestroy() { if (::standby.isInitialized) standby.close(); super.onDestroy() }
}
