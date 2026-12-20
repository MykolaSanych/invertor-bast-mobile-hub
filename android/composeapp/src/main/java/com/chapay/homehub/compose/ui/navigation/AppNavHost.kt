package com.chapay.homehub.compose.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.chapay.homehub.compose.ui.DashboardViewModel
import com.chapay.homehub.compose.ui.components.LandscapeInPortrait
import com.chapay.homehub.compose.data.MainTab
import com.chapay.homehub.compose.ui.screens.CameraFullscreenScreen
import com.chapay.homehub.compose.ui.screens.CamerasScreen
import com.chapay.homehub.compose.ui.screens.DashboardScreen
import com.chapay.homehub.compose.ui.screens.DeviceControlScreen
import com.chapay.homehub.compose.ui.screens.EnergyChartScreen
import com.chapay.homehub.compose.ui.screens.InverterChargerPriorityScreen
import com.chapay.homehub.compose.ui.screens.InverterOutputPriorityScreen
import com.chapay.homehub.compose.ui.screens.JournalScreen
import com.chapay.homehub.compose.ui.screens.NotificationSettingsScreen
import com.chapay.homehub.compose.ui.screens.RouterScreen
import com.chapay.homehub.compose.ui.screens.SchemeScreen
import com.chapay.homehub.compose.ui.screens.SettingsScreen
import com.chapay.homehub.compose.ui.screens.SirioScreen
import com.chapay.homehub.compose.ui.screens.VoltageHistoryScreen
import kotlinx.coroutines.launch

private const val ROUTE_MAIN = "main"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_NOTIFICATIONS = "notification_settings"
private const val ROUTE_DEVICE = "device/{key}"
// Два ОКРЕМІ екрани (не один спільний з "фокусом") - клік по сонцю й клік по АКБ
// повинні відкривати дві різні дії керування, а не той самий екран з різною прокруткою.
private const val ROUTE_INVERTER_OUTPUT = "inverter_output_priority"
private const val ROUTE_INVERTER_CHARGER = "inverter_charger_priority"
private const val ROUTE_JOURNAL_DEVICE = "journal_device/{device}"
private const val ROUTE_VOLTAGE_HISTORY = "voltage_history/{metric}"
private const val ROUTE_SIRIO = "sirio"

private const val ROUTE_CAMERA_FULL = "camera_full/{cam}"

// Вкладки головного екрана - сторінки одного горизонтально-гортаного пейджера (без
// нижнього меню: свайп або тап по крапочках). Які вкладки і в якому порядку -
// налаштовує користувач (Налаштування -> Вкладки, див. MainTab); "Дім" є завжди і
// стартова сторінка - саме він. "Графік" - повернутий на 90° екран, крізь який
// горизонтальний свайп пейджера не проходить, тож типово він крайній правий; якщо
// його поставити всередину, далі звідти - лише тапом по крапочках.

@Composable
fun AppNavHost(
    viewModel: DashboardViewModel,
    navController: NavHostController = rememberNavController(),
    openCamera: kotlinx.coroutines.flow.MutableStateFlow<String?>? = null,
) {
    val uiState by viewModel.uiState.collectAsState()
    // Дотик до сповіщення про рух - одразу на камеру.
    val camToOpen = openCamera?.collectAsState()?.value
    androidx.compose.runtime.LaunchedEffect(camToOpen) {
        if (camToOpen != null) {
            openCamera.value = null
            navController.navigate("camera_full/$camToOpen") { launchSingleTop = true }
        }
    }
    val inverterSettingsState by viewModel.inverterSettings.collectAsState()
    val scope = rememberCoroutineScope()

    // focus: "output" (плитка сонця) чи "charger" (плитка АКБ) - які РІЗНІ дії керування
    // відкрити; це не той самий екран з різною прокруткою, а два окремі призначення.
    fun openInverterSettings(focus: String) {
        if (!inverterSettingsState.loading) {
            scope.launch {
                // Плитка сонця/АКБ: запит режимів відправляється ДО відкриття екрана
                // (він триває, поки на плитці крутиться індикатор), а не після.
                viewModel.loadInverterSettings()
                navController.navigate(if (focus == "charger") ROUTE_INVERTER_CHARGER else ROUTE_INVERTER_OUTPUT)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        NavHost(navController = navController, startDestination = ROUTE_MAIN) {
            composable(ROUTE_MAIN) {
                MainPager(
                    viewModel = viewModel,
                    onOpenDevice = { key -> navController.navigate("device/$key") },
                    onOpenSettings = { navController.navigate(ROUTE_SETTINGS) },
                    onOpenInverterSettings = ::openInverterSettings,
                    onOpenJournal = { device -> navController.navigate("journal_device/$device") },
                    onOpenVoltageChart = { metric -> navController.navigate("voltage_history/$metric") },
                    onOpenSirio = { navController.navigate(ROUTE_SIRIO) },
                    onOpenCamera = { cam -> navController.navigate("camera_full/$cam") },
                )
            }
            composable(
                ROUTE_CAMERA_FULL,
                arguments = listOf(navArgument("cam") { type = NavType.StringType }),
            ) { backStack ->
                CameraFullscreenScreen(
                    config = uiState.config,
                    camId = backStack.arguments?.getString("cam") ?: "",
                    onBack = { navController.popBackStack() },
                )
            }
            composable(ROUTE_DEVICE) { backStack ->
                val key = backStack.arguments?.getString("key") ?: ""
                DeviceControlScreen(
                    deviceKey = key,
                    uiState = uiState,
                    onSetMode = { mode ->
                        when (key) {
                            "grid" -> viewModel.setInverterGridMode(mode)
                            "load" -> viewModel.setInverterLoadMode(mode)
                            "boiler1" -> viewModel.setBoiler1Mode(mode)
                            "pump" -> viewModel.setPumpMode(mode)
                            "boiler2" -> viewModel.setBoiler2Mode(mode)
                        }
                    },
                    onSetLock = when (key) {
                        "load" -> viewModel::setLoadLock
                        "boiler1" -> viewModel::setBoiler1Lock
                        "pump" -> viewModel::setPumpLock
                        "boiler2" -> viewModel::setBoiler2Lock
                        else -> null
                    },
                    onSetAutoWindow = { enabled, start, end ->
                        when (key) {
                            "boiler1" -> viewModel.setBoiler1AutoWindow(enabled, start, end)
                            "pump" -> viewModel.setPumpAutoWindow(enabled, start, end)
                            "boiler2" -> viewModel.setBoiler2AutoWindow(enabled, start, end)
                        }
                    },
                    // key тут - те саме значення, що й ключ журнального фільтра
                    // (grid/load/boiler1/pump/boiler2 - див. DEVICE_TITLES у JournalScreen).
                    onOpenJournal = { navController.navigate("journal_device/$key") },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(ROUTE_INVERTER_OUTPUT) {
                InverterOutputPriorityScreen(
                    state = inverterSettingsState,
                    onRefresh = { scope.launch { viewModel.loadInverterSettings() } },
                    onSetOutput = viewModel::setInverterOutputPriority,
                    onSetAuto = viewModel::setInverterOutputAuto,
                    onOpenJournal = { navController.navigate("journal_device/pv") },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(ROUTE_INVERTER_CHARGER) {
                InverterChargerPriorityScreen(
                    state = inverterSettingsState,
                    onRefresh = { scope.launch { viewModel.loadInverterSettings() } },
                    onSetCharger = viewModel::setInverterChargerPriority,
                    onOpenJournal = { navController.navigate("journal_device/battery") },
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                ROUTE_JOURNAL_DEVICE,
                arguments = listOf(navArgument("device") { type = NavType.StringType }),
            ) { backStack ->
                val device = backStack.arguments?.getString("device") ?: ""
                JournalScreen(
                    config = uiState.config,
                    repository = viewModel.repository,
                    deviceFilter = device,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(
                ROUTE_VOLTAGE_HISTORY,
                arguments = listOf(navArgument("metric") { type = NavType.StringType }),
            ) { backStack ->
                val metric = backStack.arguments?.getString("metric") ?: "grid"
                LandscapeInPortrait {
                    VoltageHistoryScreen(
                        config = uiState.config,
                        repository = viewModel.repository,
                        metric = metric,
                        onBack = { navController.popBackStack() },
                    )
                }
            }
            composable(ROUTE_SIRIO) {
                SirioScreen(
                    config = uiState.config,
                    repository = viewModel.repository,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(ROUTE_SETTINGS) {
                SettingsScreen(
                    config = uiState.config,
                    onSave = viewModel::setConfig,
                    onBack = { navController.popBackStack() },
                    repository = viewModel.repository,
                    onOpenNotifications = { navController.navigate(ROUTE_NOTIFICATIONS) },
                )
            }
            composable(ROUTE_NOTIFICATIONS) {
                NotificationSettingsScreen(
                    config = uiState.config,
                    onSave = viewModel::setConfig,
                    onBack = { navController.popBackStack() },
                )
            }
        }
    }
}

/**
 * Головні вкладки як сторінки [HorizontalPager] замість нижнього меню: гортаються
 * свайпом ліворуч/праворуч. Набір і порядок - з налаштувань ([MainTab.visible]); при
 * їх зміні пейджер перебудовується і стає на "Дім". Графік (разом із хронологією,
 * вбудованою в той самий екран - [TimelineBody] всередині [EnergyChartScreen]) -
 * "ландшафтний" екран, але сама сторінка лишається портретною: [LandscapeInPortrait]
 * повертає вміст на 90° на місці, замість реального повороту пристрою, - і саме тому
 * свайп пейджера (тепер фізично вертикальний усередині цієї вкладки) не конфліктує зі
 * скролом/масштабом/курсором графіків (фізично горизонтальним там), див. chartGestures.
 */
@Composable
private fun MainPager(
    viewModel: DashboardViewModel,
    onOpenDevice: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenInverterSettings: (String) -> Unit,
    onOpenJournal: (String) -> Unit,
    onOpenVoltageChart: (String) -> Unit,
    onOpenSirio: () -> Unit,
    onOpenCamera: (String) -> Unit,
) {
    val uiState by viewModel.uiState.collectAsState()
    val tabs = MainTab.visible(uiState.config.tabOrder, uiState.config.hiddenTabs)

    // key(tabs): інший набір/порядок вкладок - новий стан пейджера зі стартом на "Дім"
    // (інакше поточний індекс указував би вже на іншу вкладку).
    key(tabs) {
        val startPage = tabs.indexOf(MainTab.DASHBOARD).coerceAtLeast(0)
        val pagerState = rememberPagerState(initialPage = startPage, pageCount = { tabs.size })
        val pagerScope = rememberCoroutineScope()

        Box(Modifier.fillMaxSize()) {
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                when (tabs[page]) {
                    MainTab.DASHBOARD -> DashboardScreen(
                        uiState = uiState,
                        onRefresh = viewModel::refreshNow,
                        onOpenSettings = onOpenSettings,
                        onTriggerGate = viewModel::triggerGate,
                        onToggleLight = viewModel::toggleGarageLight,
                        onOpenJournal = onOpenJournal,
                        onOpenVoltageChart = onOpenVoltageChart,
                        onOpenSirio = onOpenSirio,
                        viewModel = viewModel,
                    )
                    MainTab.SCHEME -> SchemeScreen(
                        uiState = uiState,
                        onNodeTap = { id ->
                            when (id) {
                                "pv" -> onOpenInverterSettings("output")
                                "battery" -> onOpenInverterSettings("charger")
                                "grid" -> onOpenDevice("grid")
                                "load" -> onOpenDevice("load")
                                "boiler1" -> onOpenDevice("boiler1")
                                "boiler2" -> onOpenDevice("boiler2")
                                "pump" -> onOpenSirio()
                            }
                        },
                        loadInverterConfig = { viewModel.repository.fetchInverterSettings(uiState.config, full = true) },
                        onEditInverterPriority = onOpenInverterSettings,
                        writeInverterSetting = { cmd -> viewModel.repository.setInverterSetting(uiState.config, cmd) },
                        loadInverterRanges = { viewModel.repository.fetchInverterChargeRanges(uiState.config) },
                        queryInverter = { cmd -> viewModel.repository.queryInverter(uiState.config, cmd) },
                        loadInverterFaults = { viewModel.repository.fetchInverterFaults(uiState.config) },
                        clearInverterFaults = { viewModel.repository.clearInverterFaults(uiState.config) },
                    )
                    MainTab.JOURNAL -> JournalScreen(config = uiState.config, repository = viewModel.repository)
                    MainTab.ENERGY -> {
                        val inv = uiState.status.inverter
                        LandscapeInPortrait {
                            EnergyChartScreen(
                                config = uiState.config,
                                repository = viewModel.repository,
                                status = uiState.status,
                                liveTotals = inv?.let { Triple(it.dailyPv, it.dailyHome, it.dailyGrid) },
                            )
                        }
                    }
                    MainTab.ROUTER -> RouterScreen(config = uiState.config)
                    MainTab.CAMERAS -> CamerasScreen(
                        config = uiState.config,
                        onOpenFullscreen = onOpenCamera,
                        onOpenSettings = onOpenSettings,
                    )
                }
            }
            // Крапочки - яка вкладка зараз. КРІМ свайпу їх можна ТАПНУТИ, щоб перейти
            // на вкладку: це єдиний надійний спосіб піти з "Графіка" - той повернутий
            // на 90° екран з'їдає горизонтальні свайпи пейджера (його власний чарт
            // перехоплює горизонтальний жест), тож свайпом звідти не вийти.
            if (tabs.size > 1) {
                PageIndicatorDots(
                    pageCount = tabs.size,
                    currentPage = pagerState.currentPage,
                    onSelectPage = { pagerScope.launch { pagerState.animateScrollToPage(it) } },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun PageIndicatorDots(
    pageCount: Int,
    currentPage: Int,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(pageCount) { i ->
            val active = i == currentPage
            // Велика невидима зона дотику (щоб було легко влучити), а всередині -
            // сама крапка.
            Box(
                Modifier
                    .clip(CircleShape)
                    .clickable { onSelectPage(i) }
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(if (active) 8.dp else 6.dp)
                        .clip(CircleShape)
                        .background(if (active) Color.White.copy(alpha = 0.95f) else Color.White.copy(alpha = 0.4f)),
                )
            }
        }
    }
}
