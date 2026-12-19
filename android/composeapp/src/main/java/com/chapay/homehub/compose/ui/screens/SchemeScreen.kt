package com.chapay.homehub.compose.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Water
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chapay.homehub.compose.data.InverterSettings
import com.chapay.homehub.compose.data.InverterStatus
import com.chapay.homehub.compose.data.SchemeLayoutStore
import com.chapay.homehub.compose.ui.DashboardUiState
import com.chapay.homehub.compose.ui.theme.AccentBattery
import com.chapay.homehub.compose.ui.theme.AccentBoiler
import com.chapay.homehub.compose.ui.theme.AccentGrid
import com.chapay.homehub.compose.ui.theme.AccentLoad
import com.chapay.homehub.compose.ui.theme.AccentPump
import com.chapay.homehub.compose.ui.theme.AccentPv
import com.chapay.homehub.compose.ui.theme.IndicatorOff
import com.chapay.homehub.compose.ui.theme.OutlineSubtle
import com.chapay.homehub.compose.ui.theme.TextMuted
import com.chapay.homehub.compose.ui.theme.TextPrimary
import kotlin.math.roundToInt

private data class SchemeNode(
    val id: String,
    val label: String,
    val valueText: String,
    val accent: Color,
    val icon: ImageVector,
    // Другий рядок під потужністю (напруга / SOC); порожній - не показуємо.
    val subText: String = "",
    // Колір піктограми, якщо вона - індикатор стану (сонце/мережа); за замовчуванням - акцент.
    val iconTint: Color = accent,
    // Третій рядок-позначка стану (зв'язок з BMS під АКБ): текст і колір; null - немає.
    val badge: Pair<String, Color>? = null,
) {
    // "Активний" - той самий принцип, що й на "Домі": чорна піктограма
    // (pvIndicatorColor/gridIndicatorColor для сонця/мережі) означає "немає" -
    // тоді й світіння за іконкою не показуємо.
    val active: Boolean get() = iconTint != IndicatorOff
}

private data class SchemeLink(
    val fromId: String,
    val toId: String,
    val powerW: Double,
    val color: Color,
)

/**
 * "Схема" - та сама жива естетика, що й "Дім" (темний градієнт, зорі,
 * туманності, скляні світні вузли): плоский білястий Material-стиль із
 * рамками-картками навмисно прибрано, щоб екран не виділявся з решти
 * застосунку. Кожен вузол можна перетягнути пальцем (довге натискання + рух -
 * той самий жест, що й на "Домі"), позиція зберігається локально
 * ([SchemeLayoutStore]) в частках ширини/висоти екрана (не в dp) - працює
 * однаково на будь-якому розмірі екрана.
 */
@Composable
fun SchemeScreen(
    uiState: DashboardUiState,
    onBack: (() -> Unit)? = null,
    // id вузла, по якому тапнули ("pv"/"grid"/"inverter"/"battery"/"load"/
    // "boiler1"/"pump"/"boiler2") - відкриває його додаткові параметри.
    onNodeTap: (String) -> Unit = {},
    // Читання всіх налаштувань інвертора (QPIRI+QFLAG) для екрана за шестернею в таблиці
    // інвертора; null - шестерню не показуємо.
    loadInverterConfig: (suspend () -> InverterSettings?)? = null,
    // "output"/"charger" - відкрити наявний екран зміни пріоритету.
    onEditInverterPriority: (String) -> Unit = {},
    // Запис одного налаштування (POST /api/inverter/set) і дозволені струми заряду.
    writeInverterSetting: (suspend (String) -> com.chapay.homehub.compose.data.InverterSetResult)? = null,
    loadInverterRanges: suspend () -> com.chapay.homehub.compose.data.InverterChargeRanges? = { null },
    queryInverter: suspend (String) -> String? = { null },
    // Журнал аварій/попереджень інвертора (/api/inverter/faults).
    loadInverterFaults: (suspend () -> com.chapay.homehub.compose.data.InverterFaultLog?)? = null,
    clearInverterFaults: suspend () -> Boolean = { false },
) {
    val inverter = uiState.status.inverter
    val load = uiState.status.loadController
    val garage = uiState.status.garage

    val pvW = inverter?.pvW ?: 0.0
    val gridW = if ((inverter?.lineVoltage ?: 0.0) < 50.0) 0.0 else (inverter?.gridW ?: 0.0)
    val batteryW = inverter?.batteryPower ?: 0.0
    val loadW = inverter?.loadW ?: 0.0
    val boiler1W = load?.boilerPower ?: 0.0
    val pumpW = load?.pumpPower ?: 0.0
    val boiler2W = garage?.boilerPower ?: 0.0

    val nodes = listOf(
        SchemeNode(
            "pv", "СОНЦЕ", "${pvW.roundToInt()} Вт", AccentPv, Icons.Filled.WbSunny,
            subText = inverter?.let { "${it.pvVoltage.roundToInt()} В" } ?: "",
            iconTint = pvIndicatorColor(inverter),
        ),
        SchemeNode(
            "grid", "МЕРЕЖА", "${gridW.roundToInt()} Вт", AccentGrid, Icons.Filled.ElectricBolt,
            subText = inverter?.let { "${it.lineVoltage.roundToInt()} В" } ?: "",
            iconTint = gridIndicatorColor(inverter),
        ),
        SchemeNode("inverter", "ІНВЕРТОР", "", TextPrimary, Icons.Filled.Memory),
        SchemeNode(
            "battery", "АКБ", "${batteryW.roundToInt()} Вт", AccentBattery, Icons.Filled.BatteryChargingFull,
            subText = inverter?.let { "SOC ${it.batterySoc.roundToInt()}%" } ?: "",
            badge = bmsLinkBadge(inverter?.bmsLink),
        ),
        SchemeNode(
            "load", "БУДИНОК", "${loadW.roundToInt()} Вт", AccentLoad, Icons.Filled.Home,
            subText = inverter?.let { "${it.outputVoltage.roundToInt()} В" } ?: "",
        ),
        SchemeNode("boiler1", "БОЙЛЕР 1", "${boiler1W.roundToInt()} Вт", AccentBoiler, Icons.Filled.Whatshot),
        SchemeNode("pump", "НАСОС", "${pumpW.roundToInt()} Вт", AccentPump, Icons.Filled.Water),
        SchemeNode("boiler2", "БОЙЛЕР 2", "${boiler2W.roundToInt()} Вт", AccentBoiler, Icons.Filled.Whatshot),
    )
    val links = listOf(
        SchemeLink("pv", "inverter", pvW, AccentPv),
        SchemeLink("grid", "inverter", gridW, AccentGrid),
        SchemeLink("inverter", "battery", batteryW, AccentBattery),
        SchemeLink("inverter", "load", loadW, AccentLoad),
        SchemeLink("load", "boiler1", boiler1W, AccentBoiler),
        SchemeLink("load", "pump", pumpW, AccentPump),
        SchemeLink("load", "boiler2", boiler2W, AccentBoiler),
    )

    val context = LocalContext.current
    var layout by remember { mutableStateOf(SchemeLayoutStore.load(context)) }
    fun posFor(id: String) = SchemeLayoutStore.posFor(layout, id)

    // "ІНВЕРТОР" - єдиний вузол без власного екрана пристрою (onNodeTap для
    // нього порожній): замість навігації - таблиця повних даних /api/status
    // прямо тут, тим самим ModalSheet, що й решта вузлів.
    var showInverterData by remember { mutableStateOf(false) }
    var showInverterConfig by remember { mutableStateOf(false) }
    var showInverterFaults by remember { mutableStateOf(false) }

    Scaffold(containerColor = Color(0xFF0A0C14)) { innerPadding ->
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .background(Brush.verticalGradient(listOf(Color(0xFF181C28), Color(0xFF0A0C14), Color(0xFF05060A)))),
    ) {
        StarField()

        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(top = 14.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = TextPrimary)
                    }
                }
                Text("Схема", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            }

            BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                val widthPx = constraints.maxWidth.toFloat()
                val heightPx = constraints.maxHeight.toFloat()
                val density = LocalDensity.current.density

                // Межі перетягування в частках екрана - щоб вузол не виїхав за край
                // (0.1/0.08 - приблизно половина ширини/висоти плашки вузла).
                fun dragNode(id: String): Pair<(Float, Float) -> Unit, () -> Unit> {
                    val onDrag: (Float, Float) -> Unit = { dxDp, dyDp ->
                        val (x, y) = posFor(id)
                        val newX = (x + dxDp * density / widthPx).coerceIn(0.10f, 0.90f)
                        val newY = (y + dyDp * density / heightPx).coerceIn(0.07f, 0.93f)
                        layout = SchemeLayoutStore.withPos(layout, id, newX, newY)
                    }
                    val onDragEnd: () -> Unit = { SchemeLayoutStore.save(context, layout) }
                    return onDrag to onDragEnd
                }

                // Туманності - лише за кількома ключовими вузлами (сонце/мережа/АКБ),
                // той самий прийом, що й на "Домі": велика розмита кольорова пляма,
                // центрована на вузлі; рухається разом із ним при перетягуванні.
                AuroraBlob(
                    color = AccentPv, size = 200.dp, periodMs = 22_000,
                    offsetX = 0.dp, offsetY = 0.dp,
                    modifier = Modifier.centerAtFraction(posFor("pv").first, posFor("pv").second, widthPx, heightPx),
                )
                AuroraBlob(
                    color = AccentGrid, size = 190.dp, periodMs = 19_000,
                    offsetX = 0.dp, offsetY = 0.dp,
                    modifier = Modifier.centerAtFraction(posFor("grid").first, posFor("grid").second, widthPx, heightPx),
                )
                AuroraBlob(
                    color = AccentBattery, size = 210.dp, periodMs = 26_000,
                    offsetX = 0.dp, offsetY = 0.dp,
                    modifier = Modifier.centerAtFraction(posFor("battery").first, posFor("battery").second, widthPx, heightPx),
                )

                SchemeLinks(
                    links = links,
                    positions = nodes.associate { it.id to posFor(it.id) },
                    widthPx = widthPx,
                    heightPx = heightPx,
                )

                // Лінії тягнуться рівно в точку (xFraction,yFraction) - тож чіп
                // розміщуємо так, щоб у ЦІЙ точці опинився центр саме кружечка-іконки
                // (52dp, перший елемент колонки), а не центр усієї колонки з підписами
                // під ним - інакше лінія "не дотягувалась" би до кружечка.
                val iconCircleSizePx = 52.dp.value * density
                nodes.forEach { node ->
                    val (x, y) = posFor(node.id)
                    val (onDrag, onDragEnd) = dragNode(node.id)
                    SchemeNodeChip(
                        node = node,
                        onTap = { if (node.id == "inverter") showInverterData = true else onNodeTap(node.id) },
                        modifier = Modifier
                            .layout { measurable, c ->
                                val p = measurable.measure(c.copy(minWidth = 0, minHeight = 0))
                                layout(c.maxWidth, c.maxHeight) {
                                    p.place(
                                        (widthPx * x - p.width / 2f).roundToInt(),
                                        (heightPx * y - iconCircleSizePx / 2f).roundToInt(),
                                    )
                                }
                            }
                            .dragToReposition(onDrag = onDrag, onDragEnd = onDragEnd),
                    )
                }

                ClimateCorner(
                    uiState = uiState,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }

        if (showInverterData) {
            ModalSheet(onDismiss = { showInverterData = false; showInverterConfig = false; showInverterFaults = false }) {
                if (showInverterFaults && loadInverterFaults != null) {
                    InverterFaultsSheet(
                        load = loadInverterFaults,
                        clear = clearInverterFaults,
                        onBack = { showInverterFaults = false },
                    )
                } else if (showInverterConfig && loadInverterConfig != null) {
                    InverterConfigSheet(
                        load = loadInverterConfig,
                        onBack = { showInverterConfig = false },
                        onEditPriority = onEditInverterPriority,
                        write = writeInverterSetting,
                        loadRanges = loadInverterRanges,
                        query = queryInverter,
                    )
                } else {
                    InverterFullDataSheet(
                        inverter = inverter,
                        onBack = { showInverterData = false },
                        onOpenConfig = if (loadInverterConfig != null) ({ showInverterConfig = true }) else null,
                        onOpenFaults = if (loadInverterFaults != null) ({ showInverterFaults = true }) else null,
                    )
                }
            }
        }
    }
    }
}

// Розміщує елемент так, щоб його ЦЕНТР (не top-left) опинився точно в точці
// (xFraction*ширина, yFraction*висота) - за РЕАЛЬНИМ виміряним розміром
// елемента (не фіксованим числом): і вузли (різна висота - є/немає рядка
// напруги), і туманності (фіксований, але свій для кожної), і лінії між ними
// (SchemeLinks) рахують ту саму точку з тих самих часток - тому завжди
// збігаються.
private fun Modifier.centerAtFraction(xFraction: Float, yFraction: Float, widthPx: Float, heightPx: Float): Modifier =
    layout { measurable, c ->
        val p = measurable.measure(c.copy(minWidth = 0, minHeight = 0))
        layout(c.maxWidth, c.maxHeight) {
            p.place(
                (widthPx * xFraction - p.width / 2f).roundToInt(),
                (heightPx * yFraction - p.height / 2f).roundToInt(),
            )
        }
    }

// Невеликий, не-картковий індикатор у кутку схеми: температура з усіх фізично
// підключених BME280 (внутрішній+зовнішній інвертора, навантаження, гараж) -
// без окремого екрана/картки, просто щоб показати, що дані є.
@Composable
private fun ClimateCorner(uiState: DashboardUiState, modifier: Modifier = Modifier) {
    val inverter = uiState.status.inverter
    val load = uiState.status.loadController
    val garage = uiState.status.garage

    val rows = buildList {
        if (inverter?.bmeAvailable == true && inverter.bmeTemp != null) {
            add("Інвертор" to inverter.bmeTemp)
        }
        if (inverter?.bmeExtAvailable == true && inverter.bmeExtTemp != null) {
            add("Інвертор (зовн.)" to inverter.bmeExtTemp)
        }
        if (load?.bmeAvailable == true && load.bmeTemp != null) {
            add("Навантаження" to load.bmeTemp)
        }
        if (garage?.bmeAvailable == true && garage.bmeTemp != null) {
            add("Гараж" to garage.bmeTemp)
        }
    }
    if (rows.isEmpty()) return

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.045f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.End,
    ) {
        rows.forEach { (label, temp) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Thermostat,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "$label: ${"%.1f".format(temp)}°C",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextPrimary,
                    maxLines = 1,
                )
            }
        }
    }
}

// Довжина патерну пунктиру (16 риска + 12 проміжок) - крок, після якого фаза анімації
// зациклюється.
private const val DASH_PATTERN_LENGTH = 28f

// Швидкість "руху" пунктиру: росте з потужністю (корінь, щоб кіловати не розганяли лінію
// до нечитабельного миготіння), але має видиму нижню межу навіть для дрібної потужності.
private fun dashSpeedPxPerMs(powerW: Double): Float =
    0.010f + 0.00045f * kotlin.math.sqrt(kotlin.math.abs(powerW)).toFloat()

@Composable
private fun SchemeLinks(
    links: List<SchemeLink>,
    positions: Map<String, Pair<Float, Float>>,
    widthPx: Float,
    heightPx: Float,
) {
    // Один наскрізний "годинник" (мс від першої композиції), а не Animatable з фіксованою
    // тривалістю - бо кожна лінія тепер рухається зі своєю швидкістю, яка до того ж сама
    // міняється з часом (стежить за живою потужністю).
    var elapsedMs by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var lastFrameNanos = withFrameNanos { it }
        while (true) {
            val nowNanos = withFrameNanos { it }
            elapsedMs += (nowNanos - lastFrameNanos) / 1_000_000f
            lastFrameNanos = nowNanos
        }
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        links.forEach { link ->
            val from = positions[link.fromId] ?: return@forEach
            val to = positions[link.toId] ?: return@forEach
            val start = Offset(from.first * widthPx, from.second * heightPx)
            val end = Offset(to.first * widthPx, to.second * heightPx)
            val flowing = kotlin.math.abs(link.powerW) > 5.0

            if (flowing) {
                // Від'ємна потужність (зараз лише в акумулятора: розряджається, віддає
                // струм) - лінія рухається у зворотний бік, від "to" до "from", хоча сама
                // геометрія (кінці лінії) не змінюється.
                val reversed = link.powerW < 0.0
                val phase = (elapsedMs * dashSpeedPxPerMs(link.powerW)) % DASH_PATTERN_LENGTH
                drawLine(
                    color = link.color.copy(alpha = 0.85f),
                    start = start,
                    end = end,
                    strokeWidth = 5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 12f), if (reversed) phase else -phase),
                )
            } else {
                drawLine(
                    color = OutlineSubtle,
                    start = start,
                    end = end,
                    strokeWidth = 2f,
                )
            }
        }
    }
}

@Composable
private fun SchemeNodeChip(node: SchemeNode, onTap: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(modifier = Modifier.size(52.dp), contentAlignment = Alignment.Center) {
            if (node.active) Glow(color = node.accent, modifier = Modifier.size(52.dp), baseAlpha = 0.4f)
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(node.accent.copy(alpha = if (node.active) 0.16f else 0.08f))
                    .border(1.5.dp, node.accent.copy(alpha = if (node.active) 0.45f else 0.2f), CircleShape)
                    .clickable(onClick = onTap),
                contentAlignment = Alignment.Center,
            ) {
                Icon(node.icon, contentDescription = "${node.label} - детальніше", tint = node.iconTint, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(node.label, style = MaterialTheme.typography.labelSmall, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1)
        if (node.valueText.isNotEmpty()) {
            Text(node.valueText, style = MaterialTheme.typography.labelSmall, color = node.accent, maxLines = 1)
        }
        if (node.subText.isNotEmpty()) {
            Text(node.subText, style = MaterialTheme.typography.labelSmall, color = TextMuted, fontSize = 9.sp, maxLines = 1)
        }
        node.badge?.let { (text, color) ->
            Text(text, style = MaterialTheme.typography.labelSmall, color = color, fontSize = 9.sp, maxLines = 1)
        }
    }
}

// Людські підписи для сирих ключів /api/status - той самий перелік, що й у
// поясненні полів статусу; ключ, якого тут нема (напр. майбутнє нове поле
// прошивки), просто показується як є - таблиця лишається повною, нічого не
// губиться.
private val INVERTER_FIELD_LABELS: Map<String, String> = mapOf(
    "pv" to "Потужність сонця (Вт)",
    "ac_in" to "Потужність з мережі, Вт (розрахунок)",
    "ac_out" to "Потужність на виході, Вт",
    "battery" to "Заряд АКБ, %",
    "battery_power" to "Потужність АКБ, Вт (+ заряд / − розряд)",
    "pvVolt" to "Напруга панелей, В",
    "gridVolt" to "Напруга мережі, В",
    "batVolt" to "Напруга АКБ, В",
    "gridFreq" to "Частота мережі, Гц",
    "outputVolt" to "Вихідна напруга, В",
    "outputFreq" to "Вихідна частота, Гц",
    "inverterTemp" to "Температура інвертора, °C",
    "bms_link" to "Зв'язок з BMS (оцінка модуля)",
    "bms_bat_type" to "Тип АКБ (код QPIRI)",
    "bms_soc_volt_ago" to "SOC «за напругою» востаннє, с тому",
    "bms_soc_bms_ago" to "SOC «від BMS» востаннє, с тому",
    "bms_flow_ago" to "Струм АКБ востаннє, с тому",
    "bms_blocked_sec" to "Заряд і розряд стоять, с",
    "bme_available" to "Внутрішній датчик клімату є",
    "bme_temp" to "Внутрішня температура, °C",
    "bme_hum" to "Внутрішня вологість, %",
    "bme_press" to "Внутрішній тиск, гПа",
    "bme_ext_available" to "Зовнішній датчик клімату є",
    "bme_ext_temp" to "Зовнішня температура, °C",
    "bme_ext_hum" to "Зовнішня вологість, %",
    "bme_ext_press" to "Зовнішній тиск, гПа",
    "dailyPV" to "Сонце за добу, кВт·год",
    "dailyHome" to "Будинок за добу, кВт·год",
    "dailyGrid" to "Мережа за добу, кВт·год",
    "mode" to "Реле мережі (ON/OFF)",
    "mode_reason" to "Причина стану реле мережі",
    "load_mode" to "Реле навантаження (AUTO/ON/OFF)",
    "load_mode_reason" to "Причина стану реле навантаження",
    "load_logic.pv_threshold_w" to "Порог сонця для навантаження, Вт",
    "load_logic.shutdown_delay_sec" to "Затримка автовимкнення, с",
    "load_logic.grid_restore_v" to "Напруга відновлення мережі, В",
    "load_logic.overload_off_w" to "Захист: вимкнення при перевантаженні, Вт",
    "load_logic.overload_resume_w" to "Захист: відновлення після перевантаження, Вт",
    "load_logic.battery_discharge_off_w" to "Захист: вимкнення при розряді АКБ, Вт",
    "load_logic.battery_discharge_resume_w" to "Захист: відновлення після розряду АКБ, Вт",
    "load_lock" to "Ручне блокування навантаження",
    "load_overload_active" to "Захист перевантаження зараз активний",
    "load_battery_protect_active" to "Захист розряду АКБ зараз активний",
    "sd_initialized" to "Файлова система (LittleFS) ініціалізована",
    "rtc_enabled" to "Годинник (RTC) справний",
    "dbg_clock_trusted" to "Годинник звірено (сервер/load/застосунок)",
    "dbg_synced_from_server" to "Час отримано із сервера",
    "time_src" to "Джерело часу",
    "pin34_state" to "Фактичний стан реле мережі",
    "pin34_reason" to "Причина зміни реле мережі",
    "grid_present" to "Мережа фізично присутня (датчик)",
    "pinLoad_state" to "Фактичний стан реле навантаження",
    "pinLoad_reason" to "Причина зміни реле навантаження",
    "load_shutdown_time" to "Навантаження вимкнене вже, с",
    "output_priority_auto" to "Авто-пріоритет виходу увімкнено",
    "output_priority_auto_eta_sec" to "До автоперемикання пріоритету, с",
    "rtc_time" to "Час модуля",
    "rtc_date" to "Дата модуля",
    "last_update" to "Останнє збереження добових лічильників",
    "total_points" to "Збережених точок даних, всього",
    "dbg_current_hour_index" to "Діагн.: індекс поточної години",
    "dbg_current_hour_pv" to "Діагн.: сонце за поточну годину",
    "dbg_current_hour_home" to "Діагн.: будинок за поточну годину",
    "dbg_current_hour_grid" to "Діагн.: мережа за поточну годину",
    "dbg_json_loaded_today" to "Діагн.: json за сьогодні завантажений",
    "dbg_last_loaded_date" to "Діагн.: остання завантажена дата",
    "dbg_current_json_file" to "Діагн.: поточний json-файл",
    "dbg_hour_valid" to "Діагн.: маска валідності 24 годин",
    "dbg_slot_index" to "Діагн.: індекс слоту збереження",
    "dbg_slot_seconds" to "Діагн.: довжина слоту, с",
    "dbg_svc_loop_max_ms" to "Діагн.: найдовший прохід циклу, мс",
    "fs_total" to "Флеш: загальний обсяг, байт",
    "fs_free" to "Флеш: вільно, байт",
    "archive_ack" to "Архів підтверджено до дати",
    "rs232_requests" to "RS232: всього запитів",
    "success_responses" to "RS232: успішних відповідей",
    "uptime" to "Час роботи, с",
    "uptime_display" to "Час роботи",
    "heap_free" to "Вільна пам'ять, байт",
    "heap_min" to "Мінімум вільної пам'яті, байт",
    "heap_size" to "Розмір купи, байт",
    "wifi_connected" to "Wi-Fi підключено",
    "wifi_strength" to "Сила Wi-Fi сигналу, %",
    "wifi_status" to "Статус Wi-Fi",
    "wifi_rssi" to "Wi-Fi RSSI, дБм",
)

private fun inverterFieldValueText(value: String): String = when (value) {
    "true" -> "Так"
    "false" -> "Ні"
    else -> value
}

private data class QpigsField(val label: String, val value: String)

// Декодування сирого QPIGS (протокол Voltronic/MPP-Solar PI30) у підписані поля.
// Саме це інвертор шле модулю ESP напряму. Порядок полів - стандарт PI30.
private fun decodeQpigs(raw: String): List<QpigsField> {
    val s = raw.trim().removePrefix("(").removeSuffix(")").trim()
    if (s.isEmpty()) return emptyList()
    val p = s.split(Regex("\\s+"))
    val spec = listOf(
        "Напруга мережі" to "В",
        "Частота мережі" to "Гц",
        "Вихідна напруга" to "В",
        "Вихідна частота" to "Гц",
        "Повна потужність виходу" to "ВА",
        "Активна потужність виходу" to "Вт",
        "Навантаження виходу" to "%",
        "Напруга шини (BUS)" to "В",
        "Напруга АКБ" to "В",
        "Струм заряду АКБ" to "А",
        "Ємність АКБ" to "%",
        "Температура радіатора" to "°C",
        "Струм PV (на АКБ)" to "А",
        "Напруга PV" to "В",
        "Напруга АКБ від SCC" to "В",
        "Струм розряду АКБ" to "А",
        "Статус пристрою (біти b7…b0)" to "",
        "Відступ напруги для вентиляторів" to "×10мВ",
        "Версія EEPROM" to "",
        "Потужність заряду від PV" to "Вт",
        "Статус пристрою 2 (біти)" to "",
    )
    // До останнього поля може прилипнути залишок CRC (стара прошивка модуля) - лишаємо цифри/крапку.
    val toks = p.toMutableList()
    val last = toks.last()
    if (!last.matches(Regex("[0-9.]+"))) {
        val clean = Regex("^[0-9.]+").find(last)?.value
        if (clean.isNullOrEmpty()) toks.removeAt(toks.lastIndex) else toks[toks.lastIndex] = clean
    }
    return toks.mapIndexed { i, tok ->
        val (label, unit) = spec.getOrNull(i) ?: ("Поле $i (не задокументоване для VM II)" to "")
        val value = when (i) {
            16 -> decodeQpigsStatus(tok)
            20 -> "$tok (за PI30: заряд у режимі Float / перемикач / пилозахист; розкладка цих бітів на VM II не задокументована)"
            else -> if (unit.isNotEmpty()) "$tok $unit" else tok
        }
        QpigsField(label, value)
    }
}

// Поле 16 QPIGS - 8 біт b7..b0 (PI30): b7 версія з пріоритетом SBU, b6 змінено налаштування,
// b5 оновлено прошивку SCC, b4 навантаження ввімкнене, b3 стабілізація напруги АКБ під час заряду,
// b2 заряд іде, b1 заряд від сонця (SCC), b0 заряд від мережі (AC).
private fun decodeQpigsStatus(bits: String): String {
    if (bits.length != 8 || bits.any { it != '0' && it != '1' }) return bits
    fun b(n: Int) = bits[7 - n] == '1'
    val parts = mutableListOf<String>()
    parts += if (b(4)) "навантаження живиться" else "навантаження вимкнене"
    parts += when {
        !b(2) -> "заряду немає"
        b(1) && b(0) -> "заряд від сонця й мережі"
        b(1) -> "заряд від сонця"
        b(0) -> "заряд від мережі"
        else -> "заряд увімкнено"
    }
    if (b(3)) parts += "стабілізація напруги АКБ"
    if (b(6)) parts += "налаштування змінено"
    if (b(5)) parts += "прошивку SCC оновлено"
    return "$bits · " + parts.joinToString(", ")
}

// Прямі поля від інвертора в наявному /api/status (без похідних ac_in/battery_power) -
// фолбек для таблиці, поки прошивка ще не віддає сирий QPIGS (OTA не синхронна з APK).
private val INVERTER_DIRECT_KEYS = listOf(
    "gridVolt", "gridFreq", "outputVolt", "outputFreq", "ac_out",
    "pv", "pvVolt", "batVolt", "battery", "inverterTemp",
)

private fun invModeHuman(m: String): String = when (m.uppercase()) {
    "GRID" -> "від мережі"
    "BATTERY" -> "від АКБ"
    "LINE" -> "лінія"
    "", "UNKNOWN" -> "невідомо"
    else -> m
}

/** Таблиця полів, які модуль ESP отримує НАПРЯМУ від інвертора (QPIGS). Якщо
 * прошивка ще не віддає сирий QPIGS - показуємо прямі поля з /api/status. */
@Composable
private fun InverterFullDataSheet(
    inverter: InverterStatus?,
    onBack: () -> Unit,
    onOpenConfig: (() -> Unit)? = null,
    onOpenFaults: (() -> Unit)? = null,
) {
    val decoded = inverter?.qpigsRaw?.takeIf { it.isNotBlank() }?.let { decodeQpigs(it) }.orEmpty()
    val usingRaw = decoded.isNotEmpty()
    val fallback: List<Pair<String, String>> =
        if (usingRaw) emptyList()
        else inverter?.raw.orEmpty()
            .filter { it.first in INVERTER_DIRECT_KEYS }
            .sortedBy { INVERTER_DIRECT_KEYS.indexOf(it.first) }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(top = 14.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = TextPrimary)
            }
            Text(
                "Дані напряму від інвертора",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (onOpenFaults != null) {
                IconButton(onClick = onOpenFaults) {
                    Icon(Icons.Filled.ReportProblem, contentDescription = "Журнал аварій", tint = AccentLoad)
                }
            }
            if (onOpenConfig != null) {
                IconButton(onClick = onOpenConfig) {
                    Icon(Icons.Filled.Settings, contentDescription = "Налаштування інвертора", tint = AccentPv)
                }
            }
        }
        Text(
            if (usingRaw) "Протокол QPIGS · режим: ${invModeHuman(inverter?.invMode ?: "")}"
            else "Прямі поля · повний перелік з'явиться після оновлення прошивки (OTA)",
            style = MaterialTheme.typography.labelSmall, color = TextMuted,
            modifier = Modifier.padding(start = 18.dp, bottom = 6.dp),
        )
        inverter?.bmsLink?.let { BmsLinkCard(it, Modifier.padding(horizontal = 18.dp).padding(bottom = 8.dp)) }

        if (!usingRaw && fallback.isEmpty()) {
            Text(
                "Дані ще не отримано",
                style = MaterialTheme.typography.bodyMedium,
                color = TextMuted,
                modifier = Modifier.padding(18.dp),
            )
            return@Column
        }

        LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
            if (usingRaw) {
                items(decoded) { f ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            f.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary,
                            modifier = Modifier.weight(1f).padding(end = 10.dp),
                        )
                        Text(f.value, style = MaterialTheme.typography.bodyMedium, color = AccentPv, maxLines = 2)
                    }
                    HorizontalDivider(color = OutlineSubtle, thickness = 0.5.dp)
                }
            } else {
                items(fallback) { (key, value) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                INVERTER_FIELD_LABELS[key] ?: key,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary,
                            )
                            Text(key, style = MaterialTheme.typography.labelSmall, color = TextMuted, fontSize = 10.sp)
                        }
                        Text(
                            inverterFieldValueText(value),
                            style = MaterialTheme.typography.bodyMedium,
                            color = AccentPv,
                            maxLines = 2,
                        )
                    }
                    HorizontalDivider(color = OutlineSubtle, thickness = 0.5.dp)
                }
            }
        }
    }
}
