package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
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
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.data.SadaTab
import com.example.ui.StudioViewModel
import com.example.ui.screens.DownloaderScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.SadaDubTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check safely with launch intent before any UI or ViewModels.
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            val viewModel: StudioViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val projects by viewModel.savedProjects.collectAsStateWithLifecycle()

            LaunchedEffect(uiState.darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (uiState.darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (uiState.darkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
            }

            SadaDubTheme(darkTheme = uiState.darkTheme, rtlLayout = true) {
                SadaDubAppShell(
                    viewModel = viewModel,
                    projects = projects
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SadaDubAppShell(
    viewModel: StudioViewModel,
    projects: List<com.example.data.DubProjectEntity>
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    // Zero-permission Android Photo Picker for videos
    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.importVideoUri(uri)
    }

    // Zero-permission SAF document picker for optional SRT/VTT/ASS/SSA/TXT files
    val subtitlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importSubtitleForFreeDubbing(uri)
    }

    // On-device speech capture (works without Firebase for dictating or capturing video dialogue)
    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.setListeningSpeech(false)
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
        if (!spoken.isNullOrBlank()) {
            viewModel.dubFromScriptText(spoken)
        }
    }

    val launchSpeechIntent: () -> Unit = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "تحدث أو شغّل صوت الفيديو للتحويل التلقائي إلى دبلجة")
        }
        runCatching {
            viewModel.setListeningSpeech(true)
            speechLauncher.launch(intent)
        }.onFailure {
            viewModel.setListeningSpeech(false)
            viewModel.setShowScriptDialog(true)
        }
    }

    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchSpeechIntent()
        } else {
            viewModel.setShowScriptDialog(true)
        }
    }

    val requestSpeechCapture: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchSpeechIntent()
        } else {
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val navItems = listOf(
        Triple(SadaTab.STUDIO, "الاستوديو", Icons.Rounded.GraphicEq),
        Triple(SadaTab.DOWNLOADER, "تنزيل فيديو", Icons.Rounded.Download),
        Triple(SadaTab.LIBRARY, "مشاريعي", Icons.Rounded.VideoLibrary),
        Triple(SadaTab.SETTINGS, "الإعدادات", Icons.Rounded.Settings)
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 680.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = "صدى الدبلجة",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = { viewModel.toggleDarkTheme(!uiState.darkTheme) },
                            modifier = Modifier.size(48.dp).testTag("topbar_theme_toggle")
                        ) {
                            Icon(
                                imageVector = if (uiState.darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                contentDescription = if (uiState.darkTheme) "تفعيل الوضع الفاتح" else "تفعيل الوضع الداكن",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        navItems.forEach { (tab, label, icon) ->
                            NavigationBarItem(
                                selected = uiState.activeTab == tab,
                                onClick = { viewModel.selectTab(tab) },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("nav_${tab.name}")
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
                if (useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        navItems.forEach { (tab, label, icon) ->
                            NavigationRailItem(
                                selected = uiState.activeTab == tab,
                                onClick = { viewModel.selectTab(tab) },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("rail_${tab.name}")
                            )
                        }
                    }
                }

                when (uiState.activeTab) {
                    SadaTab.STUDIO -> StudioScreen(
                        uiState = uiState,
                        onPickVideo = {
                            videoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        onPickSubtitleFile = {
                            subtitlePicker.launch(arrayOf("*/*"))
                        },
                        onOpenDownloader = { viewModel.selectTab(SadaTab.DOWNLOADER) },
                        onOpenScriptDialog = { viewModel.setShowScriptDialog(true) },
                        onDismissScriptDialog = { viewModel.setShowScriptDialog(false) },
                        onConfirmScript = viewModel::dubFromScriptText,
                        onStartSpeechCapture = requestSpeechCapture,
                        onSelectLanguage = viewModel::selectLanguage,
                        onSelectVoiceStyle = viewModel::selectVoiceStyle,
                        onOriginalVolumeChange = viewModel::setOriginalVolume,
                        onDubbedVolumeChange = viewModel::setDubbedVolume,
                        onToggleShowSubtitles = viewModel::setShowSubtitles,
                        onToggleTrack = viewModel::setPlayDubbedTrack,
                        onStartAutoDub = viewModel::startAutoTranslateAndDub,
                        onRedubEdits = viewModel::redubWithCurrentEdits,
                        onSaveGallery = viewModel::saveDubbedVideoToGallery,
                        onExportSrt = viewModel::exportSrtSubtitles,
                        onShareVideo = viewModel::shareCurrentVideo,
                        onPreviewSegment = viewModel::previewSegmentVoice,
                        onEditSegment = viewModel::openSegmentEditor,
                        onDismissSegmentEditor = { viewModel.openSegmentEditor(null) },
                        onSaveEditedSegment = viewModel::saveEditedSegment,
                        onDismissError = viewModel::dismissError,
                        modifier = Modifier.weight(1f)
                    )

                    SadaTab.DOWNLOADER -> DownloaderScreen(
                        state = uiState.downloader,
                        onUrlChange = viewModel::updateDownloadUrl,
                        onStartDownload = viewModel::startVideoDownload,
                        onOpenInStudio = viewModel::openDownloadedInStudio,
                        onSaveGallery = viewModel::saveDownloadedToGallery,
                        modifier = Modifier.weight(1f)
                    )

                    SadaTab.LIBRARY -> LibraryScreen(
                        projects = projects,
                        onOpenProject = viewModel::openProjectInStudio,
                        onDeleteProject = viewModel::deleteProject,
                        onGoToStudio = { viewModel.selectTab(SadaTab.STUDIO) },
                        modifier = Modifier.weight(1f)
                    )

                    SadaTab.SETTINGS -> SettingsScreen(
                        darkTheme = uiState.darkTheme,
                        enginePreference = uiState.enginePreference,
                        firebaseAvailable = uiState.firebaseAvailable,
                        onToggleDarkTheme = viewModel::toggleDarkTheme,
                        onSelectEnginePreference = viewModel::setEnginePreference,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
