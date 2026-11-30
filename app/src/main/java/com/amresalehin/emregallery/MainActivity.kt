package com.amresalehin.emregallery

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.content.res.Configuration
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amresalehin.emregallery.data.PreferencesRepository
import com.amresalehin.emregallery.ui.GalleryApp
import com.amresalehin.emregallery.ui.theme.EmreGalleryTheme
import com.amresalehin.emregallery.ui.theme.applyEmreGalleryWindowTheme
import com.amresalehin.emregallery.ui.theme.resolveEmreGalleryDarkTheme
import android.util.Log
import kotlinx.coroutines.flow.catch

class MainActivity : FragmentActivity() {

    private val incomingBrowserRequest = mutableStateOf<BrowserTabOpenRequest?>(null)
    private var nextBrowserRequestId = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Let Android select the display mode dynamically. Forcing the panel's maximum
        // refresh rate while the app is idle increases sustained GPU/display work and heat;
        // the platform can raise refresh automatically during scrolling and touch input.
        handleBrowserOpenIntent(intent)

        val preferences = PreferencesRepository(applicationContext)
        val themeFlow = preferences.theme.catch { error ->
            // A corrupt/unreadable preference file must not prevent the gallery from
            // launching. DataStore's corruption handler normally supplies this fallback.
            Log.e("MainActivity", "Unable to read saved theme; using system theme", error)
            emit("system")
        }

        // Do not wait for DataStore disk I/O before installing the first Compose frame.
        // Start with the system palette, then apply the saved preference as soon as its flow emits.
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        applyEmreGalleryWindowTheme(
            window = window,
            darkTheme = resolveEmreGalleryDarkTheme("system", systemDark)
        )

        setContent {
            val theme by themeFlow.collectAsStateWithLifecycle(initialValue = "system")
            EmreGalleryTheme(theme = theme, window = window) {
                GalleryApp(
                    externalBrowserOpenRequest = incomingBrowserRequest.value,
                    onExternalBrowserOpenRequestConsumed = { requestId ->
                        if (incomingBrowserRequest.value?.requestId == requestId) {
                            incomingBrowserRequest.value = null
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleBrowserOpenIntent(intent)
    }

    private fun handleBrowserOpenIntent(intent: Intent?) {
        if (intent?.action != BrowserTabIntent.ACTION_OPEN_TAB) return
        val rawUrl = intent.getStringExtra(BrowserTabIntent.EXTRA_URL)?.trim().orEmpty()
        if (rawUrl.isBlank()) return

        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return
        val scheme = uri.scheme
        if ((!scheme.equals("http", ignoreCase = true) && !scheme.equals("https", ignoreCase = true)) || uri.host.isNullOrBlank()) return

        incomingBrowserRequest.value = BrowserTabOpenRequest(
            requestId = ++nextBrowserRequestId,
            url = rawUrl
        )
        intent.removeExtra(BrowserTabIntent.EXTRA_URL)
    }

}


