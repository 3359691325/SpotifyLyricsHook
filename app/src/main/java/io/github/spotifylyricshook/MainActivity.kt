package io.github.spotifylyricshook

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.spotifylyricshook.ui.HookViewModel
import io.github.spotifylyricshook.ui.screens.EngineScreen
import io.github.spotifylyricshook.ui.screens.HomeScreen
import io.github.spotifylyricshook.ui.screens.LiveScreen
import io.github.spotifylyricshook.ui.theme.SpotifyLyricsHookTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: HookViewModel = viewModel()
            val config by vm.config.collectAsState()
            SpotifyLyricsHookTheme(themeMode = config.themeMode) {
                HookManagerApp(vm)
            }
        }
    }
}

@Composable
private fun HookManagerApp(vm: HookViewModel) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var manualSearchSignal by remember { mutableIntStateOf(0) }

    val navItemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
        selectedTextColor = MaterialTheme.colorScheme.onSurface,
        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 0.dp
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    colors = navItemColors,
                    icon = { Icon(Icons.Rounded.Home, contentDescription = null) },
                    label = {
                        Text(
                            text = "概览",
                            fontWeight = if (selectedTab == 0) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    colors = navItemColors,
                    icon = { Icon(Icons.Rounded.GraphicEq, contentDescription = null) },
                    label = {
                        Text(
                            text = "实况",
                            fontWeight = if (selectedTab == 1) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    colors = navItemColors,
                    icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                    label = {
                        Text(
                            text = "引擎",
                            fontWeight = if (selectedTab == 2) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                )
            }
        }
    ) { padding ->
        Crossfade(
            targetState = selectedTab,
            modifier = Modifier.padding(padding),
            label = "mainTabCrossfade"
        ) { tab ->
            when (tab) {
                0 -> HomeScreen(
                    vm = vm,
                    onOpenLiveTab = { selectedTab = 1 },
                    onOpenManualSearch = {
                        selectedTab = 1
                        manualSearchSignal++
                    }
                )
                1 -> LiveScreen(
                    vm = vm,
                    openManualSearchSignal = manualSearchSignal,
                    onConsumeManualSearchSignal = { manualSearchSignal = 0 }
                )
                else -> EngineScreen(vm = vm)
            }
        }
    }
}
