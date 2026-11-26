package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.dictionary.DictionaryEntryEntity
import com.example.dictionary.TerminologyCollectionEntity
import com.example.ui.MainTab
import com.example.ui.TranslatorUiState
import com.example.ui.TranslatorViewModel
import com.example.ui.screens.DictionaryScreen
import com.example.ui.screens.LanguagesScreen
import com.example.ui.screens.PlayerStudioScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.SadaDubTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        setContent {
            val viewModel: TranslatorViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val dictionaryEntries by viewModel.dictionaryEntries.collectAsStateWithLifecycle()
            val collections by viewModel.collections.collectAsStateWithLifecycle()

            LaunchedEffect(uiState.darkTheme) {
                val style = if (uiState.darkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    )
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            SadaDubTheme(
                darkTheme = uiState.darkTheme,
                rtlLayout = uiState.uiRtlArabic
            ) {
                TranslatorAppShell(
                    viewModel = viewModel,
                    uiState = uiState,
                    dictionaryEntries = dictionaryEntries,
                    collections = collections
                )
            }
        }
    }
}

private data class NavDest(
    val tab: MainTab,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TranslatorAppShell(
    viewModel: TranslatorViewModel,
    uiState: TranslatorUiState,
    dictionaryEntries: List<DictionaryEntryEntity>,
    collections: List<TerminologyCollectionEntity>
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    BackHandler(enabled = uiState.activeTab != MainTab.PLAYER_STUDIO) {
        viewModel.selectTab(MainTab.PLAYER_STUDIO)
    }

    // Zero-permission Android Photo Picker for videos
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.importVideoUri(uri)
    }

    // Zero-permission SAF OpenDocument for SRT / VTT / ASS / SSA / TXT subtitles
    val subtitlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importSubtitleUri(uri)
    }

    val destinations = remember {
        listOf(
            NavDest(MainTab.PLAYER_STUDIO, "المشغل", Icons.Filled.Subtitles, Icons.Outlined.Subtitles, "nav_player"),
            NavDest(MainTab.DICTIONARY, "القاموس", Icons.Filled.Book, Icons.Outlined.Book, "nav_dictionary"),
            NavDest(MainTab.LANGUAGES, "اللغات", Icons.Filled.Language, Icons.Outlined.Language, "nav_languages"),
            NavDest(MainTab.SETTINGS, "الإعدادات", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useRail) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    destinations.forEach { d ->
                        val selected = uiState.activeTab == d.tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { viewModel.selectTab(d.tab) },
                            icon = { Icon(if (selected) d.selectedIcon else d.unselectedIcon, contentDescription = d.label) },
                            label = { Text(d.label) },
                            modifier = Modifier.testTag(d.testTag)
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    CenterAlignedTopAppBar(
                        title = {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        },
                        actions = {
                            IconButton(
                                onClick = { viewModel.toggleDarkTheme(!uiState.darkTheme) },
                                modifier = Modifier.testTag("topbar_theme_toggle")
                            ) {
                                Icon(
                                    imageVector = if (uiState.darkTheme) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                                    contentDescription = if (uiState.darkTheme) "الوضع الفاتح" else "الوضع الداكن",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        },
                        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background
                        )
                    )
                },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 4.dp
                        ) {
                            destinations.forEach { d ->
                                val selected = uiState.activeTab == d.tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(d.tab) },
                                    icon = { Icon(if (selected) d.selectedIcon else d.unselectedIcon, contentDescription = d.label) },
                                    label = { Text(d.label) },
                                    modifier = Modifier.testTag(d.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                val mod = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)

                when (uiState.activeTab) {
                    MainTab.PLAYER_STUDIO -> PlayerStudioScreen(
                        uiState = uiState,
                        onImportVideo = {
                            videoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        onImportSubtitle = {
                            subtitlePicker.launch(arrayOf("*/*"))
                        },
                        onSelectSourceLang = viewModel::setSourceLanguage,
                        onSelectTargetLang = viewModel::setTargetLanguage,
                        onTranslateAll = { viewModel.translateAllSubtitles(retranslateExisting = true) },
                        onCancelTranslation = viewModel::cancelTranslation,
                        onPlayheadTick = viewModel::onVideoPlayheadTick,
                        onAdjustSyncMs = viewModel::adjustSyncOffsetMs,
                        onResetSync = viewModel::resetSyncOffset,
                        onCycleDisplayMode = viewModel::cycleDisplayMode,
                        onFontSizeChange = viewModel::updateFontSize,
                        onColorChange = viewModel::updateTextColor,
                        onBgOpacityChange = viewModel::updateBackgroundOpacity,
                        onSeekTo = viewModel::requestSeekTo,
                        onSeekConsumed = viewModel::consumeSeekRequest,
                        onRunQc = viewModel::runQualityCheck,
                        onDismissQc = viewModel::dismissQcDialog,
                        onRetranslateFlagged = viewModel::retranslateFlaggedCues,
                        onOpenCueEditor = viewModel::openCueEditor,
                        onDismissCueEditor = viewModel::dismissCueEditor,
                        onSaveCueEdit = viewModel::saveCueEdit,
                        onExportSubtitles = viewModel::exportSubtitles,
                        modifier = mod
                    )

                    MainTab.DICTIONARY -> DictionaryScreen(
                        entries = dictionaryEntries,
                        collections = collections,
                        defaultTargetLang = uiState.targetLangCode,
                        onAddEntry = viewModel::addDictionaryEntry,
                        onToggleEntry = viewModel::toggleDictionaryEntry,
                        onDeleteEntry = viewModel::deleteDictionaryEntry,
                        onCreateCollection = viewModel::createCollection,
                        modifier = mod
                    )

                    MainTab.LANGUAGES -> LanguagesScreen(
                        downloadedPackCodes = uiState.downloadedPackCodes,
                        downloadingPacks = uiState.downloadingPacks,
                        onDownloadPack = viewModel::downloadLanguagePack,
                        onDeletePack = viewModel::deleteLanguagePack,
                        onRefresh = viewModel::refreshDownloadedPacks,
                        modifier = mod
                    )

                    MainTab.SETTINGS -> SettingsScreen(
                        darkTheme = uiState.darkTheme,
                        uiRtlArabic = uiState.uiRtlArabic,
                        engineMode = uiState.engineMode,
                        customLibreUrl = uiState.customLibreTranslateUrl,
                        realTimeTranslateOnPlay = uiState.realTimeTranslateOnPlay,
                        onToggleDarkTheme = viewModel::toggleDarkTheme,
                        onToggleUiRtlArabic = viewModel::toggleUiDirectionArabic,
                        onSelectEngineMode = viewModel::setEngineMode,
                        onCustomLibreUrlChange = viewModel::setCustomLibreTranslateUrl,
                        onToggleRealTimeTranslate = viewModel::setRealTimeTranslateOnPlay,
                        modifier = mod
                    )
                }
            }
        }
    }
}
