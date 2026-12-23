package com.opendroid.ai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.opendroid.ai.core.oauth.McpOAuthCoordinator
import kotlinx.coroutines.launch
import com.opendroid.ai.core.service.OpenDroidService
import com.opendroid.ai.data.repository.SettingsRepository
import com.opendroid.ai.ui.OpenDroidNavigation
import com.opendroid.ai.ui.theme.AppTheme
import com.opendroid.ai.ui.theme.UsmanAndUmarTheme
import com.opendroid.ai.ui.theme.enableUsmanAndUmarEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_VISUAL_ROUTE = "com.opendroid.ai.extra.VISUAL_ROUTE"
    }

    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var mcpOAuthCoordinator: McpOAuthCoordinator

    override fun onCreate(savedInstanceState: Bundle?) {
        enableUsmanAndUmarEdgeToEdge(isDarkTheme = true)
        super.onCreate(savedInstanceState)
        handleOAuthRedirect(intent)

        // Start foreground assistant service only if RECORD_AUDIO permission is granted
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            OpenDroidService.start(this)
        }

        setContent {
            val config by settingsRepository.llmConfig.collectAsState(
                initial = com.opendroid.ai.data.models.LLMConfig()
            )

            UsmanAndUmarTheme(isDarkTheme = config.isDarkMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = AppTheme.colors.background
                ) {
                    OpenDroidNavigation(
                        startDestination = if (BuildConfig.DEBUG) {
                            intent.getStringExtra(EXTRA_VISUAL_ROUTE)
                        } else {
                            null
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthRedirect(intent)
    }

    private fun handleOAuthRedirect(intent: android.content.Intent?) {
        if (intent?.data?.toString()?.startsWith(McpOAuthCoordinator.REDIRECT_URI) != true) return
        lifecycleScope.launch { mcpOAuthCoordinator.handleRedirect(intent) }
    }

    override fun onDestroy() {
        super.onDestroy()
        // We want the foreground service to continue running even if UI is destroyed
        // to maintain wake word tracking, but we can stop it if the user wants full quit.
        // For production autonomous helper, we keep the service running in background.
    }
}
