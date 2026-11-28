package ru.kovtun.salemaker

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.kovtun.salemaker.data.DataTables
import ru.kovtun.salemaker.data.DataTemplates
import ru.kovtun.salemaker.data.KitInfo
import ru.kovtun.salemaker.data.RefAutofill
import ru.kovtun.salemaker.data.RefFields
import ru.kovtun.salemaker.data.Store
import ru.kovtun.salemaker.data.Util
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val NUM_W = 30.dp
private val CELL_W = 104.dp
private val AUTO_W = 122.dp
private val ROW_H = 46.dp
private val LINE = Color(0xFF2C3A4E)
private val MUTED = Color(0xFF8FA6C4)
private val INK = Color(0xFFE6EEF7)
private val DUP = Color(0xFFFF6B7A)
private val OK = Color(0xFF7CFFC4)

/**
 * Правка ячейки заполненной строки.
 * @param rowIndex индекс строки для DataDraft (1..N), а не номер на экране
 * @param display  номер строки, который видит пользователь (снизу вверх)
 */
private data class CellEdit(val rowIndex: Int, val col: Int, val display: Int)

/** Меню действий над заполненной строкой (тап по номеру строки). */
private data class RowMenu(val rowIndex: Int, val display: Int)

/**
 * Сбор данных: таблица с автопереносом строк, проверкой дублей,
 * автоподстановкой из справочника и сохранением именованных таблиц.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataCaptureScreen(
    store: Store,
    kit: KitInfo?,
    onBack: () -> Unit,
    onScanCell: (row: Int, col: Int, sequential: Boolean) -> Unit,
) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    remember { DataDraft.load(context) }

    val resolver = remember(store, kit?.id) { RefAutofill(store, kit?.id) }

    var showSettings by remember { mutableStateOf(false) }
    var showSave by remember { mutableStateOf(false) }
    var showOpen by remember { mutableStateOf(false) }
    var showClear by remember { mutableStateOf(false) }
    var showNew by remember { mutableStateOf(false) }
    var pendingCols by remember { mutableStateOf<Int?>(null) }
    var pendingTitles by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingDup by remember { mutableStateOf<List<Boolean>>(emptyList()) }
    // rowIndex — индекс строки в DataDraft.rows + 1 (НЕ путать с номером на экране)
    var editCell by remember { mutableStateOf<CellEdit?>(null) }
    var rowMenu by remember { mutableStateOf<RowMenu?>(null) }
    var showExport by remember { mutableStateOf(false) }
    var exportPickFormat by remember { mutableStateOf(DataTables.FORMAT_CSV) }
    var editText by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    // активная ячейка строки ввода: подсвечивается, двойной тап открывает окно ввода
    var activeCol by remember { mutableStateOf(0) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current

    val hScroll = rememberScrollState()
    val listState = rememberLazyListState()

    // выбор папки для экспорта (по умолчанию открывается рабочий каталог из настроек)
    val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val ok = runCatching {
            DataTables.exportToFolder(context, resolver, exportPickFormat, uri.toString())
        }.getOrDefault(false)
        message = if (ok) "Файл сохранён в выбранную папку" else "Не удалось сохранить файл"
    }

    fun persist() {
        DataDraft.save(context)
        tick++
    }

    fun tryCommit() {
        if (DataDraft.commitDraft(false)) {
            resolver.clear()
            persist()
        }
    }

    /** Применяет имена столбцов и флажки дублей из диалога настроек. */
    fun applyTitlesAndDup(titles: List<String>, dup: List<Boolean>) {
        DataDraft.ensure()
        for (c in 0 until DataDraft.cols) {
            DataDraft.colTitles[c] = titles.getOrElse(c) { "" }
            DataDraft.inputDup[c] = dup.getOrElse(c) { false }
        }
    }

    /** «Готово» в настройках: число столбцов, имена и флажки применяются вместе. */
    fun applySettings(cols: Int, titles: List<String>, dup: List<Boolean>) {
        if (cols != DataDraft.cols) {
            if (DataDraft.isEmptyData()) {
                DataDraft.changeCols(cols)
                applyTitlesAndDup(titles, dup)
                resolver.clear()
                persist()
            } else {
                // данные есть — сначала спрашиваем подтверждение о переносе
                pendingTitles = titles
                pendingDup = dup
                pendingCols = cols
            }
        } else {
            applyTitlesAndDup(titles, dup)
            resolver.clear()
            persist()
        }
    }

    val t = tick
    DataDraft.ensure()

    val dupInput = remember(t) {
        (0 until DataDraft.cols).map { c -> DataDraft.duplicates(c) }
    }
    val dupAuto = remember(t) {
        DataDraft.autoCols.map { auto ->
            DataDraft.duplicatesOf(DataDraft.rows.map { r -> resolver.value(auto, r.getOrElse(auto.srcCol) { "" }) })
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = {
                // читаем tick, иначе Compose пропускает пересборку заголовка при переименовании
                val _t = tick
                Text(
                    DataDraft.name.ifBlank { "Сбор данных" },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            navigationIcon = {
                TextButton(onClick = {
                    DataDraft.save(context)
                    onBack()
                }) { Text("Назад") }
            },
            actions = {
                TextButton(onClick = { showSave = true }) { Text("Сохранить", fontSize = 12.sp) }
            }
        )
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { showOpen = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) { Text("Открыть", fontSize = 11.sp) }
                OutlinedButton(
                    onClick = { showNew = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) { Text("Новая", fontSize = 11.sp) }
                OutlinedButton(
                    onClick = { showSettings = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) { Text("Настройки", fontSize = 11.sp) }
            }

            Text(infoLine(), fontSize = 11.sp, color = MUTED, maxLines = 2)

            message?.let { Text(it, fontSize = 11.sp, color = OK) }

            Row(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxHeight(),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                item {
                    Row(
                        Modifier.horizontalScroll(hScroll),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NumCell(header = true)
                        for (c in 0 until DataDraft.cols) {
                            HeaderCell(DataDraft.colTitle(c), CELL_W, dupMark = DataDraft.inputDup.getOrElse(c) { false })
                        }
                        DataDraft.autoCols.forEach { a ->
                            HeaderCell(a.title.ifBlank { "Авто" }, AUTO_W, dupMark = a.dupCheck)
                        }
                        Spacer(Modifier.width(30.dp))
                    }
                }

                // строка ввода — всегда сверху и всегда пустая после автопереноса
                item {
                    Row(
                        Modifier.horizontalScroll(hScroll),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NumCell(number = "${DataDraft.rows.size + 1}", active = true)
                        for (c in 0 until DataDraft.cols) {
                            val v = DataDraft.draft.getOrElse(c) { "" }
                            val isDup = dupInput.getOrNull(c)?.contains(v.trim().uppercase()) == true
                            DraftCell(
                                value = v,
                                dup = isDup,
                                active = c == activeCol,
                                onFocus = { activeCol = c },
                                onDoubleTap = {
                                    // как одиночный тап по неактивной (заполненной) ячейке
                                    activeCol = c
                                    editText = DataDraft.draft.getOrElse(c) { "" }
                                    editCell = CellEdit(0, c, DataDraft.rows.size + 1)
                                    focusManager.clearFocus()
                                },
                                onValue = { nv ->
                                    DataDraft.setCell(0, c, nv)
                                    DataDraft.save(context)
                                    tick++
                                },
                                onDone = { tryCommit() }
                            )
                        }
                        DataDraft.autoCols.forEach { a ->
                            val src = DataDraft.draft.getOrElse(a.srcCol) { "" }
                            val v = resolver.value(a, src)
                            val isDup = dupAuto.getOrNull(DataDraft.autoCols.indexOf(a))?.contains(v.trim().uppercase()) == true
                            ValueCell(v, AUTO_W, dup = isDup, muted = true, onClick = null)
                        }
                        // перенос строки в таблицу (в том числе частично заполненной)
                        Box(
                            Modifier.size(width = 30.dp, height = ROW_H).clickable {
                                if (DataDraft.commitDraft(true)) {
                                    resolver.clear()
                                    persist()
                                }
                            },
                            contentAlignment = Alignment.Center
                        ) { Text("✓", fontSize = 14.sp, color = OK) }
                    }
                }

                itemsIndexed(DataDraft.rows) { index, row ->
                    // нумерация снизу вверх: нижняя строка = 1, новые записи получают больший номер
                    val display = DataDraft.rows.size - index
                    val rowIndex = index + 1          // индекс для DataDraft (1..N)
                    Row(
                        Modifier.horizontalScroll(hScroll),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        NumCell(number = "$display", onClick = {
                            rowMenu = RowMenu(rowIndex, display)
                        })
                        for (c in 0 until DataDraft.cols) {
                            val v = row.getOrElse(c) { "" }
                            val isDup = dupInput.getOrNull(c)?.contains(v.trim().uppercase()) == true
                            ValueCell(
                                text = v,
                                width = CELL_W,
                                dup = isDup,
                                muted = false,
                                onClick = {
                                    editCell = CellEdit(rowIndex, c, display)
                                    editText = v
                                }
                            )
                        }
                        DataDraft.autoCols.forEach { a ->
                            val v = resolver.value(a, row.getOrElse(a.srcCol) { "" })
                            val isDup = dupAuto.getOrNull(DataDraft.autoCols.indexOf(a))?.contains(v.trim().uppercase()) == true
                            ValueCell(v, AUTO_W, dup = isDup, muted = true, onClick = null)
                        }
                        Box(
                            Modifier.size(width = 30.dp, height = ROW_H).clickable {
                                DataDraft.deleteRow(rowIndex)
                                resolver.clear()
                                persist()
                            },
                            contentAlignment = Alignment.Center
                        ) { Text("✕", fontSize = 13.sp, color = Color(0xFF7F8FA6)) }
                    }
                }
                }
                // индикатор вертикальной прокрутки: видно, что есть строки вне экрана
                VerticalTableBar(listState, Modifier.fillMaxHeight().padding(start = 3.dp))
            }

            // индикатор горизонтальной прокрутки (столбцы не влезают по ширине)
            HorizontalTableBar(hScroll)

            // сканирование в первую свободную ячейку строки ввода
            Button(
                onClick = {
                    DataDraft.scansDone = 0        // новый блок сканирования
                    onScanCell(0, DataDraft.firstDraftCell(), DataDraft.sequential)
                },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 10.dp)
            ) { Text(if (DataDraft.sequential) "Сканировать (последовательно)" else "Сканировать", fontSize = 13.sp) }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = { showClear = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) { Text("Очистить таблицу", fontSize = 11.sp, color = DUP) }
                OutlinedButton(
                    onClick = { showExport = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) { Text("Передать / Экспорт", fontSize = 11.sp) }
            }
        }
    }

    // ------------------------------------------------------------- правка ячейки

    editCell?.let { cell ->
        val col = cell.col
        val boundAutos = DataDraft.autoCols.filter { it.srcCol == col }
        var searchDone by remember(cell.rowIndex, col) { mutableStateOf(false) }
        var found by remember(cell.rowIndex, col) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
        var searchMode by remember(cell.rowIndex, col) { mutableStateOf(Util.searchMode(context)) }
        // столбцы поиска — те же, что в настройках приложения и на остальных экранах
        var activeCols by remember(cell.rowIndex, col) { mutableStateOf(Util.activeSearchColumns(context)) }
        // найденные карточки: если их несколько — пользователь выбирает нужную
        var foundRows by remember(cell.rowIndex, col) {
            mutableStateOf<List<ru.kovtun.salemaker.data.RefRow>>(emptyList())
        }
        // какая карточка выбрана вручную (когда поиск дал несколько результатов)
        var pickedSerial by remember(cell.rowIndex, col) { mutableStateOf<String?>(null) }
        val autoRule = boundAutos.firstOrNull()

        fun preview(value: String): List<Pair<String, String>> {
            val v = value.trim()
            if (v.isEmpty() || kit == null) return emptyList()
            if (boundAutos.isNotEmpty()) {
                return boundAutos.map { a -> RefFields.label(a.field) to resolver.value(a, v) }
            }
            val row = runCatching {
                store.findReferenceMulti(kit.id, v, activeCols, exactOnly = searchMode == Util.SEARCH_HARD)
            }.getOrDefault(emptyList()).firstOrNull() ?: return emptyList()
            return listOf(
                "Серийный номер" to row.serial,
                "Тип" to row.type,
                "Наименование" to row.name,
            )
        }

        AlertDialog(
            onDismissRequest = { editCell = null },
            title = { Text("Строка ${cell.display} · столбец ${col + 1}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // столбцы поиска и режим «жёсткий» — над строкой значения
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
                    OutlinedTextField(
                        value = editText,
                        onValueChange = {
                            editText = it
                            searchDone = false
                        },
                        label = { Text("Значение") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                editCell = null
                                onScanCell(cell.rowIndex, col, false)
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                        ) { Text("Сканировать", fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = {
                                // применяем изменённое значение и обновляем связанные авто-столбцы
                                DataDraft.setCell(cell.rowIndex, col, editText.trim())
                                resolver.clear()
                                DataDraft.save(context)
                                val rows = autoRule?.let { rule ->
                                    resolver.valuesFor(rule, editText).also { list ->
                                        // единственное совпадение применяем сразу
                                        if (list.size == 1) resolver.pick(rule, list.first())
                                    }
                                } ?: emptyList()
                                foundRows = rows
                                pickedSerial = null
                                found = preview(editText)
                                searchDone = true
                                tick++
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                        ) { Text("Поиск", fontSize = 11.sp) }
                    }
                    if (searchDone) {
                        if (kit == null) {
                            Text("Комплект не импортирован — поиск недоступен", fontSize = 11.sp, color = DUP)
                        } else if (foundRows.size > 1) {
                            // неоднозначно: показываем карточки, выбор применяется ко всем столбцам правила
                            Text(
                                if (pickedSerial == null) "Найдено ${foundRows.size} карточек — выберите нужную:"
                                else "Выбрана карточка $pickedSerial — значения подставлены",
                                fontSize = 11.sp, color = OK
                            )
                            if (pickedSerial != null) {
                                found.filter { it.second.isNotBlank() }.forEach { (label, value) ->
                                    Text("$label: $value", fontSize = 11.sp, color = Color(0xFF9FD8C0))
                                }
                            }
                            LazyColumn(Modifier.height(190.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(foundRows) { row ->
                                    val chosen = pickedSerial != null && row.serial == pickedSerial
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (chosen) Color(0xFF16334A) else Color(0xFF121A26)
                                        ),
                                        border = if (chosen) androidx.compose.foundation.BorderStroke(1.dp, OK) else null,
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            autoRule?.let { resolver.pick(it, row) }
                                            pickedSerial = row.serial
                                            found = preview(editText)
                                            tick++
                                        }
                                    ) {
                                        Column(Modifier.padding(8.dp)) {
                                            Text(
                                                row.serial.ifBlank { "без номера" },
                                                fontSize = 12.sp, fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                listOf(row.type, row.name).filter { it.isNotBlank() }
                                                    .joinToString(" · "),
                                                fontSize = 10.sp, color = MUTED, maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "п/п ${row.pp} · инв. ${row.inv}",
                                                fontSize = 10.sp, color = MUTED
                                            )
                                        }
                                    }
                                }
                            }
                        } else if (found.all { it.second.isBlank() }) {
                            Text("В справочнике не найдено", fontSize = 11.sp, color = DUP)
                        } else {
                            found.filter { it.second.isNotBlank() }.forEach { (label, value) ->
                                Text("$label: $value", fontSize = 11.sp, color = Color(0xFF9FD8C0))
                            }
                            Text(
                                "Значение применено, связанные столбцы обновлены",
                                fontSize = 10.sp, color = MUTED
                            )
                        }
                    } else if (boundAutos.isNotEmpty()) {
                        Text(
                            "«Поиск» — проверить значение по справочнику и обновить столбцы: " +
                                boundAutos.joinToString { it.title.ifBlank { RefFields.label(it.field) } },
                            fontSize = 10.sp, color = MUTED
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    DataDraft.setCell(cell.rowIndex, col, editText.trim())
                    resolver.clear()
                    DataDraft.save(context)
                    tick++
                    editCell = null
                }) { Text("Сохранить") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        DataDraft.deleteRow(cell.rowIndex)
                        editCell = null
                        resolver.clear()
                        persist()
                    }) { Text("Удалить строку", color = DUP, fontSize = 11.sp) }
                    TextButton(onClick = { editCell = null }) { Text("Отмена", fontSize = 11.sp) }
                }
            }
        )
    }

    // ------------------------------------------------------------- настройки

    if (showSettings) {
        SettingsDialog(
            kit = kit,
            onDone = { cols, titles, dup ->
                showSettings = false
                applySettings(cols, titles, dup)
            },
            onCancel = { showSettings = false },
            onChanged = { resolver.clear(); persist() }
        )
    }

    // ------------------------------------------------------------- диалоги

    if (showSave) {
        var nameInput by remember { mutableStateOf(DataDraft.name) }
        val folder = DataTables.folderLabel(context)
        AlertDialog(
            onDismissRequest = { showSave = false },
            title = { Text("Сохранить таблицу") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Название") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        if (folder.isBlank())
                            "Папка хранения не выбрана в настройках приложения — файл сохранится во внутренней памяти."
                        else "Файлы будут записаны в папку: $folder",
                        fontSize = 11.sp, color = MUTED
                    )
                    Text(
                        "Сохраняются <Имя>.csv (данные) и <Имя>.json (настройки столбцов).",
                        fontSize = 11.sp, color = MUTED
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    DataDraft.name = nameInput.trim()
                    val res = runCatching { DataTables.save(context, resolver) }.getOrNull()
                    message = when {
                        res == null -> "Не удалось сохранить таблицу"
                        res.inFolder -> "Сохранено в папку: ${res.folderLabel}"
                        else -> "Сохранено во внутренней памяти: ${res.name}"
                    }
                    showSave = false
                    tick++
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { showSave = false }) { Text("Отмена") } }
        )
    }

    if (showOpen) {
        val saved = remember(t) { DataTables.list(context) }
        AlertDialog(
            onDismissRequest = { showOpen = false },
            title = { Text("Открыть на дополнение") },
            text = {
                if (saved.isEmpty()) {
                    Text("Сохранённых таблиц нет.", fontSize = 13.sp)
                } else {
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        saved.forEach { e ->
                            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
                                Row(
                                    Modifier.fillMaxWidth().padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(e.name, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Text(
                                            "Столбцов: ${e.cols} · строк: ${e.rows} · " +
                                                SimpleDateFormat("dd.MM.yy HH:mm", Locale("ru")).format(Date(e.updatedAt)) +
                                                if (e.inFolder) " · в папке" else "",
                                            fontSize = 10.sp, color = MUTED
                                        )
                                    }
                                    TextButton(onClick = {
                                        if (DataTables.open(context, e.id)) {
                                            resolver.clear()
                                            DataDraft.save(context)
                                            message = "Открыта таблица «${e.name}» — можно дополнять"
                                        } else {
                                            message = "Не удалось открыть таблицу"
                                        }
                                        showOpen = false
                                        tick++
                                    }) { Text("Открыть", fontSize = 11.sp) }
                                    TextButton(onClick = {
                                        DataTables.delete(context, e.id)
                                        tick++
                                    }) { Text("✕", fontSize = 12.sp, color = DUP) }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showOpen = false }) { Text("Закрыть") } }
        )
    }

    if (showClear) {
        AlertDialog(
            onDismissRequest = { showClear = false },
            title = { Text("Очистить таблицу?") },
            text = {
                Text(
                    "Будут удалены все введённые строки (${DataDraft.rows.size}). " +
                        "Название и настройки столбцов сохранятся. Действие нельзя отменить.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    DataDraft.clearAll()
                    resolver.clear()
                    showClear = false
                    persist()
                    message = "Таблица очищена"
                }) { Text("Очистить", color = DUP) }
            },
            dismissButton = { TextButton(onClick = { showClear = false }) { Text("Отмена") } }
        )
    }

    if (showNew) {
        val templates = remember(t) { DataTemplates.list(context) }
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("Новая таблица") },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!DataDraft.isEmptyData()) {
                        Text(
                            "Текущая таблица (${DataDraft.rows.size} строк) будет закрыта без сохранения. " +
                                "Если данные нужны — сначала нажмите «Сохранить».",
                            fontSize = 11.sp, color = Color(0xFFFFB86B)
                        )
                    }
                    Text("Шаблон настроек", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Можно начать с чистого листа или взять сохранённые настройки столбцов.",
                        fontSize = 10.sp, color = MUTED
                    )
                    OutlinedButton(
                        onClick = {
                            DataDraft.newTable()
                            resolver.clear()
                            showNew = false
                            persist()
                            message = "Создана новая таблица"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("С чистого листа (1 столбец)", fontSize = 12.sp) }

                    if (templates.isEmpty()) {
                        Text(
                            "Сохранённых шаблонов нет. Их можно создать в «Настройки → Сохранить шаблон».",
                            fontSize = 10.sp, color = MUTED
                        )
                    }
                    templates.forEach { tpl ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
                            Row(
                                Modifier.fillMaxWidth().padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(tpl.name, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Text(tpl.summary(), fontSize = 10.sp, color = MUTED)
                                }
                                TextButton(onClick = {
                                    val ok = DataTemplates.apply(context, tpl.id)
                                    resolver.clear()
                                    showNew = false
                                    persist()
                                    message = if (ok) "Создана таблица по шаблону «${tpl.name}»"
                                    else "Не удалось применить шаблон"
                                }) { Text("Создать", fontSize = 11.sp) }
                                TextButton(onClick = {
                                    DataTemplates.delete(context, tpl.id)
                                    tick++
                                }) { Text("✕", fontSize = 12.sp, color = DUP) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showNew = false }) { Text("Отмена") }
            }
        )
    }

    pendingCols?.let { n ->
        AlertDialog(
            onDismissRequest = {
                pendingCols = null
                pendingTitles = emptyList()
                pendingDup = emptyList()
            },
            title = { Text("Сменить число столбцов?") },
            text = {
                Text(
                    "В таблице есть данные (${DataDraft.rows.size} строк). " +
                        "При переключении на $n столбц(а/ов) введённые значения будут " +
                        "последовательно перенесены в новую сетку — данные не потеряются, " +
                        "но строки перегруппируются.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    DataDraft.changeCols(n)
                    applyTitlesAndDup(pendingTitles, pendingDup)
                    pendingCols = null
                    pendingTitles = emptyList()
                    pendingDup = emptyList()
                    resolver.clear()
                    persist()
                }) { Text("Перенести") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingCols = null
                    pendingTitles = emptyList()
                    pendingDup = emptyList()
                }) { Text("Отмена") }
            }
        )
    }

    // ------------------------------------------------------------- меню строки

    rowMenu?.let { menu ->
        AlertDialog(
            onDismissRequest = { rowMenu = null },
            title = { Text("Строка ${menu.display}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Можно вставить пустую строку выше или ниже, изменить или удалить запись.",
                        fontSize = 11.sp, color = MUTED
                    )
                    OutlinedButton(
                        onClick = {
                            DataDraft.insertRow(menu.rowIndex)
                            rowMenu = null
                            resolver.clear()
                            persist()
                            message = "Вставлена пустая строка"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Вставить пустую строку выше", fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = {
                            DataDraft.insertRow(menu.rowIndex + 1)
                            rowMenu = null
                            resolver.clear()
                            persist()
                            message = "Вставлена пустая строка"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Вставить пустую строку ниже", fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = {
                            editCell = CellEdit(menu.rowIndex, 0, menu.display)
                            editText = DataDraft.cell(menu.rowIndex, 0)
                            rowMenu = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Изменить значение", fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = {
                            DataDraft.deleteRow(menu.rowIndex)
                            rowMenu = null
                            resolver.clear()
                            persist()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Удалить строку", fontSize = 12.sp, color = DUP) }
                }
            },
            confirmButton = { TextButton(onClick = { rowMenu = null }) { Text("Закрыть") } }
        )
    }

    // ------------------------------------------------------------- экспорт

    if (showExport) {
        val def = DataTables.defaultFormat(context)
        var format by remember { mutableStateOf(def) }
        AlertDialog(
            onDismissRequest = { showExport = false },
            title = { Text("Передать таблицу") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Формат файла", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Row(
                        Modifier.fillMaxWidth().clickable { format = DataTables.FORMAT_CSV },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = format == DataTables.FORMAT_CSV,
                            onClick = { format = DataTables.FORMAT_CSV }
                        )
                        Text("CSV (разделитель «;», открывается в Excel)", fontSize = 12.sp)
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { format = DataTables.FORMAT_XLSX },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = format == DataTables.FORMAT_XLSX,
                            onClick = { format = DataTables.FORMAT_XLSX }
                        )
                        Text("Excel (.xlsx)", fontSize = 12.sp)
                    }
                    Text(
                        "По умолчанию: " +
                            (if (def == DataTables.FORMAT_XLSX) "Excel" else "CSV") +
                            ". Значение по умолчанию задаётся в настройках таблицы.",
                        fontSize = 10.sp, color = MUTED
                    )

                    val workDir = Util.settings(context)["work_dir_uri"].orEmpty()
                    val folderName = DataTables.folderLabel(context)
                    Text("Куда сохранить", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (folderName.isBlank())
                            "Рабочий каталог не выбран в настройках приложения — можно выбрать папку вручную."
                        else "По умолчанию — рабочий каталог: $folderName",
                        fontSize = 10.sp, color = MUTED
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (workDir.isBlank()) {
                                    exportPickFormat = format
                                    showExport = false
                                    folderPicker.launch(null)
                                } else {
                                    val ok = runCatching {
                                        DataTables.exportToFolder(context, resolver, format, workDir)
                                    }.getOrDefault(false)
                                    message = if (ok) "Файл сохранён в папку: $folderName"
                                    else "Не удалось сохранить файл"
                                    showExport = false
                                }
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                        ) { Text(if (workDir.isBlank()) "Выбрать папку…" else "Сохранить в папку", fontSize = 11.sp) }
                        OutlinedButton(
                            onClick = {
                                exportPickFormat = format
                                showExport = false
                                folderPicker.launch(workDir.takeIf { it.isNotBlank() }?.let { android.net.Uri.parse(it) })
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                        ) { Text("Другая папка…", fontSize = 11.sp) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val ok = runCatching {
                        DataTables.exportAndShare(context, resolver, format)
                        true
                    }.getOrDefault(false)
                    if (!ok) message = "Не удалось подготовить файл"
                    showExport = false
                }) { Text("Поделиться") }
            },
            dismissButton = { TextButton(onClick = { showExport = false }) { Text("Отмена") } }
        )
    }
}

private fun infoLine(): String {
    val dup = (0 until DataDraft.cols).count { DataDraft.inputDup.getOrElse(it) { false } } +
        DataDraft.autoCols.count { it.dupCheck }
    val block = if (DataDraft.block > 0) "блок ${DataDraft.block}" else "без верификации"
    return "Столбцов: ${DataDraft.cols} · строк: ${DataDraft.rows.size} · " +
        "дубли: ${if (dup > 0) "вкл ($dup)" else "выкл"} · сканирование: " +
        (if (DataDraft.sequential) "последовательное, $block" else "по ячейке")
}

// ------------------------------------------------------------------ настройки

@Composable
private fun SettingsDialog(
    kit: KitInfo?,
    onDone: (Int, List<String>, List<Boolean>) -> Unit,
    onCancel: () -> Unit,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    var nameInput by remember { mutableStateOf(DataDraft.name) }
    var blockInput by remember { mutableStateOf(DataDraft.block.toString()) }
    var exportFmt by remember { mutableStateOf(DataTables.defaultFormat(context)) }
    // выбранное число столбцов применяется только по кнопке «Готово»
    var selCols by remember { mutableStateOf(DataDraft.cols) }
    // черновики названий и флажков дублей — на максимально возможное число столбцов,
    // чтобы поля появлялись сразу при выборе другого количества
    val titles = remember {
        mutableStateListOf<String>().apply {
            DataDraft.ensure()
            for (i in 0 until DataDraft.MAX_COLS) add(DataDraft.colTitles.getOrElse(i) { "" })
        }
    }
    val dupFlags = remember {
        mutableStateListOf<Boolean>().apply {
            DataDraft.ensure()
            for (i in 0 until DataDraft.MAX_COLS) add(DataDraft.inputDup.getOrElse(i) { false })
        }
    }
    var showSaveTemplate by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    val t = tick
    val scroll = rememberScrollState()

    // редактор дополнительного столбца показывается внутри этого же окна,
    // чтобы после сохранения вернуться в настройки, а не в основное окно
    var editingAuto by remember { mutableStateOf<AutoColumn?>(null) }
    var editingExisting by remember { mutableStateOf(false) }

    val autoBeingEdited = editingAuto
    if (autoBeingEdited != null) {
        AutoColumnDialog(
            initial = autoBeingEdited,
            existing = editingExisting,
            cols = selCols,
            onDismiss = { editingAuto = null },
            onDelete = {
                DataDraft.autoCols.removeAll { it.id == autoBeingEdited.id }
                editingAuto = null
                onChanged()
                tick++
            },
            onSave = { saved ->
                if (editingExisting) {
                    val first = saved.firstOrNull()
                    if (first != null) {
                        val idx = DataDraft.autoCols.indexOfFirst { it.id == first.id }
                        if (idx >= 0) DataDraft.autoCols[idx] = first else DataDraft.autoCols.add(first)
                    }
                } else {
                    DataDraft.autoCols.addAll(saved)
                }
                editingAuto = null
                onChanged()
                tick++
            }
        )
        return
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Настройки таблицы") },
        text = {
            Column {
                Column(
                    Modifier.heightIn(max = 440.dp).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it
                        DataDraft.name = it
                        onChanged()          // обновить заголовок и сохранить
                    },
                    label = { Text("Название таблицы") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("Колонок ввода", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (n in 1..DataDraft.MAX_COLS) {
                        if (selCols == n) Button(onClick = { }) { Text("$n", fontSize = 12.sp) }
                        else OutlinedButton(
                            onClick = { selCols = n },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) { Text("$n", fontSize = 12.sp) }
                    }
                }
                if (selCols != DataDraft.cols) {
                    Text(
                        if (DataDraft.isEmptyData())
                            "Столбцов станет $selCols — применится по кнопке «Готово»."
                        else
                            "Столбцов станет $selCols. В таблице есть данные — после «Готово» " +
                                "появится предупреждение о переносе значений в новую сетку.",
                        fontSize = 10.sp, color = Color(0xFFFFB86B)
                    )
                }

                Text("Названия столбцов", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                for (c in 0 until selCols) {
                    OutlinedTextField(
                        value = titles.getOrElse(c) { "" },
                        onValueChange = { v -> if (c < titles.size) titles[c] = v },
                        label = { Text("Столбец ${c + 1}") },
                        placeholder = { Text("Столбец ${c + 1}") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text("Формат экспорта по умолчанию", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (exportFmt == DataTables.FORMAT_CSV) Button(onClick = { }) { Text("CSV", fontSize = 12.sp) }
                    else OutlinedButton(
                        onClick = {
                            exportFmt = DataTables.FORMAT_CSV
                            Util.saveSetting(context, "data_export_format", DataTables.FORMAT_CSV)
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) { Text("CSV", fontSize = 12.sp) }
                    if (exportFmt == DataTables.FORMAT_XLSX) Button(onClick = { }) { Text("Excel", fontSize = 12.sp) }
                    else OutlinedButton(
                        onClick = {
                            exportFmt = DataTables.FORMAT_XLSX
                            Util.saveSetting(context, "data_export_format", DataTables.FORMAT_XLSX)
                        },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) { Text("Excel", fontSize = 12.sp) }
                }

                Text("Проверка дублей", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Отметьте столбцы, в которых одинаковые значения должны подсвечиваться.",
                    fontSize = 10.sp, color = MUTED
                )
                for (c in 0 until selCols) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = dupFlags.getOrElse(c) { false },
                            onCheckedChange = { v -> if (c < dupFlags.size) dupFlags[c] = v }
                        )
                        Text("Столбец ${c + 1}", fontSize = 12.sp)
                    }
                }
                if (DataDraft.autoCols.any { it.dupCheck }) {
                    Text(
                        "Дубли также проверяются в отмеченных столбцах автоподстановки.",
                        fontSize = 10.sp, color = MUTED
                    )
                }

                Text("Дополнительные столбцы из справочника", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                if (kit == null) {
                    Text("Комплект не импортирован — автоподстановка работать не будет.", fontSize = 10.sp, color = DUP)
                }
                if (DataDraft.autoCols.isEmpty()) {
                    Text("Пока нет", fontSize = 11.sp, color = MUTED)
                }
                DataDraft.autoCols.forEach { a ->
                    val _u = t
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
                        Row(
                            Modifier.fillMaxWidth().padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(a.title.ifBlank { "Авто" }, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "из столбца ${a.srcCol + 1} · поиск: ${a.searchSummary()}" +
                                        " → ${RefFields.label(a.field)}",
                                    fontSize = 10.sp, color = MUTED
                                )
                            }
                            TextButton(onClick = {
                                editingExisting = true
                                editingAuto = a
                            }) { Text("Изменить", fontSize = 10.sp) }
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        editingExisting = false
                        editingAuto = AutoColumn(
                            title = "Авто ${DataDraft.autoCols.size + 1}",
                            // по умолчанию — столбцы и режим поиска из настроек приложения
                            searchFields = Util.searchColumns(context),
                            exact = Util.isHardSearch(context),
                        )
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) { Text("+ Добавить столбец", fontSize = 11.sp) }

                Text("Шаблоны настроек", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Сохраните текущие настройки (столбцы, имена, дубли, доп. столбцы), " +
                        "чтобы выбирать их при создании новой таблицы.",
                    fontSize = 10.sp, color = MUTED
                )
                OutlinedButton(
                    onClick = { showSaveTemplate = true },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) { Text("Сохранить шаблон настроек…", fontSize = 11.sp) }
                val savedTemplates = DataTemplates.list(context)
                savedTemplates.forEach { tpl ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
                        Row(
                            Modifier.fillMaxWidth().padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(tpl.name, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text(tpl.summary(), fontSize = 10.sp, color = MUTED)
                            }
                            TextButton(onClick = {
                                DataTemplates.delete(context, tpl.id)
                                tick++
                            }) { Text("✕", fontSize = 12.sp, color = DUP) }
                        }
                    }
                }

                Text("Последовательное сканирование", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = DataDraft.sequential,
                        onCheckedChange = {
                            DataDraft.sequential = it
                            tick++
                            onChanged()
                        }
                    )
                    Text("Сканировать без выхода из камеры", fontSize = 12.sp)
                }
                OutlinedTextField(
                    value = blockInput,
                    onValueChange = { v ->
                        blockInput = v.filter { it.isDigit() }.take(4)
                        DataDraft.block = blockInput.toIntOrNull() ?: 0
                        DataDraft.save(context)
                    },
                    label = { Text("Сканирований в блоке") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "После указанного числа сканирований сканер закроется и откроется таблица для проверки. " +
                        "0 — без верификации (сканирование до остановки).",
                    fontSize = 10.sp, color = MUTED
                )
                }
                ScrollHint(scroll)
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(selCols, titles.toList(), dupFlags.toList()) }) {
                Text("Готово")
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Отмена", fontSize = 12.sp) } }
    )

    if (showSaveTemplate) {
        var tplName by remember {
            mutableStateOf("Шаблон " + (DataTemplates.list(context).size + 1))
        }
        val columnNames = (0 until selCols).map { i ->
            titles.getOrElse(i) { "" }.trim().ifBlank { "Столбец ${i + 1}" }
        }
        AlertDialog(
            onDismissRequest = { showSaveTemplate = false },
            title = { Text("Шаблон настроек") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = tplName,
                        onValueChange = { tplName = it },
                        label = { Text("Название шаблона") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "По этому названию шаблон выбирается при создании новой таблицы — " +
                            "укажите назначение, например «Приёмка оборудования».",
                        fontSize = 10.sp, color = MUTED
                    )
                    Text(
                        "Сохранятся: ${columnNames.joinToString(", ")}, флажки дублей, " +
                            "${DataDraft.autoCols.size} доп. столбц(ов), режим сканирования и блок.",
                        fontSize = 10.sp, color = MUTED
                    )
                    if (tplName.isBlank()) {
                        Text("Введите название шаблона", fontSize = 10.sp, color = DUP)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = tplName.isNotBlank(),
                    onClick = {
                        DataTemplates.save(
                            context = context,
                            name = tplName,
                            cols = selCols,
                            titles = titles.toList(),
                            dup = dupFlags.toList(),
                            autos = DataDraft.autoCols.toList(),
                            sequential = DataDraft.sequential,
                            block = DataDraft.block,
                        )
                        showSaveTemplate = false
                        tick++
                    }
                ) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { showSaveTemplate = false }) { Text("Отмена") } }
        )
    }
}

// ------------------------------------------------------------------ автостолбец

/**
 * Правило автоподстановки столбца: чем искать (столбец ввода), по каким столбцам
 * справочника и в каком порядке (жёстко/мягко) и что подставлять в таблицу.
 * Для нового правила можно выбрать сразу несколько полей — появятся отдельные столбцы.
 */
@Composable
private fun AutoColumnDialog(
    initial: AutoColumn,
    existing: Boolean,
    cols: Int,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onSave: (List<AutoColumn>) -> Unit,
) {
    var title by remember(initial.id) { mutableStateOf(initial.title) }
    var src by remember(initial.id) { mutableStateOf(initial.srcCol) }
    var searchFields by remember(initial.id) { mutableStateOf(initial.searchFields) }
    var exact by remember(initial.id) { mutableStateOf(initial.exact) }
    var fields by remember(initial.id) { mutableStateOf(listOf(initial.field)) }
    var dup by remember(initial.id) { mutableStateOf(initial.dupCheck) }
    val scroll = rememberScrollState()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing) "Столбец автоподстановки" else "Новый столбец") },
        text = {
            Column {
                Column(
                    Modifier.heightIn(max = 460.dp).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Название столбца") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // 1. откуда берём значение
                Text("1. Значение какого столбца искать", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (c in 0 until cols.coerceIn(1, DataDraft.MAX_COLS)) {
                        if (src == c) Button(onClick = { }) { Text("Столбец ${c + 1}", fontSize = 11.sp) }
                        else OutlinedButton(
                            onClick = { src = c },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) { Text("Столбец ${c + 1}", fontSize = 11.sp) }
                    }
                }

                // 2. по каким столбцам справочника и в каком порядке
                Text("2. По каким столбцам справочника и в каком порядке", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Тап включает столбец; порядок включения = порядок поиска (до 3).",
                    fontSize = 10.sp, color = MUTED
                )
                RefFields.list.forEach { (key, label) ->
                    val index = searchFields.indexOf(key)
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            searchFields = ru.kovtun.salemaker.data.SearchColumns.toggleField(searchFields, key)
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = index >= 0, onCheckedChange = null)
                        Text(label, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        if (index >= 0) Text("${index + 1}-й", fontSize = 10.sp, color = OK)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = exact, onCheckedChange = { exact = it })
                    Text("Жёсткий поиск (только полное совпадение)", fontSize = 12.sp)
                }
                Text(
                    "Мягкий — сначала точное совпадение, затем вхождение части значения, " +
                        "как в окнах поиска по справочнику.",
                    fontSize = 10.sp, color = MUTED
                )

                // 3. что подставляем в таблицу
                Text("3. Что подставить в таблицу", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                if (existing) {
                    RefFields.list.forEach { (key, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { fields = listOf(key) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = fields.firstOrNull() == key, onClick = { fields = listOf(key) })
                            Text(label, fontSize = 12.sp)
                        }
                    }
                } else {
                    Text(
                        "Отметьте поля справочника — для каждого появится свой столбец.",
                        fontSize = 10.sp, color = MUTED
                    )
                    RefFields.list.forEach { (key, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                fields = if (key in fields) fields - key else fields + key
                            },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = key in fields, onCheckedChange = null)
                            Text(label, fontSize = 12.sp)
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = dup, onCheckedChange = { dup = it })
                    Text("Проверять дублирование значений", fontSize = 12.sp)
                }
                }
                ScrollHint(scroll)
            }
        },
        confirmButton = {
            TextButton(
                enabled = searchFields.isNotEmpty() && fields.isNotEmpty(),
                onClick = {
                    val base = title.trim()
                    val srcCol = src.coerceIn(0, cols.coerceIn(1, DataDraft.MAX_COLS) - 1)
                    val list = fields.map { f ->
                        AutoColumn(
                            id = if (existing) initial.id else java.util.UUID.randomUUID().toString(),
                            title = if (fields.size == 1) base.ifBlank { RefFields.label(f) }
                            else RefFields.label(f),
                            srcCol = srcCol,
                            searchFields = searchFields,
                            exact = exact,
                            field = f,
                            dupCheck = dup,
                        )
                    }
                    onSave(list)
                }
            ) { Text(if (existing) "Сохранить" else "Добавить") }
        },
        dismissButton = {
            Row {
                if (existing) {
                    TextButton(onClick = onDelete) { Text("Удалить", color = DUP, fontSize = 12.sp) }
                }
                TextButton(onClick = onDismiss) { Text("Отмена", fontSize = 12.sp) }
            }
        }
    )
}
// ------------------------------------------------------------------ ячейки

@Composable
private fun NumCell(
    number: String = "",
    active: Boolean = false,
    header: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    var mod = Modifier.width(NUM_W).height(ROW_H)
    if (onClick != null) mod = mod.clickable { onClick() }
    Box(mod, contentAlignment = Alignment.Center) {
        Text(
            if (header) "№" else number,
            fontSize = 11.sp,
            fontWeight = if (active || header) FontWeight.Bold else FontWeight.Normal,
            color = if (active) OK else MUTED
        )
    }
}

@Composable
private fun HeaderCell(text: String, width: androidx.compose.ui.unit.Dp, dupMark: Boolean) {
    Box(
        Modifier.width(width).height(ROW_H).padding(end = 3.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text + if (dupMark) " •" else "",
            fontSize = 10.sp,
            color = if (dupMark) Color(0xFFFFB86B) else MUTED,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DraftCell(
    value: String,
    dup: Boolean,
    active: Boolean,
    onFocus: () -> Unit,
    onDoubleTap: () -> Unit,
    onValue: (String) -> Unit,
    onDone: () -> Unit,
) {
    Box(
        Modifier
            .width(CELL_W)
            .height(ROW_H)
            .padding(end = 3.dp)
            .background(if (active) Color(0xFF1C2C3E) else Color(0xFF16202E), RoundedCornerShape(8.dp))
            .border(
                if (active) 2.dp else 1.dp,
                when {
                    dup -> DUP
                    active -> OK
                    else -> Color(0xFF3C5170)
                },
                RoundedCornerShape(8.dp)
            )
            .onDoubleTapOnly(onDoubleTap)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValue,
            singleLine = true,
            textStyle = TextStyle(color = INK, fontSize = 12.sp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { if (it.isFocused) onFocus() }
        )
        if (value.isBlank()) {
            Text("—", fontSize = 12.sp, color = if (active) Color(0xFF7CFFC4) else Color(0xFF5C6B7F))
        }
    }
}

/**
 * Двойной тап, который не мешает полю ввода: событие наблюдается в первой фазе
 * и не поглощается, поэтому курсор и клавиатура работают как обычно.
 */
private fun Modifier.onDoubleTapOnly(onDoubleTap: () -> Unit): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        var lastPress = 0L
        while (true) {
            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Press) {
                val now = System.currentTimeMillis()
                if (now - lastPress in 1..400) {
                    lastPress = 0L
                    onDoubleTap()
                } else {
                    lastPress = now
                }
            }
        }
    }
}

@Composable
private fun ValueCell(
    text: String,
    width: androidx.compose.ui.unit.Dp,
    dup: Boolean,
    muted: Boolean,
    onClick: (() -> Unit)?,
) {
    var mod = Modifier
        .width(width)
        .height(ROW_H)
        .padding(end = 3.dp)
        .background(if (dup) Color(0xFF3A1520) else Color(0xFF121A26), RoundedCornerShape(8.dp))
        .border(1.dp, if (dup) DUP else if (text.isBlank()) LINE else Color(0xFF2E7D5B), RoundedCornerShape(8.dp))
        .padding(horizontal = 7.dp, vertical = 4.dp)
    if (onClick != null) mod = mod.clickable { onClick() }
    Box(mod, contentAlignment = Alignment.CenterStart) {
        Text(
            text.ifBlank { "—" },
            fontSize = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = when {
                text.isBlank() -> Color(0xFF5C6B7F)
                dup -> DUP
                muted -> Color(0xFF9FD8C0)
                else -> INK
            }
        )
    }
}


// ------------------------------------------------------------------ индикаторы прокрутки

/** Вертикальный индикатор: показывает, что в таблице есть строки за пределами экрана. */
@Composable
private fun VerticalTableBar(state: LazyListState, modifier: Modifier = Modifier) {
    val info = state.layoutInfo
    val total = info.totalItemsCount
    val visible = info.visibleItemsInfo.size
    if (total <= visible || visible == 0) return
    val first = info.visibleItemsInfo.first().index
    BoxWithConstraints(modifier.width(5.dp)) {
        val h = maxHeight
        val thumbH = (h * (visible.toFloat() / total.toFloat()))
            .coerceAtLeast(32.dp)
            .coerceAtMost(h)
        val travel = h - thumbH
        val progress = (first.toFloat() / (total - visible).coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
        Box(Modifier.fillMaxSize().background(Color(0x14FFFFFF), RoundedCornerShape(3.dp)))
        Box(
            Modifier
                .fillMaxWidth()
                .height(thumbH)
                .offset(y = travel * progress)
                .background(Color(0x88FFC46B), RoundedCornerShape(3.dp))
        )
    }
}

/** Горизонтальный индикатор: показывает, что часть столбцов не влезает по ширине. */
@Composable
private fun HorizontalTableBar(state: ScrollState, modifier: Modifier = Modifier) {
    if (state.maxValue <= 0) return
    BoxWithConstraints(modifier.fillMaxWidth().height(5.dp)) {
        val w = maxWidth
        val thumbW = (w * 0.35f).coerceAtLeast(40.dp).coerceAtMost(w)
        val travel = w - thumbW
        val progress = (state.value.toFloat() / state.maxValue.toFloat()).coerceIn(0f, 1f)
        Box(Modifier.fillMaxSize().background(Color(0x14FFFFFF), RoundedCornerShape(3.dp)))
        Box(
            Modifier
                .height(5.dp)
                .width(thumbW)
                .offset(x = travel * progress)
                .background(Color(0x88FFC46B), RoundedCornerShape(3.dp))
        )
    }
}

/** Подсказка «есть ещё содержимое» для прокручиваемых диалогов. */
@Composable
private fun ScrollHint(state: ScrollState, modifier: Modifier = Modifier) {
    if (state.maxValue <= 0) return
    Text(
        "↕ прокрутите, чтобы увидеть остальное",
        fontSize = 10.sp,
        color = Color(0xFFB9C9DC),
        modifier = modifier.fillMaxWidth().padding(top = 4.dp)
    )
}
