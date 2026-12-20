package com.chapay.homehub.compose.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.ui.platform.LocalContext
import com.chapay.homehub.compose.data.RouterDeviceKind
import com.chapay.homehub.compose.data.RouterDeviceKinds
import com.chapay.homehub.compose.data.SfpInfo
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SouthEast
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.chapay.homehub.compose.data.AppConfig
import com.chapay.homehub.compose.data.RouterClient
import com.chapay.homehub.compose.data.RouterSettings
import com.chapay.homehub.compose.data.SpeedTestResult
import com.chapay.homehub.compose.data.WifiNetwork
import com.chapay.homehub.compose.ui.RatePoint
import com.chapay.homehub.compose.ui.RouterViewModel
import com.chapay.homehub.compose.ui.theme.AccentBattery
import com.chapay.homehub.compose.ui.theme.AccentGate
import com.chapay.homehub.compose.ui.theme.AccentGrid
import com.chapay.homehub.compose.ui.theme.AccentLoad
import com.chapay.homehub.compose.ui.theme.AccentPump
import com.chapay.homehub.compose.ui.theme.AccentPv
import com.chapay.homehub.compose.ui.theme.OutlineSubtle
import com.chapay.homehub.compose.ui.theme.StatusGood
import com.chapay.homehub.compose.ui.theme.TextMuted
import com.chapay.homehub.compose.ui.theme.TextPrimary
import kotlin.math.roundToInt

@Composable
fun RouterScreen(
    config: AppConfig,
    vm: RouterViewModel = viewModel(),
) {
    val state by vm.state.collectAsState()

    LaunchedEffect(config) { vm.setConfig(config) }
    DisposableEffect(Unit) {
        vm.setActive(true)
        onDispose { vm.setActive(false) }
    }

    var sheetMac by remember { mutableStateOf<String?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var parentalMac by remember { mutableStateOf<String?>(null) }
    var showKidPicker by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var kindOverrides by remember { mutableStateOf(RouterDeviceKinds.load(context)) }
    val snap = state.snapshot
    val access = snap.access

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF181C28), Color(0xFF0A0C14), Color(0xFF05060A)))),
    ) {
        StarField()

        Column(Modifier.fillMaxSize()) {
            // Заголовок у тому ж стилі, що й "Дім"/"Схема" (без суцільної панелі).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(top = 14.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Роутер", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    val dot = when {
                        !state.enabled -> TextMuted
                        snap.reachable -> StatusGood
                        state.loading -> AccentPv
                        else -> AccentLoad
                    }
                    Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { showSettings = true; vm.loadSettings() },
                        enabled = snap.reachable,
                    ) {
                        Icon(Icons.Filled.Settings, contentDescription = "Налаштування роутера", tint = if (snap.reachable) TextPrimary else TextMuted)
                    }
                    IconButton(onClick = vm::refreshNow) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Оновити", tint = TextPrimary)
                    }
                }
            }

            when {
                !state.enabled -> CenteredHint("Вкладку «Роутер» вимкнено.\nУвімкніть її в Налаштуваннях і вкажіть адресу роутера.")
                state.loading && !snap.reachable -> CenteredSpinner()
                !snap.reachable -> CenteredHint(
                    "Роутер недоступний" + (snap.error?.let { "\n$it" } ?: "") +
                        "\n\nПеревірте, що ви в домашній мережі (або Tailscale), на MikroTik " +
                        "увімкнено www-ssl і логін/пароль користувача роутера правильні.",
                )
                else -> RouterContent(
                    vm = vm,
                    kindOverrides = kindOverrides,
                    onOpenClient = { sheetMac = it },
                    onOpenParental = { parentalMac = it },
                    onAddKid = { showKidPicker = true },
                )
            }
        }

        sheetMac?.let { mac ->
            val client = snap.clients.firstOrNull { it.mac == mac }
            if (client != null) {
                ModalSheet(onDismiss = { sheetMac = null }) {
                    RouterClientSheet(
                        client = client,
                        busy = state.actionBusy,
                        isCamera = client.ip.isNotBlank() && client.ip in access.cloud.cameraIps,
                        isKid = mac in access.parental,
                        accessLoaded = access.loaded,
                        onSetAlias = { vm.setAlias(mac, it) },
                        onSetStaticIp = { ip, alias -> vm.setStaticIp(mac, ip, alias) },
                        onClearStaticIp = { vm.clearStaticIp(mac) },
                        onBlock = { vm.blockMac(mac) },
                        onUnblock = { vm.unblockMac(mac) },
                        onCamera = { vm.setCamera(client, it) },
                        onParental = { sheetMac = null; parentalMac = mac },
                        kindOverride = kindOverrides[mac],
                        kindGuess = RouterDeviceKinds.guess(client, client.ip.isNotBlank() && client.ip in access.cloud.cameraIps, mac in access.parental),
                        onSetKind = { k ->
                            RouterDeviceKinds.set(context, mac, k)
                            kindOverrides = RouterDeviceKinds.load(context)
                        },
                    )
                }
            }
        }

        if (showKidPicker) {
            ModalSheet(onDismiss = { showKidPicker = false }) {
                KidPickerSheet(
                    clients = snap.clients.filter { it.mac !in access.parental && it.iface != "containers" },
                    onPick = { showKidPicker = false; parentalMac = it },
                )
            }
        }

        parentalMac?.let { mac ->
            val client = snap.clients.firstOrNull { it.mac == mac }
            val nowMs = rememberNowMs()
            ModalSheet(onDismiss = { parentalMac = null }) {
                ParentalSheet(
                    mac = mac,
                    client = client,
                    dev = access.parental[mac],
                    kidsDns = client != null && client.ip.isNotBlank() && client.ip in access.kidsDnsIps,
                    routerNow = access.clock?.now(nowMs) ?: java.time.LocalDateTime.now(),
                    nowEpochSec = nowMs / 1000,
                    busy = state.actionBusy,
                    onSaveSchedule = { vm.setSchedule(mac, it) },
                    onPause = { vm.pauseInternet(mac, it) },
                    onBonus = { vm.bonusInternet(mac, it) },
                    onResume = { vm.clearManual(mac) },
                    onKidsDns = { on -> client?.let { vm.setKidsDns(it, on) } },
                    onUnmanage = { vm.unmanage(mac); parentalMac = null },
                )
            }
        }

        if (!showSettings) {
            ActionBanner(
                message = state.actionMessage,
                error = state.actionError,
                modifier = Modifier.align(Alignment.BottomCenter),
                onDismiss = vm::consumeActionMessage,
            )
        }

        if (showSettings) {
            ModalSheet(onDismiss = { showSettings = false }) {
                RouterSettingsSheet(
                    loading = state.settingsLoading,
                    settings = state.settings,
                    busy = state.actionBusy,
                    message = state.actionMessage,
                    error = state.actionError,
                    onSetHostname = { vm.setHostname(it) },
                    onSetWifi = { section, ssid, key, disabled -> vm.setWifi(section, ssid, key, disabled) },
                    onReboot = { vm.rebootRouter() },
                    onForgetCert = { vm.forgetCertificate() },
                )
            }
        }
    }
}

@Composable
private fun RouterContent(
    vm: RouterViewModel,
    kindOverrides: Map<String, RouterDeviceKind>,
    onOpenClient: (String) -> Unit,
    onOpenParental: (String) -> Unit,
    onAddKid: () -> Unit,
) {
    val state by vm.state.collectAsState()
    val snap = state.snapshot
    val ov = snap.overview
    val access = snap.access
    val nowMs = rememberNowMs()

    // Вузли для графіка трафіку - лише ті, що реально присутні в /proc/net/dev.
    val devices = remember(ov.wanDevice, ov.lanDevice, snap.ifaces) {
        val present = snap.ifaces.map { it.name }.toSet()
        buildList {
            if (ov.wanDevice.isNotBlank() && ov.wanDevice in present) add(TrafficNode(ov.wanDevice, "Інтернет", Icons.Filled.Cloud, AccentGrid))
            if (ov.lanDevice in present) add(TrafficNode(ov.lanDevice, "Локальна", Icons.Filled.Lan, AccentBattery))
            if ("containers" in present) add(TrafficNode("containers", "Контейнери", Icons.Filled.Dns, AccentPv))
            present.firstOrNull { it.startsWith("tailscale") || it.startsWith("ts") }?.let { add(TrafficNode(it, "Tailscale", Icons.Filled.Dns, AccentPump)) }
            present.firstOrNull { it.startsWith("zt") }?.let { add(TrafficNode(it, "ZeroTier", Icons.Filled.Dns, AccentLoad)) }
        }
    }
    var selectedDevice by remember(devices) { mutableStateOf(devices.firstOrNull()?.device ?: "") }

    // Фільтр пристроїв: модулі / користувачі / камери (+ лише онлайн).
    var kindFilter by rememberSaveable { mutableStateOf<RouterDeviceKind?>(null) }
    var onlineOnly by rememberSaveable { mutableStateOf(false) }
    val kinds = remember(snap.clients, access, kindOverrides) {
        snap.clients.associate { c ->
            c.mac to RouterDeviceKinds.kindOf(
                c,
                isCamera = c.ip.isNotBlank() && c.ip in access.cloud.cameraIps,
                isKid = c.mac in access.parental,
                overrides = kindOverrides,
            )
        }
    }
    val shownClients = snap.clients.filter { c ->
        (kindFilter == null || kinds[c.mac] == kindFilter) && (!onlineOnly || c.online)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 90.dp),
    ) {
        item { OverviewCard(ov, snap.onlineCount) }
        item {
            ParentalCard(
                access = access,
                clients = snap.clients,
                kidRates = state.kidRates,
                busy = state.actionBusy,
                nowMs = nowMs,
                onOpen = onOpenParental,
                onAdd = onAddKid,
                onPause = { vm.pauseInternet(it, null) },
                onBonus = { vm.bonusInternet(it, 30) },
                onResume = { vm.clearManual(it) },
            )
        }
        item {
            CameraCloudCard(
                access = access,
                clients = snap.clients,
                busy = state.actionBusy,
                nowMs = nowMs,
                onSet = { open, minutes -> vm.setCloud(open, minutes) },
            )
        }
        if (devices.isNotEmpty()) {
            item {
                TrafficCard(
                    nodes = devices,
                    selected = selectedDevice,
                    onSelect = { selectedDevice = it },
                    history = state.trafficByDevice[selectedDevice].orEmpty(),
                )
            }
        }
        item {
            SpeedTestCard(
                wanRunning = state.speedTestRunning,
                wanResult = state.speedTest,
                onRunWan = vm::runSpeedTest,
                pingRunning = state.pingRunning,
                pingResult = state.pingResult,
                onPing = vm::runPing,
            )
        }
        if (snap.services.isNotEmpty()) {
            item { ServicesCard(snap.services) }
        }
        if (snap.logs.isNotEmpty()) {
            item { RouterLogCard(snap.logs) }
        }
        item {
            Text(
                "Пристрої · ${snap.onlineCount} онлайн / ${snap.clients.size}",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp),
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = kindFilter == null,
                    onClick = { kindFilter = null },
                    label = { Text("Усі (${snap.clients.size})") },
                )
                RouterDeviceKind.values().forEach { k ->
                    FilterChip(
                        selected = kindFilter == k,
                        onClick = { kindFilter = if (kindFilter == k) null else k },
                        label = { Text("${k.title} (${kinds.count { it.value == k }})") },
                    )
                }
                FilterChip(
                    selected = onlineOnly,
                    onClick = { onlineOnly = !onlineOnly },
                    label = { Text("Лише онлайн") },
                )
            }
        }
        if (shownClients.isEmpty()) {
            item { Text("Немає пристроїв за цим фільтром.", color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp)) }
        }
        items(shownClients, key = { it.mac }) { client ->
            ClientRow(
                client,
                isCamera = client.ip.isNotBlank() && client.ip in access.cloud.cameraIps,
                isKid = client.mac in access.parental,
                onClick = { onOpenClient(client.mac) },
            )
        }
    }
}

private data class TrafficNode(val device: String, val label: String, val icon: ImageVector, val accent: Color)

// ---- Картка статусу --------------------------------------------------------

@Composable
private fun OverviewCard(ov: com.chapay.homehub.compose.data.RouterOverview, online: Int) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(AccentGrid.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Router, null, tint = AccentGrid, modifier = Modifier.size(24.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(ov.model.ifBlank { "MikroTik" }, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(ov.openwrtVersion.ifBlank { "—" }, color = TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            StatCell("Інтернет", if (ov.wanUp) "є" else "нема", if (ov.wanUp) StatusGood else AccentLoad)
            StatCell("IP WAN", ov.wanIp.ifBlank { "—" }, TextPrimary)
            StatCell("Онлайн", "$online", AccentPv)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            StatCell("Роботи", fmtUptime(ov.uptimeSec), TextPrimary)
            StatCell("CPU", if (ov.cpuLoadPct >= 0) "${ov.cpuLoadPct}%" else "%.2f".format(ov.load1), TextPrimary)
            StatCell("LAN", ov.lanIp.ifBlank { "—" }, TextPrimary)
        }
        if (ov.temperatureC != null || ov.voltageV != null || ov.wanProto.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                StatCell("Темп. роутера", ov.temperatureC?.let { "%.0f°C".format(it) } ?: "—", if ((ov.temperatureC ?: 0.0) > 70) AccentLoad else TextPrimary)
                StatCell("Живлення", ov.voltageV?.let { "%.1f В".format(it) } ?: "—", TextPrimary)
                StatCell("WAN", ov.wanProto.ifBlank { "—" }.uppercase(), TextPrimary)
            }
        }
        ov.sfp?.let { SfpBlock(it) }
        Spacer(Modifier.height(12.dp))
        // Смужка пам'яті.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Memory, null, tint = TextMuted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text("RAM", color = TextMuted, fontSize = 11.sp)
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = 0.08f)),
            ) {
                val frac = ov.memUsedFraction
                val c = if (frac > 0.85f) AccentLoad else AccentBattery
                Box(Modifier.fillMaxWidth(frac).height(8.dp).clip(RoundedCornerShape(4.dp)).background(c))
            }
            Spacer(Modifier.width(8.dp))
            Text("${fmtBytes(ov.memUsed)} / ${fmtBytes(ov.memTotal)}", color = TextMuted, fontSize = 10.sp)
        }
    }
}

/** Оптика: рівень прийому/передачі та температура SFP-модуля (GPON-стік). */
@Composable
private fun SfpBlock(sfp: SfpInfo) {
    Spacer(Modifier.height(12.dp))
    Text(
        "Оптика · " + listOf(sfp.vendor, sfp.part).filter { it.isNotBlank() }.joinToString(" ").ifBlank { sfp.iface },
        color = TextMuted,
        fontSize = 11.sp,
    )
    Spacer(Modifier.height(6.dp))
    // GPON (клас B+): норма прийому −8…−27 дБм; ближче до −27 - запас малий.
    val rx = sfp.rxDbm
    val rxColor = when {
        sfp.rxLoss || rx == null -> AccentLoad
        rx < -27.0 || rx > -8.0 -> AccentLoad
        rx < -25.0 -> AccentPv
        else -> StatusGood
    }
    val t = sfp.tempC
    val tColor = when {
        t == null -> TextPrimary
        t >= 75.0 -> AccentLoad
        t >= 65.0 -> AccentPv
        else -> TextPrimary
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        StatCell("Сигнал прийому", if (sfp.rxLoss) "нема" else rx?.let { "%.1f дБм".format(it) } ?: "—", rxColor)
        StatCell("Передача", sfp.txDbm?.let { "%.1f дБм".format(it) } ?: "—", TextPrimary)
        StatCell("Темп. модуля", t?.let { "%.0f°C".format(it) } ?: "—", tColor)
    }
}

@Composable
private fun StatCell(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 2.dp)) {
        Text(value, color = color, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
        Text(label, color = TextMuted, fontSize = 10.sp, maxLines = 1)
    }
}

// ---- Картка трафіку --------------------------------------------------------

@Composable
private fun TrafficCard(
    nodes: List<TrafficNode>,
    selected: String,
    onSelect: (String) -> Unit,
    history: List<RatePoint>,
) {
    val node = nodes.firstOrNull { it.device == selected } ?: nodes.first()
    val last = history.lastOrNull()
    GlassCard {
        // Перемикач вузлів.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            nodes.forEach { n ->
                val active = n.device == selected
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) n.accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.05f))
                        .border(1.dp, if (active) n.accent.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(10.dp))
                        .clickable { onSelect(n.device) }
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(n.icon, null, tint = if (active) n.accent else TextMuted, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(n.label, color = if (active) TextPrimary else TextMuted, fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // Поточні швидкості.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            RateBadge(Icons.Filled.SouthEast, "Завантаження", last?.rxRate ?: 0, AccentBattery)
            RateBadge(Icons.Filled.NorthEast, "Віддача", last?.txRate ?: 0, AccentPv)
        }
        Spacer(Modifier.height(10.dp))
        TrafficGraph(history = history, rxColor = AccentBattery, txColor = AccentPv)
    }
}

@Composable
private fun RateBadge(icon: ImageVector, label: String, rate: Long, color: Color, overrideText: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Column {
            Text(overrideText ?: fmtRate(rate), color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(label, color = TextMuted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun TrafficGraph(history: List<RatePoint>, rxColor: Color, txColor: Color) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(120.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.035f)),
    ) {
        if (history.size < 2) {
            Text("Збираю дані…", color = TextMuted, fontSize = 11.sp, modifier = Modifier.align(Alignment.Center))
            return@Box
        }
        val maxRate = (history.maxOf { maxOf(it.rxRate, it.txRate) }).coerceAtLeast(1L)
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            val w = size.width
            val h = size.height
            val n = history.size
            fun x(i: Int) = w * i / (n - 1).toFloat()
            fun y(v: Long) = h - (v.toFloat() / maxRate.toFloat()) * h

            // Download - заповнена площа.
            val area = Path().apply {
                moveTo(0f, h)
                history.forEachIndexed { i, p -> lineTo(x(i), y(p.rxRate)) }
                lineTo(w, h)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(rxColor.copy(alpha = 0.35f), rxColor.copy(alpha = 0.02f))))
            val rxLine = Path().apply {
                history.forEachIndexed { i, p -> if (i == 0) moveTo(x(i), y(p.rxRate)) else lineTo(x(i), y(p.rxRate)) }
            }
            drawPath(rxLine, rxColor.copy(alpha = 0.9f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f))
            val txLine = Path().apply {
                history.forEachIndexed { i, p -> if (i == 0) moveTo(x(i), y(p.txRate)) else lineTo(x(i), y(p.txRate)) }
            }
            drawPath(txLine, txColor.copy(alpha = 0.85f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
        }
        Text(
            "пік ${fmtRate(maxRate)}",
            color = TextMuted,
            fontSize = 9.sp,
            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
        )
    }
}

// ---- Тест швидкості --------------------------------------------------------

@Composable
private fun SpeedTestCard(
    wanRunning: Boolean,
    wanResult: SpeedTestResult?,
    onRunWan: () -> Unit,
    pingRunning: Boolean,
    pingResult: String?,
    onPing: (String) -> Unit,
) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Speed, null, tint = AccentPump, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Тест швидкості", color = TextPrimary, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(14.dp))
        SpeedTestRow(
            title = "Інтернет (WAN → Cloudflare)",
            subtitle = "роутер сам завантажує файл - телефонний Wi-Fi не впливає",
            progressNote = "завантаження 25 МБ",
            errorNote = "Нема інтернету або таймаут",
            running = wanRunning,
            result = wanResult,
            onRun = onRunWan,
        )
        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
        Spacer(Modifier.height(12.dp))
        var target by remember { mutableStateOf("8.8.8.8") }
        Text("Пінг із роутера", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Text("перевірка зв'язку роутера з адресою чи сайтом", color = TextMuted, fontSize = 10.sp)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = target,
                onValueChange = { target = it.trim() },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            if (pingRunning) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = AccentPump, strokeWidth = 2.dp)
            } else {
                Button(
                    onClick = { onPing(target) },
                    enabled = target.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentPump.copy(alpha = 0.85f)),
                ) { Text("Пінг") }
            }
        }
        pingResult?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = if (it.endsWith("відповіді")) AccentLoad else StatusGood, fontSize = 12.sp)
        }
    }
}

// ---- Сервіси роутера (контейнери, сервер Budynok) --------------------------

@Composable
private fun ServicesCard(services: List<com.chapay.homehub.compose.data.RouterService>) {
    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Dns, null, tint = AccentGrid, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Сервіси", color = TextPrimary, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        services.forEach { sv ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (sv.ok) StatusGood else AccentLoad))
                Spacer(Modifier.width(8.dp))
                Text(sv.name, color = TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sv.detail, color = TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---- Журнал RouterOS (попередження/помилки) --------------------------------

@Composable
private fun RouterLogCard(lines: List<com.chapay.homehub.compose.data.RouterLogLine>) {
    var expanded by remember { mutableStateOf(false) }
    GlassCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
        ) {
            Icon(Icons.Filled.Router, null, tint = AccentPv, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Журнал роутера", color = TextPrimary, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (expanded) "згорнути" else "${lines.size}", color = TextMuted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(6.dp))
        (if (expanded) lines else lines.take(3)).forEach { l ->
            val bad = l.topics.contains("error") || l.topics.contains("critical")
            Text(
                "${l.time}  ${l.message}",
                color = if (bad) AccentLoad else TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = if (expanded) 4 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun SpeedTestRow(
    title: String,
    subtitle: String,
    progressNote: String,
    errorNote: String,
    running: Boolean,
    result: SpeedTestResult?,
    onRun: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(subtitle, color = TextMuted, fontSize = 10.sp)
        }
        if (running) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = AccentPump, strokeWidth = 2.dp)
        } else {
            Button(
                onClick = onRun,
                colors = ButtonDefaults.buttonColors(containerColor = AccentPump.copy(alpha = 0.85f)),
            ) { Text("Запустити") }
        }
    }
    if (running) {
        Spacer(Modifier.height(8.dp))
        Text("Вимірюю ($progressNote)…", color = TextMuted, fontSize = 11.sp)
    }
    result?.let { r ->
        Spacer(Modifier.height(10.dp))
        if (r.ok) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                RateBadge(Icons.Filled.SouthEast, "Завантаження", 0, AccentBattery, overrideText = fmtMbps(r.downloadBps))
                RateBadge(Icons.Filled.NorthEast, "Віддача", 0, AccentPv, overrideText = fmtMbps(r.uploadBps))
            }
        } else {
            Text(errorNote, color = AccentLoad, fontSize = 12.sp)
        }
    }
}

// ---- Рядок клієнта ---------------------------------------------------------

@Composable
private fun ClientRow(client: RouterClient, isCamera: Boolean, isKid: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.045f))
            .border(1.dp, Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(if (client.online) StatusGood else TextMuted.copy(alpha = 0.5f)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    client.displayName,
                    color = if (client.blocked) AccentLoad else TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (client.pinned) {
                    Spacer(Modifier.width(5.dp))
                    Icon(Icons.Filled.PushPin, "закріплено", tint = AccentGrid, modifier = Modifier.size(13.dp))
                }
                if (client.blocked) {
                    Spacer(Modifier.width(5.dp))
                    Icon(Icons.Filled.Block, "заблоковано", tint = AccentLoad, modifier = Modifier.size(13.dp))
                }
                if (isCamera) {
                    Spacer(Modifier.width(5.dp))
                    Icon(Icons.Filled.Videocam, "камера", tint = AccentPv, modifier = Modifier.size(13.dp))
                }
                if (isKid) {
                    Spacer(Modifier.width(5.dp))
                    Icon(Icons.Filled.ChildCare, "батьківський контроль", tint = AccentGate, modifier = Modifier.size(13.dp))
                }
            }
            Text(
                "${client.ip.ifBlank { "—" }} · ${client.mac}",
                color = TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (client.link.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (client.linkWifi) Icons.Filled.Wifi else Icons.Filled.Lan,
                        contentDescription = null,
                        tint = if (client.linkWifi) AccentPv else AccentBattery,
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(client.link, color = TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val hasRate = client.rxRate > 0 || client.txRate > 0
        if (hasRate || client.rxBytesTotal >= 0) {
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                if (hasRate) {
                    Text("↓ ${fmtRate(client.rxRate)}", color = AccentBattery, fontSize = 10.sp, maxLines = 1)
                    Text("↑ ${fmtRate(client.txRate)}", color = AccentPv, fontSize = 10.sp, maxLines = 1)
                } else {
                    Text("↓ ${fmtBytes(client.rxBytesTotal)}", color = AccentBattery.copy(alpha = 0.75f), fontSize = 10.sp, maxLines = 1)
                    Text("↑ ${fmtBytes(client.txBytesTotal)}", color = AccentPv.copy(alpha = 0.75f), fontSize = 10.sp, maxLines = 1)
                }
            }
        }
    }
}

// ---- Шторка дій над клієнтом ----------------------------------------------

@Composable
private fun RouterClientSheet(
    client: RouterClient,
    busy: Boolean,
    isCamera: Boolean,
    isKid: Boolean,
    accessLoaded: Boolean,
    onSetAlias: (String) -> Unit,
    onSetStaticIp: (ip: String, alias: String?) -> Unit,
    onClearStaticIp: () -> Unit,
    onBlock: () -> Unit,
    onUnblock: () -> Unit,
    onCamera: (Boolean) -> Unit,
    onParental: () -> Unit,
    kindOverride: RouterDeviceKind?,
    kindGuess: RouterDeviceKind,
    onSetKind: (RouterDeviceKind?) -> Unit,
) {
    var alias by remember(client.mac) { mutableStateOf(client.alias) }
    var ip by remember(client.mac) { mutableStateOf(client.ip) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (client.online) StatusGood else TextMuted))
            Spacer(Modifier.width(10.dp))
            Text(client.displayName, color = TextPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "${client.mac}  ·  ${if (client.online) "онлайн" else "офлайн"}",
            color = TextMuted, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
        )
        if (client.link.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (client.linkWifi) Icons.Filled.Wifi else Icons.Filled.Lan,
                    contentDescription = null,
                    tint = if (client.linkWifi) AccentPv else AccentBattery,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("Під'єднано: ${client.link}", color = TextPrimary, fontSize = 12.sp)
            }
        }
        if (client.rxBytesTotal >= 0) {
            Spacer(Modifier.height(2.dp))
            Text("Трафік: ↓ ${fmtBytes(client.rxBytesTotal)}  ↑ ${fmtBytes(client.txBytesTotal)}", color = TextMuted, fontSize = 12.sp)
        }

        Spacer(Modifier.height(14.dp))
        Text("Тип пристрою (для фільтра)", color = TextMuted, fontSize = 12.sp)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = kindOverride == null,
                onClick = { onSetKind(null) },
                label = { Text("Авто: ${kindGuess.title.lowercase()}") },
            )
            RouterDeviceKind.values().forEach { k ->
                FilterChip(selected = kindOverride == k, onClick = { onSetKind(k) }, label = { Text(k.title) })
            }
        }

        Spacer(Modifier.height(18.dp))
        Text("Псевдонім", color = TextMuted, fontSize = 12.sp)
        OutlinedTextField(
            value = alias,
            onValueChange = { alias = it },
            singleLine = true,
            placeholder = { Text("напр. Телефон Миколи") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Button(
            onClick = { onSetAlias(alias.trim()) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = AccentGrid.copy(alpha = 0.85f)),
        ) { Text("Зберегти псевдонім") }

        Spacer(Modifier.height(18.dp))
        Text("Закріплений IP", color = TextMuted, fontSize = 12.sp)
        OutlinedTextField(
            value = ip,
            onValueChange = { ip = it },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            placeholder = { Text("192.168.1.x") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { onSetStaticIp(ip.trim(), alias.trim().ifBlank { null }) },
                enabled = !busy,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = AccentBattery.copy(alpha = 0.85f)),
            ) { Icon(Icons.Filled.PushPin, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Закріпити") }
            if (client.pinned) {
                OutlinedButton(onClick = onClearStaticIp, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text("Зняти", color = TextPrimary)
                }
            }
        }

        // Доступ в інтернет: камера (кнопка «хмара») / дитячий пристрій (розклад).
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Videocam, null, tint = AccentPv, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Це камера", color = TextPrimary, fontSize = 14.sp)
                Text("інтернет лише через кнопку «Хмара камер»; IP буде закріплено", color = TextMuted, fontSize = 10.sp)
            }
            Switch(
                checked = isCamera,
                onCheckedChange = onCamera,
                enabled = !busy && accessLoaded && client.ip.isNotBlank(),
                colors = SwitchDefaults.colors(checkedTrackColor = AccentPv.copy(alpha = 0.6f), checkedThumbColor = AccentPv),
            )
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onParental, enabled = accessLoaded, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.ChildCare, null, tint = AccentGate, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (isKid) "Батьківський контроль: розклад, пауза" else "Батьківський контроль…", color = TextPrimary)
        }

        Spacer(Modifier.height(18.dp))
        if (client.blocked) {
            Button(
                onClick = onUnblock, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AccentBattery.copy(alpha = 0.85f)),
            ) { Text("Розблокувати доступ до інтернету") }
        } else {
            Button(
                onClick = onBlock, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AccentLoad.copy(alpha = 0.85f)),
            ) { Icon(Icons.Filled.Block, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Заблокувати повністю (і локальну мережу)") }
        }
        if (busy) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), color = AccentGrid, strokeWidth = 2.dp)
            }
        }
    }
}

// ---- Шторка загальних налаштувань роутера ---------------------------------

@Composable
private fun RouterSettingsSheet(
    loading: Boolean,
    settings: RouterSettings?,
    busy: Boolean,
    message: String?,
    error: String?,
    onSetHostname: (String) -> Unit,
    onSetWifi: (section: String, ssid: String, key: String, disabled: Boolean) -> Unit,
    onReboot: () -> Unit,
    onForgetCert: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Settings, null, tint = AccentGrid, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text("Налаштування роутера", color = TextPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
        }

        if (loading && settings == null) {
            Spacer(Modifier.height(40.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AccentGrid)
            }
            return@Column
        }
        if (settings == null || !settings.loaded) {
            Spacer(Modifier.height(24.dp))
            Text("Не вдалося прочитати налаштування роутера.", color = AccentLoad, fontSize = 13.sp)
            return@Column
        }

        // Ім'я роутера.
        Spacer(Modifier.height(20.dp))
        var host by remember(settings.hostname) { mutableStateOf(settings.hostname) }
        Text("Ім'я роутера (identity)", color = TextMuted, fontSize = 12.sp)
        OutlinedTextField(
            value = host,
            onValueChange = { host = it },
            singleLine = true,
            placeholder = { Text("MikroTik") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Button(
            onClick = { onSetHostname(host.trim()) },
            enabled = !busy && host.trim() != settings.hostname && host.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = AccentGrid.copy(alpha = 0.85f)),
        ) { Text("Зберегти ім'я") }

        // Wi-Fi мережі.
        if (settings.wifis.isNotEmpty()) {
            Spacer(Modifier.height(22.dp))
            Text("Wi-Fi мережі", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Spacer(Modifier.height(2.dp))
            val readOnlyWifi = settings.wifis.none { it.editable }
            Text(
                if (readOnlyWifi)
                    "Wi-Fi цього роутера керується драйвером MediaTek (поза uci) — доступний лише перегляд."
                else
                    "Зміни застосуються із затримкою; якщо ви під'єднані по Wi-Fi — можливий короткий обрив.",
                color = TextMuted, fontSize = 10.sp,
            )
            settings.wifis.forEach { w ->
                Spacer(Modifier.height(10.dp))
                WifiEditor(w = w, busy = busy, onApply = onSetWifi)
            }
        }

        if (settings.wifis.isEmpty()) {
            Spacer(Modifier.height(18.dp))
            Text(
                "Wi-Fi у MikroTik hEX S немає - мережу роздає точка доступу (Koren, OpenWrt у режимі моста).",
                color = TextMuted, fontSize = 11.sp,
            )
        }

        // Закріплений сертифікат www-ssl.
        Spacer(Modifier.height(18.dp))
        Text("Сертифікат роутера (SHA-256)", color = TextMuted, fontSize = 12.sp)
        Text(
            settings.certFingerprint.ifBlank { "ще не закріплено (HTTP або перше з'єднання)" }
                .chunked(32).joinToString("\n"),
            color = TextPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
        )
        if (settings.certFingerprint.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = onForgetCert, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text("Забути сертифікат (після перевипуску на роутері)", color = TextPrimary, fontSize = 12.sp)
            }
        }

        // Перезавантаження.
        Spacer(Modifier.height(22.dp))
        HorizontalDivider(color = Color.White.copy(alpha = 0.07f))
        Spacer(Modifier.height(16.dp))
        var confirmReboot by remember { mutableStateOf(false) }
        if (!confirmReboot) {
            OutlinedButton(
                onClick = { confirmReboot = true },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.RestartAlt, null, tint = AccentLoad, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Перезавантажити роутер", color = TextPrimary)
            }
        } else {
            Text("Точно перезавантажити? Зв'язок зникне на ~1–2 хв.", color = TextPrimary, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onReboot(); confirmReboot = false },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentLoad.copy(alpha = 0.85f)),
                ) { Text("Так, перезавантажити") }
                OutlinedButton(onClick = { confirmReboot = false }, modifier = Modifier.weight(1f)) {
                    Text("Скасувати", color = TextPrimary)
                }
            }
        }

        // Статус дії.
        message?.let {
            Spacer(Modifier.height(14.dp))
            Text(it, color = StatusGood, fontSize = 13.sp)
        }
        error?.let {
            Spacer(Modifier.height(14.dp))
            Text(it, color = AccentLoad, fontSize = 13.sp)
        }
        if (busy) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), color = AccentGrid, strokeWidth = 2.dp)
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun WifiEditor(
    w: WifiNetwork,
    busy: Boolean,
    onApply: (section: String, ssid: String, key: String, disabled: Boolean) -> Unit,
) {
    var ssid by remember(w.section, w.ssid) { mutableStateOf(w.ssid) }
    var key by remember(w.section, w.key) { mutableStateOf(w.key) }
    var enabled by remember(w.section, w.disabled) { mutableStateOf(!w.disabled) }
    var showKey by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Wifi, null, tint = if (enabled) AccentPv else TextMuted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    w.band.ifBlank { w.device.ifBlank { "Wi-Fi" } },
                    color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                )
                val meta = listOfNotNull(
                    w.channel.ifBlank { null }?.let { "канал $it" },
                    w.encryption.ifBlank { null },
                ).joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, color = TextMuted, fontSize = 10.sp)
            }
            if (w.editable) {
                Switch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = AccentPv.copy(alpha = 0.6f), checkedThumbColor = AccentPv),
                )
            }
        }

        if (!w.editable) {
            // Режим перегляду (Wi-Fi поза uci, напр. драйвер MediaTek).
            Spacer(Modifier.height(10.dp))
            InfoLine("Назва (SSID)", w.ssid)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Пароль", color = TextMuted, fontSize = 11.sp)
                    Text(
                        if (showKey) w.key.ifBlank { "—" } else "•".repeat(w.key.length.coerceAtLeast(4)),
                        color = TextPrimary, fontSize = 14.sp, fontFamily = FontFamily.Monospace,
                    )
                }
                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = if (showKey) "Сховати" else "Показати", tint = TextMuted,
                    )
                }
            }
            return@Column
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = ssid,
            onValueChange = { ssid = it },
            singleLine = true,
            label = { Text("Назва мережі (SSID)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            singleLine = true,
            label = { Text("Пароль") },
            placeholder = { Text("мін. 8 символів") },
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showKey = !showKey }) {
                    Icon(
                        if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = if (showKey) "Сховати" else "Показати",
                        tint = TextMuted,
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        val changed = ssid.trim() != w.ssid || key != w.key || enabled == w.disabled
        Button(
            onClick = { onApply(w.section, ssid.trim(), key, !enabled) },
            enabled = !busy && changed && ssid.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = AccentPv.copy(alpha = 0.8f)),
        ) { Text("Застосувати") }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column {
        Text(label, color = TextMuted, fontSize = 11.sp)
        Text(value.ifBlank { "—" }, color = TextPrimary, fontSize = 14.sp)
    }
}

// ---- Дрібниці --------------------------------------------------------------

@Composable
internal fun GlassCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
            .padding(16.dp),
        content = content,
    )
}

@Composable
private fun CenteredHint(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = TextMuted, fontSize = 14.sp, modifier = Modifier.padding(32.dp))
    }
}

@Composable
private fun CenteredSpinner() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = AccentGrid)
    }
}

private fun fmtUptime(sec: Long): String {
    if (sec <= 0) return "—"
    val d = sec / 86400
    val h = (sec % 86400) / 3600
    val m = (sec % 3600) / 60
    return when {
        d > 0 -> "${d}д ${h}г"
        h > 0 -> "${h}г ${m}хв"
        else -> "${m}хв"
    }
}

internal fun fmtBytes(b: Long): String {
    if (b < 0) return "—"
    val u = arrayOf("Б", "КБ", "МБ", "ГБ", "ТБ")
    var v = b.toDouble()
    var i = 0
    while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
    return if (i == 0) "${v.roundToInt()} ${u[i]}" else "%.1f %s".format(v, u[i])
}

internal fun fmtRate(bytesPerSec: Long): String = fmtBytes(bytesPerSec) + "/с"

private fun fmtMbps(bytesPerSec: Long): String {
    if (bytesPerSec < 0) return "—"
    val mbps = bytesPerSec * 8.0 / 1_000_000.0
    return if (mbps >= 100) "%.0f Мбіт/с".format(mbps) else "%.1f Мбіт/с".format(mbps)
}
