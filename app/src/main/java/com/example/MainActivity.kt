package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.School
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.core.configureAppCheck
import com.example.data.AssistantMode
import com.example.ui.screens.HistorySettingsScreen
import com.example.ui.screens.KidsTeacherScreen
import com.example.ui.screens.SmartChatScreen
import com.example.ui.screens.VoiceScreen
import com.example.ui.theme.SaraAiTheme
import com.example.viewmodel.SaraViewModel

private const val ROUTE_VOICE = "voice"
private const val ROUTE_SMART = "smart"
private const val ROUTE_KIDS = "kids"
private const val ROUTE_HISTORY = "history"

private data class NavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val SaraDestinations = listOf(
    NavDestination(ROUTE_VOICE, R.string.nav_voice, Icons.Rounded.Mic, Icons.Outlined.MicNone, "nav_voice"),
    NavDestination(ROUTE_SMART, R.string.nav_smart, Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_smart"),
    NavDestination(ROUTE_KIDS, R.string.nav_kids, Icons.Rounded.School, Icons.Outlined.School, "nav_kids"),
    NavDestination(ROUTE_HISTORY, R.string.nav_history, Icons.Rounded.History, Icons.Outlined.History, "nav_history"),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI, ViewModels, or Firebase calls
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            val viewModel: SaraViewModel = viewModel()
            val settings by viewModel.settings.collectAsStateWithLifecycle()

            SaraAiTheme(themeMode = settings.themeMode) {
                SaraAiApp(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun SaraAiApp(viewModel: SaraViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_VOICE

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()
    val historyState by viewModel.historyState.collectAsStateWithLifecycle()

    val voiceState by viewModel.liveVoiceState.collectAsStateWithLifecycle()
    val voiceAmplitude by viewModel.liveAmplitude.collectAsStateWithLifecycle()
    val isVoiceMuted by viewModel.isVoiceMuted.collectAsStateWithLifecycle()
    val voiceMode by viewModel.voiceMode.collectAsStateWithLifecycle()
    val voiceTranscripts by viewModel.voiceTranscripts.collectAsStateWithLifecycle()

    val smartMessages by viewModel.smartMessages.collectAsStateWithLifecycle()
    val isSmartStreaming by viewModel.isSmartStreaming.collectAsStateWithLifecycle()
    val smartError by viewModel.smartError.collectAsStateWithLifecycle()
    val searchEnabled by viewModel.searchEnabled.collectAsStateWithLifecycle()
    val deepReasoningEnabled by viewModel.deepReasoningEnabled.collectAsStateWithLifecycle()
    val pendingAttachment by viewModel.pendingAttachment.collectAsStateWithLifecycle()

    val kidsMessages by viewModel.kidsMessages.collectAsStateWithLifecycle()
    val isKidsStreaming by viewModel.isKidsStreaming.collectAsStateWithLifecycle()
    val kidsError by viewModel.kidsError.collectAsStateWithLifecycle()
    val activeKidsActivity by viewModel.activeKidsActivity.collectAsStateWithLifecycle()

    fun navigateTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar {
                        SaraDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(modifier = Modifier.fillMaxHeight()) {
                        SaraDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_VOICE
                    ) {
                        composable(ROUTE_VOICE) {
                            VoiceScreen(
                                voiceState = voiceState,
                                amplitude = voiceAmplitude,
                                isMuted = isVoiceMuted,
                                voiceMode = voiceMode,
                                language = settings.language,
                                selectedVoice = settings.voice,
                                transcripts = voiceTranscripts,
                                onModeChange = viewModel::setVoiceMode,
                                onStartVoice = { viewModel.startVoiceConversation(voiceMode) },
                                onStopVoice = viewModel::stopVoiceConversation,
                                onToggleMute = viewModel::toggleVoiceMute,
                                onInterrupt = viewModel::interruptSara,
                                onQuickPrompt = viewModel::sendVoiceQuickPrompt,
                                onClearTranscripts = viewModel::clearVoiceTranscripts
                            )
                        }
                        composable(ROUTE_SMART) {
                            SmartChatScreen(
                                messages = smartMessages,
                                isStreaming = isSmartStreaming,
                                errorMessage = smartError,
                                searchEnabled = searchEnabled,
                                deepReasoningEnabled = deepReasoningEnabled,
                                pendingAttachment = pendingAttachment,
                                onToggleSearch = viewModel::toggleSearch,
                                onToggleDeepReasoning = viewModel::toggleDeepReasoning,
                                onAttachUri = { uri -> viewModel.attachUri(navController.context, uri) },
                                onAttachCameraBitmap = viewModel::attachCameraBitmap,
                                onClearAttachment = viewModel::clearAttachment,
                                onSendMessage = viewModel::sendSmartMessage,
                                onClearChat = viewModel::clearSmartChat
                            )
                        }
                        composable(ROUTE_KIDS) {
                            KidsTeacherScreen(
                                kidsStars = settings.kidsStars,
                                messages = kidsMessages,
                                isStreaming = isKidsStreaming,
                                errorMessage = kidsError,
                                activeActivity = activeKidsActivity,
                                onStartActivity = viewModel::startKidsActivity,
                                onStartVoiceTeacher = { greeting ->
                                    viewModel.startVoiceConversation(AssistantMode.KIDS, greeting)
                                    navigateTo(ROUTE_VOICE)
                                },
                                onSendMessage = { viewModel.sendKidsMessage(it) },
                                onBackToHub = viewModel::clearKidsChat
                            )
                        }
                        composable(ROUTE_HISTORY) {
                            HistorySettingsScreen(
                                currentUser = currentUser,
                                settings = settings,
                                historyState = historyState,
                                onLanguageChange = viewModel::setLanguage,
                                onVoiceChange = viewModel::setVoice,
                                onThemeModeChange = viewModel::setThemeMode,
                                onOpenConversation = { conv ->
                                    viewModel.loadConversation(conv) { mode ->
                                        when (mode) {
                                            AssistantMode.VOICE -> navigateTo(ROUTE_VOICE)
                                            AssistantMode.SMART -> navigateTo(ROUTE_SMART)
                                            AssistantMode.KIDS -> navigateTo(ROUTE_KIDS)
                                        }
                                    }
                                },
                                onDeleteConversation = viewModel::deleteConversation,
                                onBeforeSignOut = viewModel::stopHistoryListener
                            )
                        }
                    }
                }
            }
        }
    }
}
