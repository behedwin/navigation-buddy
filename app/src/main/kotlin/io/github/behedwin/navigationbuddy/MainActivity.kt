package io.github.behedwin.navigationbuddy

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import io.github.behedwin.navigationbuddy.ui.AppNavigation
import io.github.behedwin.navigationbuddy.ui.settings.importGpx
import io.github.behedwin.navigationbuddy.ui.theme.NavigationBuddyTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    )
    setContent { NavigationBuddyTheme { AppNavigation() } }
    if (savedInstanceState == null) handleGpx(intent)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleGpx(intent)
  }

  /** A GPX file opened or shared from another app is imported and chosen as the route. */
  private fun handleGpx(intent: Intent?) {
    val uri: Uri = when (intent?.action) {
      Intent.ACTION_VIEW -> intent.data
      Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
      else -> null
    } ?: return
    lifecycleScope.launch {
      val msg = importGpx(app.container, this@MainActivity, uri, select = true)
      Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
    }
  }
}
