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
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.ui.AppTab
import com.example.ui.StudioViewModel
import com.example.ui.screens.DownloaderScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.SadaDubTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1 (MANDATORY): Configure Firebase App Check with launch intent BEFORE UI/ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(Color.Transparent.toArgb())
        )

        setContent {
            val viewModel: StudioViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val savedProjects by viewModel.savedProjects.collectAsStateWithLifecycle()

            LaunchedEffect(uiState.darkTheme) {
                val barStyle = if (uiState.darkTheme) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    )
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
            }

            SadaDubTheme(darkTheme = uiState.darkTheme) {
                SadaDubAppShell(
                    viewModel = viewModel,
                    uiState = uiState,
                    savedProjects = savedProjects
                )
            }
        }
    }
}

private data class NavDestination(
    val tab: AppTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SadaDubAppShell(
    viewModel: StudioViewModel,
    uiState: com.example.ui.StudioUiState,
    savedProjects: List<com.example.data.DubProjectEntity>
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.statusBannerMessage) {
        val msg = uiState.statusBannerMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearBannerMessage()
        }
    }

    // Handle back button cleanly when on non-Studio tabs
    BackHandler(enabled = uiState.activeTab != AppTab.STUDIO) {
        viewModel.selectTab(AppTab.STUDIO)
    }

    // Zero-permission Android Photo Picker for videos
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.importVideoUri(uri)
        }
    }

    // Zero-permission Storage Access Framework file picker for MKV/WEBM/MOV files
    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importVideoUri(uri)
        }
    }

    val destinations = remember {
        listOf(
            NavDestination(AppTab.STUDIO, R.string.nav_studio, Icons.Filled.GraphicEq, Icons.Outlined.GraphicEq, "nav_studio"),
            NavDestination(AppTab.DOWNLOADER, R.string.nav_downloader, Icons.Filled.Download, Icons.Outlined.Download, "nav_downloader"),
            NavDestination(AppTab.LIBRARY, R.string.nav_library, Icons.Filled.VideoLibrary, Icons.Outlined.VideoLibrary, "nav_library"),
            NavDestination(AppTab.SETTINGS, R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavRail) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    destinations.forEach { dest ->
                        val selected = uiState.activeTab == dest.tab
                        NavigationRailItem(
                            selected = selected,
                            onClick = { viewModel.selectTab(dest.tab) },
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

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
                                    contentDescription = if (uiState.darkTheme) "التبديل إلى الوضع الفاتح" else "التبديل إلى الوضع الداكن",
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
                    if (!useNavRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 4.dp
                        ) {
                            destinations.forEach { dest ->
                                val selected = uiState.activeTab == dest.tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(dest.tab) },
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
                val contentMod = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)

                when (uiState.activeTab) {
                    AppTab.STUDIO -> StudioScreen(
                        uiState = uiState,
                        onPickVideoGallery = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        onPickVideoFiles = {
                            documentPickerLauncher.launch(arrayOf("video/*"))
                        },
                        onGoToDownloader = { viewModel.selectTab(AppTab.DOWNLOADER) },
                        onSelectLanguage = viewModel::setTargetLanguage,
                        onSelectVoiceStyle = viewModel::setVoiceStyle,
                        onOriginalVolumeChange = viewModel::setOriginalVolume,
                        onDubbedVolumeChange = viewModel::setDubbedVolume,
                        onToggleTrack = viewModel::setPlayDubbedTrack,
                        onToggleSubtitles = viewModel::setShowSubtitles,
                        onStartTranslateAndDub = viewModel::startFullTranslateAndDub,
                        onRedubOnly = viewModel::redubWithCurrentSettings,
                        onRetranslateLanguage = viewModel::retranslateToSelectedLanguage,
                        onPreviewSegment = viewModel::previewSegmentVoice,
                        onEditSegment = viewModel::openSegmentEditor,
                        onSaveEditedSegment = viewModel::updateSegment,
                        onDismissSegmentEditor = viewModel::dismissSegmentEditor,
                        onSaveToGallery = viewModel::saveCurrentVideoToGallery,
                        onExportSrt = viewModel::exportAndShareSrt,
                        onShareVideo = viewModel::shareCurrentVideo,
                        onNewSession = viewModel::startNewVideoSession,
                        onDismissError = viewModel::clearPipelineError,
                        modifier = contentMod
                    )

                    AppTab.DOWNLOADER -> DownloaderScreen(
                        urlInput = uiState.downloadUrlInput,
                        downloadState = uiState.downloadState,
                        onUrlChange = viewModel::onDownloadUrlChanged,
                        onStartDownload = viewModel::startVideoDownload,
                        onCancelDownload = viewModel::cancelDownload,
                        onOpenInStudio = viewModel::openDownloadedFileInStudio,
                        onSaveToGallery = viewModel::saveDownloadedFileToGallery,
                        modifier = contentMod
                    )

                    AppTab.LIBRARY -> LibraryScreen(
                        projects = savedProjects,
                        onOpenProject = viewModel::openProject,
                        onDeleteProject = viewModel::deleteProject,
                        onGoToStudio = { viewModel.selectTab(AppTab.STUDIO) },
                        modifier = contentMod
                    )

                    AppTab.SETTINGS -> SettingsScreen(
                        darkTheme = uiState.darkTheme,
                        onToggleDarkTheme = viewModel::toggleDarkTheme,
                        modifier = contentMod
                    )
                }
            }
        }
    }
}
