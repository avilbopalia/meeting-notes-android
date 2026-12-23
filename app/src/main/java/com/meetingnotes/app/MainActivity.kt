package com.meetingnotes.app

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.meetingnotes.app.data.ThemeMode
import com.meetingnotes.app.ui.ActionItemsScreen
import com.meetingnotes.app.ui.AppViewModel
import com.meetingnotes.app.ui.AskScreen
import com.meetingnotes.app.ui.DetailScreen
import com.meetingnotes.app.ui.HomeScreen
import com.meetingnotes.app.ui.MeetingNotesTheme
import com.meetingnotes.app.ui.SettingsScreen

private sealed interface Screen {
    data object Home : Screen
    data object Ask : Screen
    data object Actions : Screen
    data object Settings : Screen
    /** [jumpStartMs] >= 0 opens the transcript scrolled to that segment offset. */
    data class Detail(val meetingId: Long, val jumpStartMs: Long = -1) : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val app = MeetingNotesApp.instance
            val viewModel: AppViewModel = viewModel(factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = AppViewModel(app) as T
            })
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val isDark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            AndroidColor.TRANSPARENT,
                            AndroidColor.argb(0x80, 0x1b, 0x1b, 0x1b),
                        )
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            AndroidColor.TRANSPARENT,
                            AndroidColor.argb(0x80, 0x1b, 0x1b, 0x1b),
                        )
                    },
                )
                onDispose {}
            }
            MeetingNotesTheme(
                themeMode = settings.themeMode,
                fontScale = settings.fontScale,
                fontFamily = settings.fontFamily,
            ) {
                AppRoot(viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppRoot(viewModel: AppViewModel) {
    var screenKind by rememberSaveable { mutableStateOf("home") }
    var previousTopTab by rememberSaveable { mutableStateOf("home") }
    var detailId by rememberSaveable { mutableLongStateOf(-1L) }
    var detailJumpMs by rememberSaveable { mutableLongStateOf(-1L) }
    val screen: Screen = when (screenKind) {
        "settings" -> Screen.Settings
        "ask" -> Screen.Ask
        "actions" -> Screen.Actions
        "detail" -> Screen.Detail(detailId, detailJumpMs)
        else -> Screen.Home
    }

    fun setScreen(s: Screen) {
        when (s) {
            Screen.Home -> {
                screenKind = "home"
                previousTopTab = "home"
            }
            Screen.Ask -> {
                screenKind = "ask"
                previousTopTab = "ask"
            }
            Screen.Actions -> {
                screenKind = "actions"
                previousTopTab = "actions"
            }
            Screen.Settings -> screenKind = "settings"
            is Screen.Detail -> {
                if (screenKind in setOf("home", "ask", "actions")) {
                    previousTopTab = screenKind
                }
                screenKind = "detail"
                detailId = s.meetingId
                detailJumpMs = s.jumpStartMs
            }
        }
    }

    fun backFromDetail() {
        screenKind = previousTopTab.takeIf { it in setOf("home", "ask", "actions") } ?: "home"
    }

    val isDetail = screen is Screen.Detail
    BackHandler(enabled = isDetail) { backFromDetail() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (screen) {
                            Screen.Home -> "Meeting Notes"
                            Screen.Ask -> "Ask AI"
                            Screen.Actions -> "Action items"
                            Screen.Settings -> "Settings"
                            is Screen.Detail -> "Meeting"
                        }
                    )
                },
                navigationIcon = {
                    if (isDetail) {
                        IconButton(onClick = { backFromDetail() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (!isDetail) {
                NavigationBar {
                    NavigationBarItem(
                        selected = screen == Screen.Home,
                        onClick = { setScreen(Screen.Home) },
                        icon = { Icon(Icons.Filled.Home, contentDescription = "home") },
                        label = { Text("Home") },
                    )
                    NavigationBarItem(
                        selected = screen == Screen.Ask,
                        onClick = { setScreen(Screen.Ask) },
                        icon = { Icon(Icons.Filled.AutoAwesome, contentDescription = "ask") },
                        label = { Text("Ask") },
                    )
                    NavigationBarItem(
                        selected = screen == Screen.Actions,
                        onClick = { setScreen(Screen.Actions) },
                        icon = { Icon(Icons.Filled.CheckCircle, contentDescription = "actions") },
                        label = { Text("Actions") },
                    )
                    NavigationBarItem(
                        selected = screen == Screen.Settings,
                        onClick = { setScreen(Screen.Settings) },
                        icon = { Icon(Icons.Filled.Settings, contentDescription = "settings") },
                        label = { Text("Settings") },
                    )
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (val s = screen) {
                Screen.Home -> HomeScreen(viewModel) { id, jumpMs ->
                    setScreen(Screen.Detail(id, jumpMs))
                }
                Screen.Ask -> AskScreen(viewModel) { id, jumpMs ->
                    setScreen(Screen.Detail(id, jumpMs))
                }
                Screen.Actions -> ActionItemsScreen(viewModel) { id ->
                    setScreen(Screen.Detail(id))
                }
                Screen.Settings -> SettingsScreen(viewModel)
                is Screen.Detail -> DetailScreen(
                    viewModel = viewModel,
                    meetingId = s.meetingId,
                    jumpStartMs = s.jumpStartMs,
                    onBack = { backFromDetail() },
                )
            }
        }
    }
}
