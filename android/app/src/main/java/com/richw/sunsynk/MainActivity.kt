package com.richw.sunsynk

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.richw.sunsynk.ui.ConfigScreen
import com.richw.sunsynk.ui.DataSourcesScreen
import com.richw.sunsynk.ui.LoginScreen
import com.richw.sunsynk.ui.MainScreen
import com.richw.sunsynk.ui.ResultsScreen
import com.richw.sunsynk.ui.TariffEditorScreen
import com.richw.sunsynk.ui.TariffsScreen
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val credStore = CredentialStore(this)
        val configStore = ConfigStore(this)
        val tariffStore = TariffStore(this)
        val prefsStore = PrefsStore(this)
        val defaultSettings = configStore.load()
        com.richw.sunsynk.backup.PhoneBackup.schedule(this)   // monthly S3 backup, if set up

        setContent {
            var themeMode by remember { mutableStateOf(prefsStore.themeMode) }
            val darkTheme = when (themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView)
                    .isAppearanceLightStatusBars = !darkTheme
            }

            MaterialTheme(colorScheme = if (darkTheme) darkColorScheme() else lightColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    App(
                        credStore = credStore,
                        configStore = configStore,
                        tariffStore = tariffStore,
                        defaultSettings = defaultSettings,
                        themeMode = themeMode,
                        onThemeChange = { mode ->
                            prefsStore.themeMode = mode
                            themeMode = mode
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun App(
    credStore: CredentialStore,
    configStore: ConfigStore,
    tariffStore: TariffStore,
    defaultSettings: AppSettings,
    themeMode: ThemeMode,
    onThemeChange: (ThemeMode) -> Unit,
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm: AnalysisViewModel = viewModel(factory = AnalysisViewModel.Factory(context))
    val state by vm.state.collectAsStateWithLifecycle()
    // Activity-scoped so the front page's Sync and the Data sources screen share one state.
    val sourcesVm: DataSourcesViewModel = viewModel(factory = DataSourcesViewModel.Factory(context))

    var settings by remember { mutableStateOf(defaultSettings) }
    var username by remember { mutableStateOf(credStore.username) }
    var password by remember { mutableStateOf(credStore.password) }
    var isExporting by remember { mutableStateOf(false) }

    val startDest = if (credStore.hasCredentials()) "main" else "login"

    NavHost(navController, startDestination = startDest) {
        composable("login") {
            LoginScreen(
                initialUsername = credStore.username,
                initialPassword = credStore.password,
                onSave = { u, p ->
                    credStore.username = u
                    credStore.password = p
                    username = u
                    password = p
                    navController.navigate("main") {
                        popUpTo("login") { inclusive = true }
                    }
                }
            )
        }
        composable("main") {
            var tab by rememberSaveable { mutableIntStateOf(0) }
            val tariffsVm: TariffsViewModel = viewModel(factory = TariffsViewModel.Factory(context))
            val evVm: EvSavingsViewModel = viewModel(factory = EvSavingsViewModel.Factory(context))
            // A finished analysis run saves new charging days: pick them up for the EV tab.
            LaunchedEffect(state) { if (state is AnalysisState.Done) evVm.onShown() }
            val sunsynkUi by sourcesVm.sunsynk.collectAsStateWithLifecycle()
            // Credentials changed under Data sources: use them for the next analysis run.
            LaunchedEffect(sunsynkUi.step) {
                username = credStore.username
                password = credStore.password
            }
            val fuseUi by sourcesVm.fuse.collectAsStateWithLifecycle()
            val indraUi by sourcesVm.indra.collectAsStateWithLifecycle()
            val eonUi by sourcesVm.eon.collectAsStateWithLifecycle()
            val electroverseUi by sourcesVm.electroverse.collectAsStateWithLifecycle()
            val sources = listOf("Sunsynk" to sunsynkUi, "Fuse" to fuseUi, "Indra" to indraUi, "E.ON Next" to eonUi,
                "Electroverse" to electroverseUi)
            var syncNote by rememberSaveable { mutableStateOf("") }
            // New Electroverse receipts feed the EV tab's public charging.
            val syncing = sources.any { it.second.busy }
            LaunchedEffect(syncing) { if (!syncing) evVm.onShown() }
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    if (tab == 1) {
                        TariffsScreen(tariffsVm, onCompare = { tab = 2 })
                    } else if (tab == 2) {
                        com.richw.sunsynk.ui.CompareScreen(tariffsVm)
                    } else if (tab == 3) {
                        com.richw.sunsynk.ui.EvSavingsScreen(evVm)
                    } else {
                        MainScreen(
                            settings = settings,
                            username = username,
                            state = state,
                            isExporting = isExporting,
                            onRunAnalysis = { vm.runAnalysis(settings, username, password) },
                            onCancel = { vm.cancel() },
                            onViewResult = { navController.navigate("results") },
                            onEditConfig = { navController.navigate("config") },
                            onDataSources = { navController.navigate("sources") },
                            sources = sources,
                            syncNote = syncNote,
                            onSync = {
                                syncNote = if (sourcesVm.syncAll() == 0)
                                    "No data sources are signed in — sign in under Configure data sources" else ""
                            },
                            onExport = {
                                if (!isExporting) {
                                    isExporting = true
                                    scope.launch {
                                        try {
                                            val store = ExportStore(context)
                                            val zip = withContext(Dispatchers.IO) { store.createZip() }
                                            store.share(zip)
                                        } finally {
                                            isExporting = false
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
                NavigationBar {
                    NavigationBarItem(selected = tab == 0, onClick = { tab = 0 },
                        icon = { Icon(Icons.Default.Analytics, contentDescription = null) },
                        label = { Text("Analysis") })
                    NavigationBarItem(selected = tab == 1, onClick = { tab = 1 },
                        icon = { Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null) },
                        label = { Text("Tariffs") })
                    val tariffsState by tariffsVm.state.collectAsStateWithLifecycle()
                    NavigationBarItem(selected = tab == 2, onClick = { tab = 2 },
                        enabled = tariffsState.compare.size == 2,
                        icon = { Icon(Icons.Default.ViewColumn, contentDescription = null) },
                        label = { Text("Compare") })
                    NavigationBarItem(selected = tab == 3, onClick = { tab = 3 },
                        icon = { Icon(Icons.Default.ElectricCar, contentDescription = null) },
                        label = { Text("EV") })
                }
            }
        }
        composable("sources") {
            DataSourcesScreen(vm = sourcesVm, onBack = { navController.popBackStack() })
        }
        composable("results") {
            val result = (state as? AnalysisState.Done)?.result
            if (result != null) {
                ResultsScreen(result = result, onBack = { navController.popBackStack() })
            }
        }
        composable("config") {
            val availableFiles = configStore.availablePriceFiles()
            var editedFiles by remember { mutableStateOf(availableFiles.filter { tariffStore.isEdited(it) }.toSet()) }
            ConfigScreen(
                initial = settings,
                availablePriceFiles = availableFiles,
                editedTariffFiles = editedFiles,
                themeMode = themeMode,
                onThemeChange = onThemeChange,
                onSave = { updated ->
                    configStore.save(updated)
                    settings = updated
                },
                onBack = { navController.popBackStack() },
                onEditTariff = { filename ->
                    tariffStore.ensureExternal(filename)
                    editedFiles = editedFiles + filename
                    navController.navigate("tariff/${android.net.Uri.encode(filename)}")
                },
                onDeleteTariff = { filename ->
                    tariffStore.delete(filename)
                    editedFiles = editedFiles - filename
                },
            )
        }
        composable("tariff/{filename}") { backStack ->
            val filename = android.net.Uri.decode(
                backStack.arguments?.getString("filename") ?: ""
            )
            if (filename.isNotBlank()) {
                val periods = remember(filename) { tariffStore.load(filename) }
                TariffEditorScreen(
                    filename = filename,
                    initialPeriods = periods,
                    onSave = { updated -> tariffStore.save(filename, updated) },
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}
