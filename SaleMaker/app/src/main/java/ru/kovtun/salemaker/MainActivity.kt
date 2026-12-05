package ru.kovtun.salemaker

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import ru.kovtun.salemaker.data.CheckList
import ru.kovtun.salemaker.data.Completeness
import ru.kovtun.salemaker.data.DataLists
import ru.kovtun.salemaker.data.KitImporter
import ru.kovtun.salemaker.data.KitInfo
import ru.kovtun.salemaker.data.RefAutofill
import ru.kovtun.salemaker.data.Record
import ru.kovtun.salemaker.data.Registry
import ru.kovtun.salemaker.data.Store
import ru.kovtun.salemaker.data.Util
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF4CFFB0))) {
                SaleMakerApp()
            }
        }
    }
}

sealed interface Screen {
    data object Home : Screen
    data object Work : Screen
    data class Card(val recordId: String?) : Screen
    data object Scan : Screen
    data object Archive : Screen
    data object Settings : Screen
    data object DataCapture : Screen
    /** Просмотр и дополнение загруженного списка (таблица из пакета АПК). */
    data class DataList(val id: String) : Screen
    /** Чекование списка: сверка отсканированных значений с загруженным списком. */
    data object Check : Screen
}

@Composable
fun SaleMakerApp() {
    val context = LocalContext.current
    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED
        )
    }
    val cameraPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> cameraGranted = granted }

    LaunchedEffect(Unit) {
        if (!cameraGranted) cameraPermission.launch(Manifest.permission.CAMERA)
    }

    // сессия чекования списка переживает перезапуск приложения
    remember { CheckList.load(context); 0 }

    var crash by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val f = java.io.File(context.filesDir, "last_crash.txt")
        if (f.exists()) {
            crash = runCatching { f.readText() }.getOrNull()
            f.delete()
        }
    }
    if (crash != null) {
        AlertDialog(
            onDismissRequest = { crash = null },
            title = { Text("Предыдущий запуск завершился ошибкой") },
            text = {
                Column(Modifier.height(300.dp).verticalScroll(rememberScrollState())) {
                    Text(crash!!.take(3000), fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", crash))
                    crash = null
                }) { Text("Копировать") }
            },
            dismissButton = { TextButton(onClick = { crash = null }) { Text("Закрыть") } }
        )
    }
    val store = remember { Store(context) }
    val scope = rememberCoroutineScope()

    var kit by remember { mutableStateOf(store.activeKit()) }
    var registry by remember { mutableStateOf(store.openRegistry()) }
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var recordsTick by remember { mutableStateOf(0) }
    var scanTarget by remember { mutableStateOf<ScanTarget>(ScanTarget.Work) }
    var returnToScan by remember { mutableStateOf(false) }
    // из архива карточку открываем «на дозаполнение» и возвращаемся обратно в архив
    var cardFromArchive by remember { mutableStateOf(false) }
    var scanEpoch by remember { mutableStateOf(0) }

    // на главном экране всегда берём актуальный открытый реестр
    LaunchedEffect(screen) {
        if (screen == Screen.Home) registry = store.openRegistry()
    }

    // результат сканирования в ячейку таблицы «Сбор данных»
    /** Продолжение после принятой ячейки: перенос строки в таблицу и возврат в сканер. */
    fun finishCellAccept(target: ScanTarget.DataCell) {
        if (target.sequential && target.row == 0) {
            // заполненная строка уходит в таблицу, сверху появляется новая пустая
            DataDraft.commitDraft(false)
            DataDraft.scansDone++
            DataDraft.save(context)
            val block = DataDraft.block
            if (block > 0 && DataDraft.scansDone >= block) {
                DataDraft.scansDone = 0
                DataDraft.save(context)
                screen = Screen.DataCapture      // режим проверки таблицы
            } else {
                scanTarget = ScanTarget.DataCell(0, DataDraft.firstDraftCell(), true)
                scanEpoch++          // перезапуск сканера на следующую ячейку
                screen = Screen.Scan // возвращаемся в камеру (в т.ч. после плашки просмотра)
            }
        } else {
            // без «сканирования без выхода из камеры»: последняя ячейка строки
            // тоже переносит заполненную строку в таблицу и открывает новую
            if (target.row == 0) DataDraft.commitDraft(false)
            DataDraft.save(context)
            screen = Screen.DataCapture
        }
    }

    fun acceptDataCell(target: ScanTarget.DataCell, value: String) {
        DataDraft.setCell(target.row, target.col, value.trim())

        // значение попало в столбец-источник автозаполнения: если нашлись данные —
        // показываем плашку просмотра (всегда при нескольких совпадениях, иначе по настройке)
        val fill = DataDraft.autofill
        if (fill.enabled && fill.srcCol == target.col) {
            val found = runCatching {
                RefAutofill(store, kit?.id).matches(context, fill, value)
            }.getOrDefault(emptyList())
            if (fill.needsReview(found.size)) {
                DataDraft.pendingScanCell = Triple(target.row, target.col, value.trim())
                DataDraft.save(context)
                screen = Screen.DataCapture
                return
            }
        }

        finishCellAccept(target)
    }


    when (val s = screen) {
        Screen.Home -> HomeScreen(
            kit = kit,
            registry = registry,
            onImported = { info ->
                if (info != null) kit = info
                registry = store.openRegistry()
            },
            onOpenRegistry = { registry = it; screen = Screen.Work },
            onContinue = { screen = Screen.Work },
            onArchive = { screen = Screen.Archive },
            onSettings = { screen = Screen.Settings },
            onDataCapture = { screen = Screen.DataCapture },
            onCheckList = { screen = Screen.Check },
        )

        Screen.Work -> WorkScreen(
            store = store,
            kit = kit,
            registry = registry,
            tick = recordsTick,
            findRequest = findValue,
            fromScan = returnToScan,
            onBack = {
                if (returnToScan) {
                    returnToScan = false
                    scanTarget = ScanTarget.Work
                    screen = Screen.Scan
                } else {
                    screen = Screen.Home
                }
            },
            onOpenCard = { screen = Screen.Card(it) },
            onScan = { scanTarget = ScanTarget.Work; screen = Screen.Scan },
            onArchive = { screen = Screen.Archive },
        )

        is Screen.Card -> CardScreen(
            store = store,
            kit = kit,
            registry = registry,
            recordId = s.recordId,
            cameraGranted = cameraGranted,
            requestCamera = { cameraPermission.launch(Manifest.permission.CAMERA) },
            onBack = {
                recordsTick++
                screen = if (cardFromArchive) Screen.Archive else Screen.Work
                cardFromArchive = false
            },
            onScanSerial = { scanTarget = ScanTarget.Card(s.recordId); screen = Screen.Scan },
        )

        Screen.Scan -> key(scanEpoch) {
          ScannerScreen(
            cameraGranted = cameraGranted,
            requestCamera = { cameraPermission.launch(Manifest.permission.CAMERA) },
            onAccept = { value ->
                val target = scanTarget
                if (target is ScanTarget.DataCell) acceptDataCell(target, value)
                else {
                    screen = when (target) {
                        is ScanTarget.Work -> {
                            scanValue = value
                            Screen.Work
                        }
                        is ScanTarget.Card -> {
                            cardSerial = value
                            Screen.Card(target.recordId)
                        }
                        is ScanTarget.Check -> {
                            CheckList.pendingScan = value
                            Screen.Check
                        }
                        is ScanTarget.CheckField -> {
                            CheckList.pendingField = value
                            Screen.Check
                        }
                        else -> Screen.Home
                    }
                }
            },
            searchFor = { query ->
                // столбцы и режим берутся из настроек — их же видно и на экране сканера
                kit?.let { k ->
                    store.findReferenceMulti(
                        k.id, query, Util.activeSearchColumns(context),
                        exactOnly = Util.isHardSearch(context)
                    )
                } ?: emptyList()
            },
            onWork = { row ->
                val target = scanTarget
                if (target is ScanTarget.DataCell) {
                    // сканирование вызвано из «Сбора данных» — заполняем активную ячейку
                    acceptDataCell(target, row.serial)
                    store.log("scan", "В ячейку записано ${row.serial} (из справочника)")
                } else if (target is ScanTarget.Check || target is ScanTarget.CheckField) {
                    // чекование: выбранное совпадение возвращается в поле сверки
                    CheckList.pendingField = row.serial
                    screen = Screen.Check
                } else {
                    var reg = registry
                    if (reg == null) {
                        val city = Util.settings(context)["city_ctx"] ?: kit?.city ?: "Город"
                        reg = store.createRegistry(
                            "Реестр_${city}_" + SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date()),
                            kit?.id ?: ""
                        )
                        registry = reg
                    }
                    val targetReg = reg
                    val existing = store.findBySerial(targetReg.id, row.serial)
                    val recId = existing?.id ?: run {
                        val rec = newRecordFrom(store, targetReg, row)
                        store.saveRecord(rec)
                        store.log("record", "Создана запись ${row.serial} из сканера")
                        rec.id
                    }
                    recordsTick++
                    screen = Screen.Card(recId)
                }
            },
            workLabel = when {
                scanTarget is ScanTarget.DataCell -> "В ЯЧЕЙКУ"
                scanTarget is ScanTarget.Check || scanTarget is ScanTarget.CheckField -> "В ПОЛЕ"
                else -> "В РАБОТУ"
            },
            targetHint = when (val t = scanTarget) {
                is ScanTarget.DataCell -> "Сбор данных · столбец «${DataDraft.colTitle(t.col)}»"
                is ScanTarget.Check -> "Чекование · «Значение для сверки»"
                is ScanTarget.CheckField -> "Чекование · поле сверки"
                is ScanTarget.Card -> "Реестр · " + Util.activeSearchColumns(context)
                    .joinToString(", ") { Util.searchColumnLabel(it) }
                // Реестр: подсказка как в поле поиска — столбцы из настроек (до 3)
                else -> "Реестр · " + Util.activeSearchColumns(context)
                    .joinToString(", ") { Util.searchColumnLabel(it) }
            },
            onCancel = {
                screen = when (val t = scanTarget) {
                    is ScanTarget.Work -> Screen.Work
                    is ScanTarget.Card -> Screen.Card(t.recordId)
                    is ScanTarget.DataCell -> Screen.DataCapture
                    is ScanTarget.Check -> Screen.Check
                    is ScanTarget.CheckField -> Screen.Check
                }
            },
          )
        }

        Screen.Archive -> ArchiveScreen(
            store = store,
            onBack = { screen = Screen.Home },
            onOpenCard = { id ->
                cardFromArchive = true
                screen = Screen.Card(id)
            },
        )
        Screen.Settings -> SettingsScreen(
            store = store,
            kit = kit,
            onBack = { screen = Screen.Home },
            onImported = { info -> if (info != null) kit = info },
        )

        Screen.DataCapture -> DataCaptureScreen(
            store = store,
            kit = kit,
            onBack = { screen = Screen.Home },
            onScanCell = { row, col, sequential ->
                scanTarget = ScanTarget.DataCell(row, col, sequential)
                scanEpoch++
                screen = Screen.Scan
            },
            onContinueScan = { row, col ->
                // после плашки найденных данных: строка в таблицу и снова в сканер
                finishCellAccept(ScanTarget.DataCell(row, col, DataDraft.sequential))
            },
            onOpenList = { screen = Screen.DataList(it) },
        )

        is Screen.DataList -> DataListScreen(
            listId = s.id,
            onBack = { screen = Screen.DataCapture },
        )

        Screen.Check -> CheckScreen(
            onBack = { screen = Screen.Home },
            onScan = {
                scanTarget = ScanTarget.Check
                scanEpoch++
                screen = Screen.Scan
            },
            onScanField = {
                scanTarget = ScanTarget.CheckField
                scanEpoch++
                screen = Screen.Scan
            },
        )
    }
}

object ScanBridge {
    var scanValue: String? = null
    var cardSerial: String? = null
    var findValue: String? = null
}

var scanValue: String?
    get() = ScanBridge.scanValue
    set(v) { ScanBridge.scanValue = v }

var cardSerial: String?
    get() = ScanBridge.cardSerial
    set(v) { ScanBridge.cardSerial = v }

var findValue: String?
    get() = ScanBridge.findValue
    set(v) { ScanBridge.findValue = v }

sealed interface ScanTarget {
    data object Work : ScanTarget
    data class Card(val recordId: String?) : ScanTarget
    /** row = 0 — строка ввода, row = 1..N — заполненная строка таблицы сбора данных. */
    data class DataCell(val row: Int, val col: Int, val sequential: Boolean) : ScanTarget
    /** Значение уходит в чекование списка (сверка). */
    data object Check : ScanTarget
    /** Разовое сканирование в поле «Значение для сверки» (без сразу запуска поиска). */
    data object CheckField : ScanTarget
}

// ------------------------------------------------------------------ главный экран

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    kit: KitInfo?,
    registry: Registry?,
    onImported: (KitInfo?) -> Unit,
    onOpenRegistry: (Registry) -> Unit,
    onContinue: () -> Unit,
    onArchive: () -> Unit,
    onSettings: () -> Unit,
    onDataCapture: () -> Unit,
    onCheckList: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember { Store(context) }
    var showNewRegistry by remember { mutableStateOf(false) }
    var registryName by remember { mutableStateOf("") }
    Scaffold(topBar = {
        TopAppBar(title = {
            Column {
                Text("АПК SaleMaker")
                Text(
                    "версия ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    fontSize = 11.sp, color = Color(0xFF8FA6C4)
                )
            }
        })
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // приём пакетов — в настройках; на главном экране только короткое напоминание
            Text(
                if (kit == null) {
                    "Комплект не импортирован · приём справочников — в «Настройках» → «Приём пакетов»"
                } else {
                    "Комплект: ${kit.city} · " +
                        (if (kit.refEmpty) "справочник пуст" else Util.pluralRows(kit.refRows)) +
                        " · приём справочников — в «Настройках»"
                },
                fontSize = 11.sp, color = Color(0xFF8FA6C4),
                modifier = Modifier.fillMaxWidth().clickable { onSettings() }
            )


            // ---- режимы работы: одинаковые плашки ----

            if (registry == null) {
                ModeCard(title = "Реестр", status = "Открытого реестра нет") {
                    Button(
                        enabled = kit != null,
                        onClick = {
                            val city = Util.settings(context)["city_ctx"] ?: kit?.city ?: "Город"
                            registryName = "Реестр_${city}_" + SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
                            showNewRegistry = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Начать новый реестр") }
                }
            } else {
                val rows = remember(registry.id) { store.records(registry.id) }
                ModeCard(
                    title = "Реестр",
                    status = registry.name + "\nЗаписей: ${rows.size}",
                ) {
                    Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text("Продолжить") }
                }
            }

            ModeCard(
                title = "Сбор данных",
                status = run {
                    DataDraft.load(context)
                    "Свободная таблица: ${DataDraft.cols} " +
                        (if (DataDraft.cols == 1) "столбец" else "столбца") +
                        " · строк: ${DataDraft.rows.size}"
                },
            ) {
                Button(onClick = onDataCapture, modifier = Modifier.fillMaxWidth()) {
                    Text("Открыть таблицу")
                }
            }

            ModeCard(
                title = "Чекование списка",
                status = if (CheckList.isLoaded()) {
                    "${CheckList.title} · отмечено ${CheckList.markedCount} из ${CheckList.total}"
                } else {
                    "Загрузите список и сверяйте отсканированные значения"
                },
            ) {
                Button(onClick = onCheckList, modifier = Modifier.fillMaxWidth()) {
                    Text(if (CheckList.isLoaded()) "Продолжить чекование" else "Начать чекование")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onArchive, modifier = Modifier.weight(1f)) { Text("Архив") }
                OutlinedButton(onClick = onSettings, modifier = Modifier.weight(1f)) { Text("Настройки") }
            }

            Text(
                "Работает без сети. Все данные — только на этом устройстве.",
                fontSize = 11.sp, color = Color(0xFF8FA6C4)
            )
        }
    }

    if (showNewRegistry) {
        AlertDialog(
            onDismissRequest = { showNewRegistry = false },
            title = { Text("Новый реестр") },
            text = {
                Column {
                    Text("Имя файла реестра", fontSize = 13.sp)
                    OutlinedTextField(value = registryName, onValueChange = { registryName = it }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = registryName.trim().ifBlank { "Реестр" }
                    val reg = store.createRegistry(name, kit!!.id)
                    store.log("registry", "Открыт реестр $name")
                    showNewRegistry = false
                    onOpenRegistry(reg)
                }) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showNewRegistry = false }) { Text("Отмена") } }
        )
    }
}

@Composable
internal fun LabelValue(label: String, value: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text("$label: ", fontSize = 12.sp, color = Color(0xFF8FA6C4))
        Text(value, fontSize = 12.sp)
    }
}

/**
 * Плашка режима на главном экране: одинаковые заголовок, состояние и действие
 * у всех режимов, рамка отделяет блоки друг от друга.
 */
@Composable
private fun ModeCard(
    title: String,
    status: String,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26)),
        border = BorderStroke(1.dp, Color(0xFF243244)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(status, fontSize = 12.sp, color = Color(0xFF8FA6C4), lineHeight = 16.sp)
            content()
        }
    }
}

// ------------------------------------------------------------------ экран работы

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkScreen(
    store: Store,
    kit: KitInfo?,
    registry: Registry?,
    tick: Int,
    findRequest: String?,
    fromScan: Boolean,
    onBack: () -> Unit,
    onOpenCard: (String?) -> Unit,
    onScan: () -> Unit,
    onArchive: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    androidx.activity.compose.BackHandler { onBack() }

    if (registry == null || registry.status != "OPEN") {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Реестр закрыт", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(
                "Этот реестр уже сформирован и закрыт — редактирование недоступно. " +
                    "Начните новый реестр на главном экране.",
                fontSize = 13.sp, color = Color(0xFF8FA6C4), modifier = Modifier.padding(top = 8.dp)
            )
            Button(onClick = onBack, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                Text("На главный экран")
            }
        }
        return
    }

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ru.kovtun.salemaker.data.RefRow>>(emptyList()) }
    var notFound by remember { mutableStateOf(false) }
    // подтверждение по тапу на карточку найденного оборудования
    var confirmOpen by remember { mutableStateOf<ru.kovtun.salemaker.data.RefRow?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(tick) { message = null }

    val records = remember(registry?.id, tick) { registry?.let { store.records(it.id) } ?: emptyList() }

    // неполные карточки подсвечиваются жёлтым и не дают молча сформировать реестр
    val config = kit?.config
    val chainMode = Completeness.chainMode(context)
    val incompleteIds = remember(records, config, chainMode) {
        records.filter { rec ->
            Completeness.problems(rec, config, Completeness.chainRequired(chainMode, config, rec.type))
                .isNotEmpty()
        }.map { it.id }.toSet()
    }

    fun openOrCreate(row: ru.kovtun.salemaker.data.RefRow) {
        val existing = registry?.let { store.findBySerial(it.id, row.serial) }
        results = emptyList()
        query = ""
        notFound = false
        if (existing != null) {
            message = "Номер ${row.serial} уже есть в реестре — открыта существующая запись"
            store.log("record", "Дубль ${row.serial}: открыта запись ${existing.id}")
            onOpenCard(existing.id)
        } else {
            val rec = newRecordFrom(store, registry, row)
            store.saveRecord(rec)
            onOpenCard(rec.id)
        }
    }
    val pendingScan = scanValue
    LaunchedEffect(pendingScan) {
        if (pendingScan != null) {
            query = pendingScan
            scanValue = null
        }
    }

    // «Найти» из сканера: поиск по включённым столбцам справочника в порядке настройки
    LaunchedEffect(findRequest) {
        val request = findRequest ?: return@LaunchedEffect
        val found = kit?.let { k ->
            store.findReferenceMulti(
                k.id, request, Util.activeSearchColumns(context),
                exactOnly = Util.isHardSearch(context)
            )
        } ?: emptyList()
        query = request
        results = found
        notFound = found.isEmpty()
        if (found.isEmpty()) {
            message = "В справочнике нет совпадений по «$request» (столбцы: " +
                Util.activeSearchColumns(context).joinToString(", ") { Util.searchColumnLabel(it) } + ")"
        }
        findValue = null
    }

    Scaffold(topBar = {
        TopAppBar(title = {
            Text(
                registry?.name ?: "Работа",
                fontSize = 15.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }, navigationIcon = {
            TextButton(onClick = onBack) {
                Text(if (fromScan) "Отмена" else "Назад", fontSize = 13.sp)
            }
        })
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            // столбцы поиска (тап включает/выключает) + режим «жёсткий» в одной строке
            var searchMode by remember { mutableStateOf(Util.searchMode(context)) }
            var activeCols by remember { mutableStateOf(Util.activeSearchColumns(context)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SearchColumnsRow(
                    active = activeCols,
                    modifier = Modifier.weight(1f),
                    onToggle = { key -> activeCols = Util.toggleSearchColumn(context, key) }
                )
                SearchModeCheckbox(searchMode, onMode = { mode ->
                    searchMode = mode
                    Util.setSearchMode(context, mode)
                })
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = {
                        Text(
                            activeCols.joinToString(", ") { Util.searchColumnLabel(it) },
                            fontSize = 11.sp
                        )
                    },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    enabled = query.isNotBlank() && kit != null,
                    onClick = {
                        val hard = searchMode == Util.SEARCH_HARD
                        val found = kit?.let {
                            store.findReferenceMulti(it.id, query, activeCols, exactOnly = hard)
                        } ?: emptyList()
                        results = found
                        notFound = found.isEmpty()
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) { Text("Найти", fontSize = 12.sp) }
            }

            // служебная строка: сканирование, счётчик записей и формирование пакета
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onScan,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) { Text("Сканировать", fontSize = 11.sp) }
                Spacer(Modifier.weight(1f))
                Text(
                    if (incompleteIds.isEmpty()) "Записей: ${records.size}"
                    else "Записей: ${records.size} · неполных: ${incompleteIds.size}",
                    fontSize = 11.sp,
                    color = if (incompleteIds.isEmpty()) Color(0xFF8FA6C4) else Color(0xFFE8B23A)
                )
                if (records.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onArchive,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) { Text("Сформировать (${records.size})", fontSize = 10.sp) }
                }
            }

            message?.let { Text(it, color = Color(0xFF7CFFC4), fontSize = 12.sp) }

            if (results.isNotEmpty()) {
                Text(
                    "Найдено: ${results.size}. Нажмите на карточку, чтобы взять оборудование в работу",
                    fontSize = 12.sp
                )
                OutlinedButton(
                    onClick = {
                        // выход из результатов поиска — экран возвращается в состояние до поиска
                        results = emptyList()
                        query = ""
                        notFound = false
                        message = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 6.dp)
                ) { Text("Вернуться к реестру", fontSize = 11.sp) }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(results) { r ->
                        Card(
                            Modifier.fillMaxWidth().clickable { confirmOpen = r },
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))
                        ) {
                            Column(
                                Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    r.serial.ifBlank { "без серийного номера" },
                                    fontWeight = FontWeight.Bold, fontSize = 15.sp
                                )
                                Text(
                                    listOf(r.type, r.name).filter { it.isNotBlank() }.joinToString(" · "),
                                    fontSize = 12.sp, color = Color(0xFF8FA6C4)
                                )
                                if (r.pp.isNotBlank() || r.inv.isNotBlank()) {
                                    Text(
                                        "п/п ${r.pp} · инв. ${r.inv}",
                                        fontSize = 11.sp, color = Color(0xFF8FA6C4)
                                    )
                                }
                                if (r.cost.isNotBlank()) {
                                    Text("Остаточная стоимость: ${r.cost}", fontSize = 11.sp, color = Color(0xFF8FA6C4))
                                }
                                if (r.place.isNotBlank()) {
                                    Text("Местонахождение: ${r.place}", fontSize = 11.sp, color = Color(0xFF8FA6C4))
                                }
                                if (r.os.isNotBlank()) {
                                    Text("На балансе: ${r.os}", fontSize = 11.sp, color = Color(0xFF8FA6C4))
                                }
                                if (r.date.isNotBlank()) {
                                    Text("Ввод в эксплуатацию: ${r.date}", fontSize = 11.sp, color = Color(0xFF8FA6C4))
                                }
                                Text(
                                    "Нажмите, чтобы взять в работу",
                                    fontSize = 10.sp, color = Color(0xFF7CFFC4),
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(records) { rec ->
                        val problems = remember(rec.id, rec.updatedAt, config, chainMode) {
                            Completeness.problems(
                                rec, config,
                                Completeness.chainRequired(chainMode, config, rec.type)
                            )
                        }
                        Card(
                            Modifier.fillMaxWidth().clickable { onOpenCard(rec.id) },
                            colors = CardDefaults.cardColors(
                                containerColor = if (problems.isEmpty()) Color(0xFF121A26) else Color(0xFF2B2410)
                            ),
                            border = if (problems.isEmpty()) null
                            else BorderStroke(1.dp, Color(0xFFE8B23A))
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(rec.serial, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text(
                                    listOf(rec.type, rec.name).filter { it.isNotBlank() }.joinToString(" · "),
                                    fontSize = 12.sp, color = Color(0xFF8FA6C4)
                                )
                                if (problems.isNotEmpty()) {
                                    Text(
                                        "Не заполнено: " + problems.joinToString("; "),
                                        fontSize = 10.sp, color = Color(0xFFE8B23A)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (notFound) {
                AlertDialog(
                    onDismissRequest = { notFound = false },
                    title = { Text("Не найдено") },
                    text = {
                        Text(
                            "Оборудования с номером «$query» нет в справочнике. " +
                                "Поиск шёл по столбцам: " +
                                activeCols.joinToString(", ") { Util.searchColumnLabel(it) } +
                                ". Проверьте номер или продолжите вручную."
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            notFound = false
                            val rec = Record(
                                id = java.util.UUID.randomUUID().toString(),
                                registry = registry?.id ?: "",
                                serial = query.trim(),
                                pp = "", type = "", name = "", inv = "",
                            )
                            store.saveRecord(rec)
                            query = ""
                            onOpenCard(rec.id)
                        }) { Text("Продолжить вручную") }
                    },
                    dismissButton = { TextButton(onClick = { notFound = false }) { Text("Отмена") } }
                )
            }

            confirmOpen?.let { ref ->
                AlertDialog(
                    onDismissRequest = { confirmOpen = null },
                    title = { Text("Взять в работу?") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                ref.serial.ifBlank { "без серийного номера" },
                                fontWeight = FontWeight.Bold, fontSize = 15.sp
                            )
                            Text(
                                listOf(ref.type, ref.name).filter { it.isNotBlank() }.joinToString(" · "),
                                fontSize = 12.sp, color = Color(0xFF8FA6C4)
                            )
                            if (ref.pp.isNotBlank() || ref.inv.isNotBlank()) {
                                Text("п/п ${ref.pp} · инв. ${ref.inv}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                            }
                            if (ref.place.isNotBlank()) {
                                Text("Местонахождение: ${ref.place}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                            }
                            if (ref.cost.isNotBlank()) {
                                Text("Остаточная стоимость: ${ref.cost}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val row = ref
                            confirmOpen = null
                            openOrCreate(row)
                        }) { Text("В работу") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmOpen = null }) { Text("Отмена") }
                    }
                )
            }
        }
    }
}

private fun newRecordFrom(
    store: Store,
    registry: Registry?,
    ref: ru.kovtun.salemaker.data.RefRow,
): Record {
    val rec = Record(
        id = java.util.UUID.randomUUID().toString(),
        registry = registry?.id ?: "",
        serial = ref.serial.trim(),
        pp = ref.pp.trim(),
        type = ref.type.trim(),
        name = ref.name.trim(),
        inv = ref.inv.trim(),
    )
    return rec
}

@Composable
fun FilterChip(selected: Boolean, text: String, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
            Text(text, fontSize = 11.sp)
        }
    } else {
        OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
            Text(text, fontSize = 11.sp)
        }
    }
}

/** Компактный переключатель поля поиска — меньше стандартных кнопок. */
