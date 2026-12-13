package com.omni.plugin.studio

import android.content.Context
import android.view.View
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.omni.hub.api.HostBridge
import com.omni.hub.api.PluginEntry
import com.omni.plugin.studio.dsp.StudioAudioEngine
import com.omni.plugin.studio.ui.StudioScreen

class OmniStudioPlugin : PluginEntry() {
    private val engine = StudioAudioEngine()

    override fun onCreateView(context: Context, bridge: HostBridge, baseDir: String): View {
        return ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        background = Color(0xFF0B0E14),
                        surface = Color(0xFF131822),
                        primary = Color(0xFF7C3AED)
                    )
                ) {
                    StudioScreen(
                        context = context,
                        bridge = bridge,
                        engine = engine
                    )
                }
            }
        }
    }

    override fun onStop(context: Context) {
        engine.stop()
    }
}