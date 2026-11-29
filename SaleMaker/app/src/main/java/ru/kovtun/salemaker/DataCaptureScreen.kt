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
import androidx.compose.runtime.LaunchedEffect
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
import ru.kovtun.salemaker.data.AutoField
import ru.kovtun.salemaker.data.AutoFill
import ru.kovtun.salemaker.data.AutoFillSource
import ru.kovtun.salemaker.data.DataLists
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
private data class AutoReview(
    val row: Int,
    val col: Int,
    val value: String,
    val rows: List<Map<String, String>>,
)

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
    /** Продолжить после принятого значения: перенести строку в таблицу и вернуться в сканер. */
    onContinueScan: (row: Int, col: Int) -> Unit = { _, _ -> },
    onOpenList: (String) -> Unit = {},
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
    var pendingGroup by remember { mutableStateOf<List<Boolean>>(emptyList()) }
    // автозаполнение, настроенное в диалоге: применяется по «Готово» вместе с числом столбцов
    var pendingAuto by remember { mutableStateOf<AutoFill?>(null) }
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

    /** Применяет имена столбцов и флажки (дубли, группа) из диалога настроек. */
    fun applyTitlesAndDup(titles: List<String>, dup: List<Boolean>, group: List<Boolean> = emptyList()) {
        DataDraft.ensure()
        for (c in 0 until DataDraft.cols) {
            DataDraft.colTitles[c] = titles.getOrElse(c) { "" }
            DataDraft.inputDup[c] = dup.getOrElse(c) { false }
            DataDraft.groupFlags[c] = group.getOrElse(c) { false }
        }
    }

    /**
     * «Готово» в настройках: число столбцов, имена, флажки и автозаполнение.
     * Автозаполнение ставится ДО `ensure()`, чтобы выбранный столбец-источник не сбросился
     * на первый из-за ещё старого числа столбцов.
     */
    fun applySettings(
        cols: Int,
        titles: List<String>,
        dup: List<Boolean>,
        group: List<Boolean>,
        auto: AutoFill?,
    ) {
        fun commit() {
            if (auto != null) DataDraft.autofill = auto
            applyTitlesAndDup(titles, dup, group)
            resolver.clear()
            persist()
        }
        if (cols != DataDraft.cols) {
            if (DataDraft.isEmptyData()) {
                DataDraft.changeCols(cols)
                commit()
            } else {
                // данные есть — сначала спрашиваем подтверждение о переносе
                pendingTitles = titles
                pendingDup = dup
                pendingGroup = group
                pendingAuto = auto
                pendingCols = cols
            }
        } else {
            commit()
        }
    }

    val t = tick
    DataDraft.ensure()

    // дубли считаются только для столбцов с включённым флажком «Проверка дублей»
    val dupInput = remember(t) {
        (0 until DataDraft.cols).map { c ->
            DataDraft.duplicatesChecked(c)
        }
    }
    // одно правило автозаполнения на таблицу: значения его столбцов и проверка дублей
    val fill = DataDraft.autofill
    val dupAuto = remember(t, fill) {
        fill.fields.map { field ->
            if (!field.dupCheck) emptySet<String>()
            else DataDraft.duplicatesOf(
                DataDraft.rows.map { r -> resolver.value(context, fill, field, r.getOrElse(fill.srcCol) { "" }) }
            )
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
                            HeaderCell(
                                DataDraft.colTitle(c) + if (DataDraft.isGroup(c)) " ·г" else "",
                                CELL_W,
                                dupMark = DataDraft.inputDup.getOrElse(c) { false }
                            )
                        }
                        fill.fields.forEach { field ->
                            HeaderCell(field.title, AUTO_W, dupMark = field.dupCheck)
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
                            val group = DataDraft.isGroup(c)
                            val v = DataDraft.draft.getOrElse(c) { "" }
                            val isDup = dupInput.getOrNull(c)?.contains(v.trim().uppercase()) == true
                            DraftCell(
                                value = v,
                                dup = isDup,
                                active = c == activeCol,
                                // у столбца «группа» показываем, что подставится из предыдущей строки
                                placeholder = if (group && v.isBlank()) DataDraft.lastGroupValue(c) else "",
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
                        fill.fields.forEachIndexed { index, field ->
                            val src = DataDraft.draft.getOrElse(fill.srcCol) { "" }
                            val v = resolver.value(context, fill, field, src)
                            val isDup = dupAuto.getOrNull(index)?.contains(v.trim().uppercase()) == true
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
                        fill.fields.forEachIndexed { index, field ->
                            val v = resolver.value(context, fill, field, row.getOrElse(fill.srcCol) { "" })
                            val isDup = dupAuto.getOrNull(index)?.contains(v.trim().uppercase()) == true
                            ValueCell(v, AUTO_W, dup = isDup, muted = true, onClick = null)
                        }
                        // удаление строки — через меню по тапу на номере строки (без отдельного крестика)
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
        val autoFill = DataDraft.autofill
        val autoApplies = autoFill.enabled && autoFill.srcCol == col
        var searchDone by remember(cell.rowIndex, col) { mutableStateOf(false) }
        var found by remember(cell.rowIndex, col) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
        // для столбца-источника автозаполнения берём режим и столбцы поиска из правила:
        // иначе окно искало по другим столбцам и не находило то, что находит сканирование
        var searchMode by remember(cell.rowIndex, col) {
            mutableStateOf(
                if (autoApplies) (if (autoFill.exact) Util.SEARCH_HARD else Util.SEARCH_SOFT)
                else Util.searchMode(context)
            )
        }
        // столбцы поиска — те же, что в настройках приложения; для автозаполнения — из правила
        var activeCols by remember(cell.rowIndex, col) {
            mutableStateOf(if (autoApplies) autoFill.searchColumns else Util.activeSearchColumns(context))
        }
        // найденные записи: если их несколько — пользователь выбирает нужную
        var foundRows by remember(cell.rowIndex, col) {
            mutableStateOf<List<Map<String, String>>>(emptyList())
        }
        var pickedRow by remember(cell.rowIndex, col) { mutableStateOf<Map<String, String>?>(null) }

        // правило поиска с учётом флажков диалога: «Жёсткий» и выбранные столбцы
        // действуют и для автозаполнения (иначе переключатель ни на что не влиял)
        fun effectiveFill(): AutoFill =
            autoFill.withSearch(searchMode == Util.SEARCH_HARD, activeCols)

        fun preview(value: String): List<Pair<String, String>> {
            val v = value.trim()
            if (v.isEmpty() || kit == null) return emptyList()
            if (autoApplies) {
                val fill = effectiveFill()
                val row = runCatching { resolver.matches(context, fill, v) }
                    .getOrDefault(emptyList()).firstOrNull() ?: return emptyList()
                return autoFill.fields.map { f -> f.title to row[f.key].orEmpty() }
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

        // полное значение из найденной записи по столбцам поиска: выбранную строку
        // подставляем в поле целиком, а не оставляем введённый фрагмент
        fun fullMatchValue(row: Map<String, String>, typed: String): String {
            val cols = if (autoApplies) effectiveFill().searchColumns else activeCols
            val v = typed.trim()
            val candidates = cols.mapNotNull { key -> row[key]?.takeIf { it.isNotBlank() } }
            val byText = candidates.firstOrNull { it.equals(v, ignoreCase = true) }
                ?: candidates.firstOrNull { it.contains(v, ignoreCase = true) }
            return byText ?: candidates.firstOrNull()
                ?: row.values.firstOrNull { it.isNotBlank() }.orEmpty()
        }

        fun chooseRow(row: Map<String, String>) {
            val full = fullMatchValue(row, editText)
            if (full.isNotBlank()) editText = full
            resolver.pick(row, editText.trim())
            pickedRow = row
            found = preview(editText)
            tick++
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
                            onToggle = { key ->
                                activeCols = Util.toggleSearchColumn(context, key)
                                // для столбца автозаполнения те же столбцы поиска пишем в правило
                                if (autoApplies && activeCols.isNotEmpty()) {
                                    DataDraft.autofill.searchColumns = activeCols
                                    DataDraft.save(context)
                                }
                                searchDone = false
                                found = emptyList()
                                foundRows = emptyList()
                                pickedRow = null
                            }
                        )
                        SearchModeCheckbox(searchMode, onMode = { mode ->
                            searchMode = mode
                            Util.setSearchMode(context, mode)
                            if (autoApplies) {
                                DataDraft.autofill.exact = mode == Util.SEARCH_HARD
                                DataDraft.save(context)
                            }
                            // новый режим — прежние результаты недействительны
                            searchDone = false
                            found = emptyList()
                            foundRows = emptyList()
                            pickedRow = null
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
                                val rows = if (autoApplies) {
                                    resolver.matches(context, effectiveFill(), editText).also { list ->
                                        // единственное совпадение применяем сразу
                                        if (list.size == 1) resolver.pick(list.first(), editText.trim())
                                    }
                                } else emptyList()
                                foundRows = rows
                                pickedRow = null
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
                            // неоднозначно: показываем записи, выбор применяется ко всем столбцам правила
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (pickedRow == null) "Найдено ${foundRows.size} записей — выберите нужную:"
                                    else "Выбрана запись — значения подставлены",
                                    fontSize = 11.sp, color = OK, modifier = Modifier.weight(1f)
                                )
                            }
                            if (pickedRow != null) {
                                found.filter { it.second.isNotBlank() }.forEach { (label, value) ->
                                    Text("$label: $value", fontSize = 11.sp, color = Color(0xFF9FD8C0))
                                }
                            }
                            LazyColumn(Modifier.height(190.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                items(foundRows) { row ->
                                    val chosen = pickedRow == row
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (chosen) Color(0xFF16334A) else Color(0xFF121A26)
                                        ),
                                        border = if (chosen) androidx.compose.foundation.BorderStroke(1.dp, OK) else null,
                                        modifier = Modifier.fillMaxWidth().clickable { chooseRow(row) }
                                    ) {
                                        Column(Modifier.padding(8.dp)) {
                                            val head = autoFill.searchColumns.firstOrNull()?.let { row[it] }
                                                .orEmpty().ifBlank { row.values.firstOrNull().orEmpty() }
                                            Text(head, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            val tail = listOfNotNull(
                                                row["name"]?.takeIf { it.isNotBlank() },
                                                row["type"]?.takeIf { it.isNotBlank() },
                                            ).joinToString(" · ")
                                            if (tail.isNotBlank()) {
                                                Text(
                                                    tail, fontSize = 10.sp, color = MUTED, maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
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
                    } else if (autoApplies) {
                        Text(
                            "«Поиск» — проверить значение и заполнить столбцы: " +
                                autoFill.fields.joinToString { it.title },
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
            onDone = { cols, titles, dup, group, auto ->
                showSettings = false
                applySettings(cols, titles, dup, group, auto)
            },
            onCancel = { showSettings = false },
            onChanged = { resolver.clear(); persist() }
        )
    }

    // ------------------------------------------------------------- просмотр найденных данных

    // значение из сканера, для которого нашлись данные автозаполнения
    var autoReview by remember { mutableStateOf<AutoReview?>(null) }
    LaunchedEffect(DataDraft.pendingScanCell) {
        val pending = DataDraft.pendingScanCell ?: return@LaunchedEffect
        DataDraft.pendingScanCell = null
        val row = pending.first
        val col = pending.second
        val value = pending.third
        val fill = DataDraft.autofill
        val found = if (fill.enabled) {
            runCatching { resolver.matches(context, fill, value) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        if (found.isEmpty()) {
            // подставлять нечего — значение остаётся в ячейке, сканирование продолжается
            onContinueScan(row, col)
            return@LaunchedEffect
        }
        if (!fill.needsReview(found.size)) {
            // одна запись и просмотр выключен — подставляем сразу и продолжаем сканирование
            resolver.pick(found.first(), value)
            persist()
            onContinueScan(row, col)
            return@LaunchedEffect
        }
        autoReview = AutoReview(row = row, col = col, value = value, rows = found)
    }

    autoReview?.let { review ->
        val fill = DataDraft.autofill
        var chosen by remember(review) { mutableStateOf(review.rows.firstOrNull()) }
        AlertDialog(
            onDismissRequest = { },
            title = {
                Text(
                    if (review.rows.size > 1) "Найдено записей: ${review.rows.size}"
                    else "Найдены данные",
                    fontSize = 15.sp
                )
            },
            text = {
                Column(
                    Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "Значение «${review.value}» — выберите запись для подстановки.",
                        fontSize = 11.sp, color = MUTED
                    )
                    review.rows.forEach { row ->
                        val active = chosen == row
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (active) Color(0xFF143A2B) else Color(0xFF121A26)
                            )
                        ) {
                            Row(
                                Modifier.fillMaxWidth().clickable { chosen = row }.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = active, onClick = { chosen = row })
                                Column(Modifier.weight(1f)) {
                                    fill.fields.forEach { field ->
                                        val v = row[field.key].orEmpty()
                                        if (v.isNotBlank()) {
                                            Text(
                                                "${field.title}: $v",
                                                fontSize = 12.sp,
                                                color = if (active) OK else Color.Unspecified
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    chosen?.let { resolver.pick(it, review.value) }
                    autoReview = null
                    persist()
                    // как обычная приёмка: строка уходит в таблицу, сканер открывается на новой
                    onContinueScan(review.row, review.col)
                }) { Text("Подставить") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        // повторить ввод: очищаем ячейку и снова открываем сканер на неё
                        DataDraft.setCell(review.row, review.col, "")
                        resolver.clear()
                        autoReview = null
                        persist()
                        onScanCell(review.row, review.col, DataDraft.sequential)
                    }) { Text("Повторить ввод", fontSize = 12.sp) }
                    TextButton(onClick = {
                        resolver.clear()
                        autoReview = null
                        persist()
                        onContinueScan(review.row, review.col)
                    }) { Text("Без подстановки", fontSize = 12.sp) }
                }
            }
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
                        "В папку пишется <Имя>.csv (данные); <Имя>.json с настройками столбцов " +
                            "хранится только внутри приложения.",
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
        val drafts = saved.filter { it.kind != DataTables.KIND_LIST }
        val lists = saved.filter { it.kind == DataTables.KIND_LIST }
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
                        if (drafts.isNotEmpty()) {
                            Text("Таблицы сбора данных", fontSize = 11.sp, color = MUTED)
                        }
                        drafts.forEach { e ->
                            TableEntryCard(
                                entry = e,
                                context = context,
                                onOpen = {
                                    if (DataTables.open(context, e.id)) {
                                        resolver.clear()
                                        DataDraft.save(context)
                                        message = "Открыта таблица «${e.name}» — можно дополнять"
                                    } else {
                                        message = "Не удалось открыть таблицу"
                                    }
                                    showOpen = false
                                    tick++
                                },
                                onDelete = { tick++ },
                            )
                        }
                        if (lists.isNotEmpty()) {
                            Text(
                                "Загруженные списки (из пакетов АПК)",
                                fontSize = 11.sp, color = MUTED
                            )
                        }
                        lists.forEach { e ->
                            TableEntryCard(
                                entry = e,
                                context = context,
                                openLabel = "Открыть список",
                                onOpen = {
                                    showOpen = false
                                    onOpenList(e.id)
                                },
                                onDelete = { tick++ },
                            )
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
                pendingAuto = null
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
                    pendingAuto?.let { DataDraft.autofill = it }
                    applyTitlesAndDup(pendingTitles, pendingDup, pendingGroup)
                    pendingCols = null
                    pendingTitles = emptyList()
                    pendingDup = emptyList()
                    pendingAuto = null
                    resolver.clear()
                    persist()
                }) { Text("Перенести") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingCols = null
                    pendingTitles = emptyList()
                    pendingDup = emptyList()
                    pendingAuto = null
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
                    // файл сначала сохраняется в рабочий каталог, затем передаётся
                    val folderNameNow = DataTables.folderLabel(context)
                    val saved = if (folderNameNow.isNotBlank()) {
                        runCatching {
                            DataTables.exportToFolder(
                                context, resolver, format,
                                Util.settings(context)["work_dir_uri"].orEmpty().ifBlank { null }
                            )
                        }.getOrDefault(false)
                    } else {
                        false
                    }
                    val ok = runCatching {
                        DataTables.exportAndShare(context, resolver, format)
                        true
                    }.getOrDefault(false)
                    message = when {
                        !ok -> "Не удалось подготовить файл"
                        saved -> "Файл сохранён в папку: $folderNameNow и передан"
                        folderNameNow.isBlank() -> "Файл передан (рабочий каталог не выбран)"
                        else -> "Файл передан, но в каталог записать не удалось"
                    }
                    showExport = false
                }) { Text("Поделиться") }
            },
            dismissButton = { TextButton(onClick = { showExport = false }) { Text("Отмена") } }
        )
    }
}

private fun infoLine(): String {
    val dup = (0 until DataDraft.cols).count { DataDraft.inputDup.getOrElse(it) { false } } +
        DataDraft.autofill.fields.count { it.dupCheck }
    val block = if (DataDraft.block > 0) "блок ${DataDraft.block}" else "без верификации"
    return "Столбцов: ${DataDraft.cols} · строк: ${DataDraft.rows.size} · " +
        "дубли: ${if (dup > 0) "вкл ($dup)" else "выкл"} · сканирование: " +
        (if (DataDraft.sequential) "последовательное, $block" else "по ячейке")
}

// ------------------------------------------------------------------ настройки

@Composable
private fun SettingsDialog(
    kit: KitInfo?,
    onDone: (Int, List<String>, List<Boolean>, List<Boolean>, AutoFill?) -> Unit,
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
    // признак «группа»: значение переносится из предыдущей строки, сканирование столбец пропускает
    val groupFlags = remember {
        mutableStateListOf<Boolean>().apply {
            DataDraft.ensure()
            for (i in 0 until DataDraft.MAX_COLS) add(DataDraft.groupFlags.getOrElse(i) { false })
        }
    }
    // автозаполнение, настроенное в этом же окне: применяется при «Готово»
    var editedAuto by remember { mutableStateOf<AutoFill?>(null) }
    var showSaveTemplate by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    val t = tick
    val scroll = rememberScrollState()

    // настройка автозаполнения показывается внутри этого же окна,
    // чтобы после сохранения вернуться в настройки, а не в основное окно
    var editingAuto by remember { mutableStateOf(false) }
    if (editingAuto) {
        AutoFillDialog(
            initial = editedAuto ?: DataDraft.autofill,
            cols = selCols,
            onDismiss = { editingAuto = false },
            onSave = { saved ->
                // сохраняем в отложенное состояние: применится по «Готово» вместе с числом столбцов,
                // иначе выбранный столбец-источник сбрасывался на первый
                editedAuto = saved
                editingAuto = false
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
                val currentFill = editedAuto ?: DataDraft.autofill
                if (currentFill.fields.any { it.dupCheck }) {
                    Text(
                        "Дубли также проверяются в отмеченных столбцах автозаполнения.",
                        fontSize = 10.sp, color = MUTED
                    )
                }

                Text("Столбцы-группы", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Если в конце строки такой столбец пуст, в него переносится значение из предыдущей " +
                        "заполненной строки. Сканирование и ввод этот столбец пропускают — " +
                        "значение можно ввести только вручную (тап по ячейке).",
                    fontSize = 10.sp, color = MUTED
                )
                for (c in 0 until selCols) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = groupFlags.getOrElse(c) { false },
                            onCheckedChange = { v -> if (c < groupFlags.size) groupFlags[c] = v }
                        )
                        Text("Столбец ${c + 1}", fontSize = 12.sp)
                    }
                }

                Text("Автозаполнение", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Одно правило на таблицу: источник данных, по каким столбцам искать " +
                        "и какие колонки подставить.",
                    fontSize = 10.sp, color = MUTED
                )
                if (!currentFill.isTableSource() && kit == null) {
                    Text("Комплект не импортирован — справочник недоступен.", fontSize = 10.sp, color = DUP)
                }
                if (!currentFill.enabled) {
                    Text("Не настроено", fontSize = 11.sp, color = MUTED)
                } else {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
                        Column(Modifier.fillMaxWidth().padding(8.dp)) {
                            Text(currentFill.title, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "источник: ${currentFill.sourceLabel()}" +
                                    " · из столбца ${currentFill.srcCol + 1}" +
                                    " · режим: ${if (currentFill.exact) "жёсткий" else "мягкий"}",
                                fontSize = 10.sp, color = MUTED
                            )
                            Text(
                                "столбцы: " + currentFill.fields.joinToString { it.title },
                                fontSize = 10.sp, color = Color(0xFF9FD8C0)
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = { editingAuto = true },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) { Text(if (currentFill.enabled) "Изменить автозаполнение" else "+ Настроить автозаполнение", fontSize = 11.sp) }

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
            TextButton(onClick = {
                onDone(selCols, titles.toList(), dupFlags.toList(), groupFlags.toList(), editedAuto)
            }) {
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
                            "${DataDraft.autofill.fields.size} столбц(ов) автозаполнения, режим сканирования и блок.",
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
                            group = groupFlags.toList(),
                            autofill = editedAuto ?: DataDraft.autofill,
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

// ------------------------------------------------------------------ автозаполнение

/**
 * Настройка автозаполнения таблицы: одно правило на таблицу.
 *
 * Название и ведущий префикс → где искать (справочник АПК либо файл Excel/CSV:
 * лист, строка названий колонок) → по каким колонкам и в каком порядке искать
 * (жёсткий/мягкий режим) → какие колонки подставить (название = префикс + колонка,
 * дубли проверяются по каждому столбцу отдельно).
 */
@Composable
private fun AutoFillDialog(
    initial: AutoFill,
    cols: Int,
    onDismiss: () -> Unit,
    onSave: (AutoFill) -> Unit,
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(initial.title) }
    var prefix by remember { mutableStateOf(initial.prefix) }
    var src by remember { mutableStateOf(initial.srcCol) }
    var source by remember { mutableStateOf(initial.source) }
    var uri by remember { mutableStateOf(initial.uri) }
    var fileName by remember { mutableStateOf(initial.fileName) }
    var sheet by remember { mutableStateOf(initial.sheet) }
    var headerRow by remember { mutableStateOf(initial.headerRow.toString()) }
    var searchColumns by remember { mutableStateOf(initial.searchColumns) }
    var exact by remember { mutableStateOf(initial.exact) }
    // показывать найденные значения для просмотра (иначе подставляются сразу)
    var review by remember { mutableStateOf(initial.review) }
    var fields by remember { mutableStateOf(initial.fields) }
    var loaded by remember { mutableStateOf<AutoFillSource.Table?>(null) }
    var sheets by remember { mutableStateOf<List<String>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var dropped by remember { mutableStateOf(0) }
    val scroll = rememberScrollState()

    val headerNum = headerRow.toIntOrNull()?.coerceAtLeast(1) ?: 1

    // читаем выбранный файл, чтобы показать реальные колонки и листы
    LaunchedEffect(source, uri, sheet, headerNum) {
        if (source == AutoFill.SOURCE_TABLE && uri.isNotBlank()) {
            // файл мог измениться — при настройке читаем заново
            AutoFillSource.clearCache()
            val probe = AutoFill(
                source = source, uri = uri, fileName = fileName,
                sheet = sheet, headerRow = headerNum,
            )
            loaded = AutoFillSource.load(context, probe)
            error = if (loaded == null) "Не удалось прочитать файл" else null
            sheets = if (fileName.lowercase().endsWith(".xlsx")) AutoFillSource.sheetNames(context, uri)
            else emptyList()
        } else {
            loaded = null
            sheets = emptyList()
            error = null
        }
    }

    val columns = if (source == AutoFill.SOURCE_TABLE) loaded?.headers.orEmpty()
    else RefFields.list.map { it.first }

    // источник или его колонки изменились — убираем неактуальные столбцы из правила:
    // их больше нет в выбранной таблице/справочнике, подставлять их некуда
    LaunchedEffect(columns) {
        val cleaned = AutoFill.clean(searchColumns, fields, columns)
        if (cleaned.searchColumns != searchColumns) searchColumns = cleaned.searchColumns
        if (cleaned.dropped > 0) {
            fields = cleaned.fields
            dropped += cleaned.dropped
        }
    }
    val labelOf: (String) -> String = { key ->
        if (source == AutoFill.SOURCE_TABLE) key else RefFields.label(key)
    }

    val filePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { picked ->
        if (picked != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    picked, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            uri = picked.toString()
            fileName = documentName(context, picked)
            sheet = ""
            searchColumns = emptyList()
            fields = emptyList()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Автозаполнение таблицы") },
        text = {
            Column {
                Column(
                    Modifier.heightIn(max = 470.dp).verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Название автозаполнения") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = prefix,
                    onValueChange = { prefix = it },
                    label = { Text("Ведущий префикс (необязательно)") },
                    placeholder = { Text("например «Прайс: »") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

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

                Text("2. Где искать", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = source == AutoFill.SOURCE_REFERENCE,
                        onClick = { source = AutoFill.SOURCE_REFERENCE }
                    )
                    Text("Справочник АПК", fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = source == AutoFill.SOURCE_TABLE,
                        onClick = { source = AutoFill.SOURCE_TABLE }
                    )
                    Text("Таблица Excel / CSV", fontSize = 12.sp)
                }
                // загруженные списки из пакетов АПК: тот же табличный источник, но файл уже в приложении
                val savedLists = remember { DataLists.lists(context) }
                if (source == AutoFill.SOURCE_TABLE && savedLists.isNotEmpty()) {
                    Text("Загруженные списки", fontSize = 11.sp, color = MUTED)
                    savedLists.take(5).forEach { entry ->
                        val listFileName = entry.name + ".csv"
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                uri = android.net.Uri.fromFile(DataTables.csvFile(context, entry.id)).toString()
                                fileName = listFileName
                                sheet = ""
                                searchColumns = emptyList()
                                fields = emptyList()
                            },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = fileName == listFileName,
                                onClick = {
                                    uri = android.net.Uri.fromFile(DataTables.csvFile(context, entry.id)).toString()
                                    fileName = listFileName
                                    sheet = ""
                                    searchColumns = emptyList()
                                    fields = emptyList()
                                }
                            )
                            Text(
                                "${entry.name} (" + Util.pluralRows(entry.rows) + ")",
                                fontSize = 11.sp
                            )
                        }
                    }
                }
                if (source == AutoFill.SOURCE_TABLE) {
                    OutlinedButton(
                        onClick = {
                            filePicker.launch(
                                arrayOf(
                                    "text/csv", "text/comma-separated-values",
                                    "application/vnd.ms-excel",
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    "*/*",
                                )
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) { Text(if (fileName.isBlank()) "Выбрать файл…" else "Сменить файл…", fontSize = 11.sp) }
                    if (fileName.isNotBlank()) Text(fileName, fontSize = 11.sp, color = OK)
                    if (sheets.isNotEmpty()) {
                        Text("Лист", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            sheets.forEach { name ->
                                SearchChip(selected = sheet == name, text = name) { sheet = name }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = headerRow,
                        onValueChange = { headerRow = it.filter { ch -> ch.isDigit() }.take(4) },
                        label = { Text("Строка с названиями колонок") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    when {
                        error != null -> Text(error!!, fontSize = 10.sp, color = DUP)
                        loaded != null -> Text(
                            "колонок: ${loaded!!.headers.size} · записей: ${loaded!!.rows.size}",
                            fontSize = 10.sp, color = OK
                        )
                        else -> Text("Файл не выбран", fontSize = 10.sp, color = MUTED)
                    }
                }

                Text("3. По каким столбцам и в каком порядке искать", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Тап включает столбец; порядок включения = порядок поиска (до 5).",
                    fontSize = 10.sp, color = MUTED
                )
                columns.forEach { key ->
                    val index = searchColumns.indexOf(key)
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            searchColumns = AutoFill.toggleSearch(searchColumns, key)
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = index >= 0, onCheckedChange = null)
                        Text(labelOf(key), fontSize = 12.sp, modifier = Modifier.weight(1f))
                        if (index >= 0) Text("${index + 1}-й", fontSize = 10.sp, color = OK)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = exact, onCheckedChange = { exact = it })
                    Text("Жёсткий поиск (только полное совпадение)", fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = review, onCheckedChange = { review = it })
                    Text(
                        "Показывать найденные значения для просмотра " +
                            "(несколько совпадений — всегда)",
                        fontSize = 12.sp
                    )
                }

                if (dropped > 0) {
                    Text(
                        "Удалены неактуальные столбцы: $dropped — их нет в выбранном источнике.",
                        fontSize = 10.sp, color = Color(0xFFFFB86B)
                    )
                }
                Text("4. Что подставить в таблицу", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Название столбца = префикс + название колонки источника. " +
                        "Дубли проверяются по каждому столбцу отдельно.",
                    fontSize = 10.sp, color = MUTED
                )
                columns.forEach { key ->
                    val field = fields.firstOrNull { it.key == key }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = field != null,
                            onCheckedChange = { on ->
                                fields = if (on) fields + AutoField(key, prefix + labelOf(key))
                                else fields.filter { it.key != key }
                            }
                        )
                        Column(Modifier.weight(1f)) {
                            Text(prefix + labelOf(key), fontSize = 12.sp)
                            if (field != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = field.dupCheck,
                                        onCheckedChange = { on ->
                                            fields = fields.map {
                                                if (it.key == key) it.copy(dupCheck = on) else it
                                            }
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text("проверять дубли", fontSize = 10.sp, color = MUTED)
                                }
                            }
                        }
                    }
                }
                if (columns.isEmpty()) {
                    Text("Сначала выберите файл — колонки появятся здесь", fontSize = 10.sp, color = MUTED)
                }
                }
                ScrollHint(scroll)
            }
        },
        confirmButton = {
            TextButton(
                enabled = fields.isNotEmpty() && searchColumns.isNotEmpty(),
                onClick = {
                    onSave(
                        AutoFill(
                            title = title.trim().ifBlank { "Автозаполнение" },
                            prefix = prefix,
                            srcCol = src.coerceIn(0, cols.coerceIn(1, DataDraft.MAX_COLS) - 1),
                            source = source,
                            uri = uri,
                            fileName = fileName,
                            sheet = sheet,
                            headerRow = headerNum,
                            // порядок колонок сохраняем как включённый, затем названия столбцов
                            searchColumns = searchColumns,
                            exact = exact,
                            review = review,
                            fields = fields.map { it.copy(title = prefix + labelOf(it.key)) },
                        )
                    )
                }
            ) { Text("Сохранить") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    onSave(AutoFill())
                }) { Text("Сбросить", color = DUP, fontSize = 12.sp) }
                TextButton(onClick = onDismiss) { Text("Отмена", fontSize = 12.sp) }
            }
        }
    )
}

/** Карточка сохранённой таблицы в списке «Открыть на дополнение». */
@Composable
private fun TableEntryCard(
    entry: DataTables.Entry,
    context: android.content.Context,
    openLabel: String = "Открыть",
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    // удаление таблицы — только после подтверждения
    var confirmDelete by remember(entry.id) { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(entry.name, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Столбцов: ${entry.cols} · строк: ${entry.rows} · " +
                        SimpleDateFormat("dd.MM.yy HH:mm", Locale("ru")).format(Date(entry.updatedAt)) +
                        if (entry.inFolder) " · в папке" else "",
                    fontSize = 10.sp, color = MUTED
                )
            }
            TextButton(onClick = onOpen) { Text(openLabel, fontSize = 11.sp) }
            TextButton(onClick = { confirmDelete = true }) { Text("✕", fontSize = 12.sp, color = DUP) }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить таблицу?", fontSize = 15.sp) },
            text = {
                Text(
                    "Таблица «${entry.name}» и её файлы будут удалены безвозвратно. " +
                        "Действие нельзя отменить.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    DataTables.delete(context, entry.id)
                    onDelete()
                }) { Text("Удалить", color = Color(0xFFFF8A95)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } }
        )
    }
}

/** Имя выбранного документа для подписи в настройках. */
private fun documentName(context: android.content.Context, uri: android.net.Uri): String {
    runCatching {
        context.contentResolver.query(
            uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getString(0)
                if (!name.isNullOrBlank()) return name
            }
        }
    }
    return uri.lastPathSegment ?: "таблица"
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
    placeholder: String = "",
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
            if (placeholder.isNotBlank()) {
                // столбец «группа»: показываем значение, которое подставится из прошлой строки
                Text(
                    placeholder,
                    fontSize = 11.sp,
                    color = Color(0xFF4E6B5C),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Text("—", fontSize = 12.sp, color = if (active) Color(0xFF7CFFC4) else Color(0xFF5C6B7F))
            }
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
