package ai.deskpara.waterbar

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var conversationRuntime: AndroidConversationRuntime
    private val controller: StageController by viewModels()
    private val demoPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        controller.onAudioPermissionChanged(grants[Manifest.permission.RECORD_AUDIO] == true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        conversationRuntime.lifecycleOwnerChanged(this)
        configureWindow()
        controller.bind(lifecycleScope)
        requestDemoPermissions()
        setContent {
            val state by controller.uiState.collectAsStateWithLifecycle()
            WaterBarTheme {
                BackHandler(enabled = state.adminVisible || state.active) {
                    if (state.adminVisible) controller.closeAdmin() else controller.stop()
                }
                WaterBarApp(state = state, controller = controller)
            }
        }
    }

    private fun requestDemoPermissions() {
        val required = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (required.isNotEmpty()) demoPermissions.launch(required.toTypedArray())
    }

    override fun onResume() {
        super.onResume()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStop() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        controller.onBackgrounded()
        super.onStop()
    }

    override fun onDestroy() {
        conversationRuntime.lifecycleOwnerChanged(null)
        super.onDestroy()
    }

    private fun configureWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
