package ru.kovtun.salemaker

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.kovtun.salemaker.data.CheckList
import ru.kovtun.salemaker.data.CheckLoader
import ru.kovtun.salemaker.data.CheckResult
import ru.kovtun.salemaker.data.CheckRow
import ru.kovtun.salemaker.data.CheckRules
import ru.kovtun.salemaker.data.CheckSort
import ru.kovtun.salemaker.data.DataLists
import ru.kovtun.salemaker.data.DataTables
import ru.kovtun.salemaker.data.Util
import ru.kovtun.salemaker.data.XlsxWriter
import java.io.File

private val CHECK_BG = Color(0xFF0E1520)
private val CHECK_MUTED = Color(0xFF8FA6C4)
private val CHECK_OK = Color(0xFF7CFFC4)
private val CHECK_FOUND = Color(0xFF123326)
private val CHECK_WARN = Color(0xFFFFC46B)
private val CHECK_ERR = Color(0xFFFF8A95)

/**
 * Чекование списка: загрузка данных (список АПК или файл Excel/CSV), поиск введённого
 * или отсканированного значения по выбранным столбцам и отметка найденной строки.
 *
 * Найденные строки подсвечиваются зелёным; при неоднозначности — выбор строки,
 * при повторе — «переписать / отказаться».
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckScreen(
    onBack: () -> Unit,
    onScan: () -> Unit,
) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    var showLoad by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showOpen by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var notFound by remember { mutableStateOf<String?>(null) }
    var choose by remember { mutableStateOf<List<CheckRow>?>(null) }
    var duplicate by remember { mutableStateOf<CheckRow?>(null) }
    var pending by remember { mutableStateOf("") }
    var editRow by remember { mutableStateOf<CheckRow?>(null) }

    val rows = remember(tick, CheckList.rows.size, CheckList.sort, CheckList.markedCount) { CheckList.visibleRows() }
    val hScroll = rememberScrollState()
    // строка состояния вынесена в значение: иначе подзаголовок не обновляется при загрузке
    val sortLabel = remember(tick) { CheckList.sort.label }
    val statusText = remember(tick) {
        if (!CheckList.isLoaded()) "Список не загружен"
        else "${CheckList.title} · отмечено ${CheckList.markedCount} из ${CheckList.total}"
    }

    fun write(row: CheckRow, value: String) {
        CheckList.mark(row.number, value)
        CheckList.save(context)
        Util.playCheckSound(context, Util.CheckSound.SUCCESS)
        message = "Записано в строку №${row.number}: $value"
        error = null
        query = ""                     // поле очищается для следующего значения
        tick++
        if (CheckList.sequential) onScan()
    }

    fun applyValue(raw: String) {
        val value = raw.trim()
        if (value.isEmpty()) return
        if (!CheckList.isLoaded()) {
            error = "Сначала загрузите список"
            return
        }
        if (CheckList.searchCols.isEmpty()) {
            error = "Не выбраны столбцы поиска — откройте настройки"
            return
        }
        when (val result = CheckRules.resolve(CheckList.rows, value, CheckList.searchCols, CheckList.hard)) {
            CheckResult.NotFound -> {
                error = "«$value» в списке не найдено"
                message = null
                query = ""
                Util.playCheckSound(context, Util.CheckSound.FAIL)
                // в поточном режиме спрашиваем: продолжать сканирование или остановиться
                if (CheckList.sequential) notFound = value
            }
            is CheckResult.Write -> write(result.row, value)
            is CheckResult.Choose -> {
                pending = value
                choose = result.candidates
            }
            is CheckResult.Duplicate -> {
                pending = value
                duplicate = result.row
                Util.playCheckSound(context, Util.CheckSound.DUPLICATE)
            }
        }
    }

    // значение из сканера
    LaunchedEffect(CheckList.pendingScan) {
        val scanned = CheckList.pendingScan ?: return@LaunchedEffect
        CheckList.pendingScan = null
        query = scanned
        applyValue(scanned)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = {
                Column {
                    Text("Чекование списка", fontSize = 17.sp)
                    Text(statusText, fontSize = 11.sp, color = CHECK_MUTED)
                }
            },
            navigationIcon = { TextButton(onClick = onBack) { Text("Назад") } },
            actions = {
                TextButton(onClick = { showSettings = true }, enabled = CheckList.isLoaded()) {
                    Text("Настройки", fontSize = 12.sp)
                }
            }
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (!CheckList.isLoaded()) {
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Данные для чекования не загружены", fontWeight = FontWeight.Bold)
                    Text(
                        "Загрузите загруженный список АПК или файл из рабочей папки (Excel/CSV). " +
                            "Каждой записи присваивается её порядковый номер из оригинала.",
                        fontSize = 12.sp, color = CHECK_MUTED, modifier = Modifier.padding(top = 8.dp)
                    )
                    Button(
                        onClick = { showLoad = true },
                        modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
                    ) { Text("Загрузить список") }
                    error?.let {
                        Text(it, color = CHECK_ERR, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
                    }
                }
                return@Column
            }

            // поле ввода / сканирование
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Значение для сверки", fontSize = 13.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { applyValue(query) }) { Text("Найти", fontSize = 12.sp) }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onScan, modifier = Modifier.weight(1f)) {
                    Text(if (CheckList.sequential) "Сканировать ( поток )" else "Сканировать", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { showLoad = true }) { Text("Загрузить", fontSize = 12.sp) }
                OutlinedButton(onClick = { showOpen = true }) { Text("Открыть", fontSize = 12.sp) }
            }

            message?.let {
                Text(it, Modifier.padding(horizontal = 10.dp, vertical = 2.dp), fontSize = 11.sp, color = CHECK_OK)
            }
            error?.let {
                Text(it, Modifier.padding(horizontal = 10.dp, vertical = 2.dp), fontSize = 11.sp, color = CHECK_ERR)
            }

            // порядок строк (выпадающий список) + сохранение результата
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    OutlinedButton(onClick = { sortMenu = true }) {
                        Text("Порядок: $sortLabel", fontSize = 11.sp)
                    }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        CheckSort.values().forEach { mode ->
                            DropdownMenuItem(
                                text = { Text(mode.label, fontSize = 12.sp) },
                                onClick = {
                                    sortMenu = false
                                    CheckList.sort = mode
                                    CheckList.save(context)
                                    tick++
                                }
                            )
                        }
                    }
                }
                Button(onClick = { showSave = true }, modifier = Modifier.weight(1f)) {
                    Text("Сохранить результат", fontSize = 12.sp)
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp)
                    .horizontalScroll(hScroll),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.width(NUM_W)) { Text("№", fontSize = 10.sp, color = CHECK_MUTED) }
                Box(Modifier.width(MARK_W)) { Text("Сверка", fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                CheckList.columns.forEach { title ->
                    Box(Modifier.width(COL_W).padding(end = 4.dp)) {
                        Text(
                            title, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Text(
                "Таблица листается вбок; зелёные строки — уже сверенные.",
                Modifier.padding(horizontal = 10.dp, vertical = 2.dp), fontSize = 10.sp, color = CHECK_MUTED
            )
            if (rows.isEmpty()) {
                Text("Список пуст", Modifier.padding(12.dp), fontSize = 13.sp, color = CHECK_MUTED)
            }
            LazyColumn(Modifier.weight(1f)) {
                items(rows, key = { it.number }) { row ->
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(hScroll)
                            .background(if (row.marked) CHECK_FOUND else CHECK_BG)
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.width(NUM_W)) {
                            Text("${row.number}", fontSize = 11.sp, color = CHECK_MUTED)
                        }
                        Box(
                            Modifier.width(MARK_W).height(34.dp)
                                .clickable { editRow = row },
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                if (row.marked) row.mark else "—",
                                fontSize = 11.sp,
                                color = if (row.marked) CHECK_OK else CHECK_MUTED,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        CheckList.columns.forEachIndexed { index, _ ->
                            Box(Modifier.width(COL_W).height(34.dp), contentAlignment = Alignment.CenterStart) {
                                Text(
                                    row.cell(index), fontSize = 11.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLoad) {
        LoadDialog(
            onDismiss = { showLoad = false },
            onLoaded = { table, title, label ->
                CheckList.start(title, label, table)
                CheckList.save(context)
                message = "Загружено: ${table.columns.size} колонок, ${Util.pluralRows(table.rows.size)}"
                error = null
                query = ""
                showLoad = false
                tick++
            },
            onError = { text ->
                error = text
                showLoad = false
            }
        )
    }

    if (showSettings) {
        CheckSettingsDialog(
            onDismiss = { showSettings = false },
            onChanged = { tick++ },
            onClearMarks = {
                CheckList.clearMarks()
                CheckList.save(context)
                message = "Отметки сверки очищены"
                tick++
            },
            onClearAll = {
                CheckList.delete(context)
                showSettings = false
                tick++
            }
        )
    }

    // ------------------------------------------------------------ открыть сохранённую сессию
    if (showOpen) {
        val sessions = remember(showOpen, tick) { CheckList.sessions(context) }
        AlertDialog(
            onDismissRequest = { showOpen = false },
            title = { Text("Открыть чекование", fontSize = 15.sp) },
            text = {
                if (sessions.isEmpty()) {
                    Text("Сохранённых списков чекования нет.", fontSize = 13.sp)
                } else {
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        sessions.forEach { entry ->
                            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
                                Row(
                                    Modifier.fillMaxWidth().padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(entry.name.ifBlank { "Список" }, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            "${entry.source.ifBlank { "источник не указан" }} · " +
                                                "отмечено ${entry.marked} из ${entry.total}",
                                            fontSize = 10.sp, color = CHECK_MUTED
                                        )
                                    }
                                    TextButton(onClick = {
                                        if (CheckList.open(context, entry.id)) {
                                            showOpen = false
                                            query = ""
                                            message = "Открыт список «${entry.name}» — можно дополнять"
                                            error = null
                                            tick++
                                        } else {
                                            error = "Не удалось открыть список чекования"
                                        }
                                    }) { Text("Открыть", fontSize = 11.sp) }
                                    TextButton(onClick = {
                                        CheckList.deleteSession(context, entry.id)
                                        tick++
                                    }) { Text("✕", fontSize = 12.sp, color = CHECK_ERR) }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showOpen = false }) { Text("Закрыть") } }
        )
    }

    // ------------------------------------------------------------ сохранение результата
    if (showSave) {
        SaveResultDialog(
            onDismiss = { showSave = false },
            onMessage = { message = it },
        )
    }

    // ------------------------------------------------------------ не найдено в потоке
    notFound?.let { value ->
        AlertDialog(
            onDismissRequest = { notFound = null },
            title = { Text("Не найдено", fontSize = 15.sp) },
            text = {
                Text(
                    "Значение «$value» в списке не найдено.\nПродолжить сканирование?",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    notFound = null
                    onScan()
                }) { Text("Продолжить сканирование") }
            },
            dismissButton = {
                TextButton(onClick = { notFound = null }) { Text("Остановиться") }
            }
        )
    }

    // выбор строки при нескольких совпадениях
    choose?.let { candidates ->
        AlertDialog(
            onDismissRequest = { choose = null },
            title = { Text("Найдено несколько записей", fontSize = 15.sp) },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("В какую строку внести «$pending»?", fontSize = 12.sp, color = CHECK_MUTED)
                    candidates.forEach { row ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (row.marked) {
                                        choose = null
                                        duplicate = row
                                        Util.playCheckSound(context, Util.CheckSound.DUPLICATE)
                                    } else {
                                        choose = null
                                        write(row, pending)
                                    }
                                }.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        CheckRules.rowCaption(row, CheckList.columns),
                                        fontSize = 12.sp
                                    )
                                    if (row.marked) {
                                        Text("заполнено: ${row.mark}", fontSize = 10.sp, color = CHECK_WARN)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choose = null }) { Text("Отмена") } }
        )
    }

    // переписать уже заполненную строку
    duplicate?.let { row ->
        AlertDialog(
            onDismissRequest = { duplicate = null },
            title = { Text("Запись уже сверена", fontSize = 15.sp) },
            text = {
                Text(
                    "Строка №${row.number} уже заполнена значением «${row.mark}».\n" +
                        "Переписать значением «$pending»?",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    duplicate = null
                    write(row, pending)
                }) { Text("Переписать", color = CHECK_WARN) }
            },
            dismissButton = {
                TextButton(onClick = {
                    duplicate = null
                    message = "Внесение «$pending» отменено"
                }) { Text("Отказаться") }
            }
        )
    }

    // правка отметки строки
    editRow?.let { row ->
        var value by remember(row.number) { mutableStateOf(row.mark) }
        AlertDialog(
            onDismissRequest = { editRow = null },
            title = { Text("Строка №${row.number}", fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(CheckRules.rowCaption(row, CheckList.columns, 5), fontSize = 11.sp, color = CHECK_MUTED)
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it },
                        label = { Text("Значение сверки", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (value.isBlank()) CheckList.clearMark(row.number)
                    else CheckList.mark(row.number, value.trim())
                    CheckList.save(context)
                    editRow = null
                    tick++
                }) { Text("Сохранить") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        CheckList.clearMark(row.number)
                        CheckList.save(context)
                        editRow = null
                        tick++
                    }) { Text("Очистить", color = CHECK_ERR, fontSize = 12.sp) }
                    TextButton(onClick = { editRow = null }) { Text("Отмена") }
                }
            }
        )
    }
}

// ------------------------------------------------------------------ загрузка данных

@Composable
private fun LoadDialog(
    onDismiss: () -> Unit,
    onLoaded: (CheckRules.Table, String, String) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val saved = remember { DataLists.lists(context) }
    var source by remember { mutableStateOf(if (saved.isEmpty()) "file" else "list") }
    var listId by remember { mutableStateOf(saved.firstOrNull()?.id.orEmpty()) }
    var uri by remember { mutableStateOf("") }
    var fileName by remember { mutableStateOf("") }
    var sheet by remember { mutableStateOf("") }
    var sheets by remember { mutableStateOf<List<String>>(emptyList()) }
    var headerRow by remember { mutableStateOf("1") }
    var fromCol by remember { mutableStateOf("") }
    var toCol by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        if (picked == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                picked, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        uri = picked.toString()
        fileName = CheckLoader.displayName(context, picked)
        sheet = ""
        sheets = if (CheckLoader.isExcel(fileName)) CheckLoader.sheetNames(context, uri) else emptyList()
    }

    fun load() {
        val header = headerRow.filter { it.isDigit() }.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val from = CheckLoader.columnOf(fromCol).coerceAtLeast(0)
        val to = CheckLoader.columnOf(toCol)
        val options = CheckLoader.Options(sheet = sheet, headerRow = header, colFrom = from, colTo = to)
        val table = when {
            source == "list" -> CheckLoader.fromList(context, listId, options)
            uri.isBlank() -> null
            else -> CheckLoader.fromFile(context, uri, fileName, options)
        }
        if (table == null || table.columns.isEmpty()) {
            onError("Не удалось загрузить данные: проверьте файл, лист, строку заголовков и колонки")
            return
        }
        val title = when {
            source == "list" -> saved.firstOrNull { it.id == listId }?.name.orEmpty().ifBlank { "Список" }
            else -> fileName.substringBeforeLast('.')
        }
        onLoaded(table, title, if (source == "list") "список АПК" else fileName)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Загрузка данных для чекования", fontSize = 15.sp) },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Источник", fontSize = 12.sp, color = CHECK_MUTED)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = source == "list",
                        enabled = saved.isNotEmpty(),
                        onClick = { source = "list" }
                    )
                    Text(
                        if (saved.isEmpty()) "Загруженных списков АПК нет" else "Загруженный список АПК",
                        fontSize = 12.sp, color = if (saved.isEmpty()) CHECK_MUTED else Color.Unspecified
                    )
                }
                if (source == "list") {
                    saved.forEach { entry ->
                        Row(
                            Modifier.fillMaxWidth().clickable { listId = entry.id },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = listId == entry.id, onClick = { listId = entry.id })
                            Text(
                                "${entry.name} (" + Util.pluralRows(entry.rows) + ")",
                                fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = source == "file", onClick = { source = "file" })
                    Text("Файл из рабочей папки (Excel/CSV)", fontSize = 12.sp)
                }
                if (source == "file") {
                    OutlinedButton(onClick = {
                        picker.launch(
                            arrayOf(
                                "text/csv", "text/comma-separated-values",
                                "application/vnd.ms-excel",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "*/*",
                            )
                        )
                    }) { Text(if (fileName.isBlank()) "Выбрать файл…" else "Сменить файл…", fontSize = 11.sp) }
                    if (fileName.isNotBlank()) Text(fileName, fontSize = 11.sp, color = CHECK_OK)
                    if (sheets.isNotEmpty()) {
                        Text("Лист", fontSize = 12.sp, color = CHECK_MUTED)
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            sheets.forEach { name ->
                                SearchChip(selected = sheet == name, text = name) { sheet = name }
                            }
                        }
                    }
                }

                Text("Параметры", fontSize = 12.sp, color = CHECK_MUTED)
                OutlinedTextField(
                    value = headerRow,
                    onValueChange = { headerRow = it.filter { ch -> ch.isDigit() }.take(3) },
                    label = { Text("Строка заголовков (по умолчанию 1)", fontSize = 11.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = fromCol,
                        onValueChange = { fromCol = it.uppercase().filter { ch -> ch in 'A'..'Z' }.take(3) },
                        label = { Text("С колонки", fontSize = 11.sp) },
                        placeholder = { Text("A", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = toCol,
                        onValueChange = { toCol = it.uppercase().filter { ch -> ch in 'A'..'Z' }.take(3) },
                        label = { Text("По колонку", fontSize = 11.sp) },
                        placeholder = { Text("все", fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    "Пустые поля колонок — загрузить все колонки. Пропущенные строки пропускаются.",
                    fontSize = 10.sp, color = CHECK_MUTED
                )
            }
        },
        confirmButton = { TextButton(onClick = { load() }) { Text("Загрузить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

// ------------------------------------------------------------------ настройки чекования

@Composable
private fun CheckSettingsDialog(
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
    onClearMarks: () -> Unit,
    onClearAll: () -> Unit,
) {
    val context = LocalContext.current
    var hard by remember { mutableStateOf(CheckList.hard) }
    var sequential by remember { mutableStateOf(CheckList.sequential) }
    var sound by remember { mutableStateOf(Util.checkSoundEnabled(context)) }
    var selected by remember { mutableStateOf(CheckList.searchCols) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Настройки чекования", fontSize = 15.sp) },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Столбцы поиска (до 3, порядок важен)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                // выбранные показываются первыми — их видно и легко снять
                val ordered = selected + CheckList.columns.indices.filter { it !in selected }
                ordered.forEach { index ->
                    val title = CheckList.columns.getOrElse(index) { "Колонка ${index + 1}" }
                    val order = selected.indexOf(index)
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selected = if (order >= 0) selected - index
                            else if (selected.size < 3) selected + index else selected
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = order >= 0, onCheckedChange = null, modifier = Modifier.size(28.dp))
                        Text(
                            if (order >= 0) "${order + 1}. $title" else title,
                            fontSize = 12.sp,
                            color = if (order >= 0) CHECK_OK else Color.Unspecified,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = hard, onCheckedChange = { hard = it }, modifier = Modifier.size(28.dp))
                    Text("Жёсткий поиск (только полное совпадение)", fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = sequential, onCheckedChange = { sequential = it }, modifier = Modifier.size(28.dp))
                    Text("Поточное сканирование (камера не закрывается)", fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = sound, onCheckedChange = { sound = it }, modifier = Modifier.size(28.dp))
                    Text("Звуки: успех — 2 пика, не найдено — сигнал, дублирование — 3 пика", fontSize = 12.sp)
                }
                Spacer(Modifier.height(4.dp))
                OutlinedButton(onClick = { onClearMarks() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Очистить отметки сверки", fontSize = 12.sp)
                }
                OutlinedButton(onClick = { onClearAll() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Удалить таблицу чекования", fontSize = 12.sp, color = CHECK_ERR)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                CheckList.searchCols = selected
                CheckList.hard = hard
                CheckList.sequential = sequential
                Util.saveSetting(context, Util.KEY_CHECK_SOUND, if (sound) "1" else "0")
                CheckList.save(context)
                onChanged()
                onDismiss()
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

private val NUM_W = 44.dp
private val MARK_W = 120.dp
private val COL_W = 130.dp

/**
 * Сохранение результата чекования — как в «Сборе данных»: формат CSV/Excel,
 * запись в рабочую папку или «Поделиться».
 */
@Composable
private fun SaveResultDialog(
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val folder = remember { DataTables.folderLabel(context) }
    var format by remember { mutableStateOf(DataTables.defaultFormat(context)) }

    fun table(): List<List<String>> {
        val out = ArrayList<List<String>>()
        out.add(listOf("№", "Сверка") + CheckList.columns)
        CheckList.rows.sortedBy { it.number }.forEach { row ->
            out.add(listOf(row.number.toString(), row.mark) + CheckList.columns.indices.map { row.cell(it) })
        }
        return out
    }

    fun csvBytes(): ByteArray {
        val sb = StringBuilder("\ufeff")
        table().forEach { line ->
            sb.append(line.joinToString(";") { "\"" + it.replace("\"", "\"\"") + "\"" }).append("\r\n")
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun baseName(): String = DataTables.sanitize("Чекование_" + CheckList.title.ifBlank { "список" })

    fun exportFile(): File? = runCatching {
        val base = baseName()
        if (format == DataTables.FORMAT_XLSX) {
            val rows = table()
            val file = File(context.cacheDir, "$base.xlsx")
            XlsxWriter.write(file, rows, headerRows = 1, widths = List(rows.firstOrNull()?.size ?: 1) { 18 })
            file
        } else {
            File(context.cacheDir, "$base.csv").apply { writeBytes(csvBytes()) }
        }
    }.getOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Сохранить результат", fontSize = 15.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Строк в файле: ${CheckList.total} · сверено: ${CheckList.markedCount}",
                    fontSize = 12.sp, color = CHECK_MUTED
                )
                Text("Формат", fontSize = 12.sp, color = CHECK_MUTED)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (format == DataTables.FORMAT_CSV) Button(onClick = { }) { Text("CSV", fontSize = 12.sp) }
                    else OutlinedButton(onClick = { format = DataTables.FORMAT_CSV }) { Text("CSV", fontSize = 12.sp) }
                    if (format == DataTables.FORMAT_XLSX) Button(onClick = { }) { Text("Excel", fontSize = 12.sp) }
                    else OutlinedButton(onClick = { format = DataTables.FORMAT_XLSX }) { Text("Excel", fontSize = 12.sp) }
                }
                Text(
                    if (folder.isBlank())
                        "Рабочая папка не выбрана (Настройки → Приложение → «Место хранения рабочих файлов»). " +
                            "Файл можно передать кнопкой «Поделиться»."
                    else "Файл будет записан в папку: $folder",
                    fontSize = 10.sp, color = CHECK_MUTED
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val file = exportFile()
                val ok = file != null && DataTables.writeFileToFolder(
                    context,
                    file.name,
                    DataTables.mimeOf(format),
                    file.readBytes(),
                )
                onMessage(
                    if (ok) "Результат сохранён в папку: $folder"
                    else if (folder.isBlank()) "Рабочая папка не выбрана — используйте «Поделиться»"
                    else "Не удалось записать файл в папку"
                )
                file?.delete()
                onDismiss()
            }) { Text("Сохранить в папку") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    val file = exportFile()
                    if (file != null) {
                        runCatching {
                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                context, "${context.packageName}.fileprovider", file
                            )
                            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = DataTables.mimeOf(format)
                                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(android.content.Intent.createChooser(intent, "Передать результат"))
                        }
                    }
                    onDismiss()
                }) { Text("Поделиться", fontSize = 12.sp) }
                TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        }
    )
}
