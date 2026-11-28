package ru.kovtun.salemaker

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.kovtun.salemaker.data.DataLists
import ru.kovtun.salemaker.data.Util

/**
 * Просмотр и дополнение произвольного списка из пакета АПК (`registry.csv`).
 *
 * Таблица произвольной ширины: строки листаются вертикально, колонки — горизонтально.
 * Ячейка редактируется тапом, строку можно удалить, снизу — добавление новой строки.
 * «Сохранить» пишет файлы во внутреннюю память и в рабочую папку.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataListScreen(listId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    var list by remember(listId) { mutableStateOf(DataLists.load(context, listId)) }
    var message by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("") }
    var editCell by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var addRow by remember { mutableStateOf(false) }
    var deleteRow by remember { mutableStateOf<Int?>(null) }
    var dirty by remember { mutableStateOf(false) }

    val current = list
    if (current == null) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Таблица не найдена", fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = onBack, modifier = Modifier.padding(top = 12.dp)) { Text("Назад") }
        }
        return
    }

    fun save() {
        val res = runCatching { DataLists.save(context, current) }.getOrNull()
        message = when {
            res == null -> "Не удалось сохранить таблицу"
            res.inFolder -> "Сохранено в папку: ${res.folderLabel}"
            else -> "Сохранено во внутренней памяти: ${res.name}"
        }
        dirty = false
        list = DataLists.load(context, listId) ?: list
    }

    Scaffold(topBar = {
        TopAppBar(
            title = {
                Column {
                    Text(current.name, fontSize = 16.sp)
                    Text(
                        "${current.columns.size} колонок · " + Util.pluralRows(current.rows.size) +
                            if (current.sourceFile.isNotBlank()) " · ${current.sourceFile}" else "",
                        fontSize = 11.sp, color = Color(0xFF8FA6C4)
                    )
                }
            },
            navigationIcon = {
                TextButton(onClick = {
                    if (dirty) save()
                    onBack()
                }) { Text("Назад") }
            }
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = { addRow = true }) { Text("Добавить строку", fontSize = 12.sp) }
                OutlinedButton(onClick = { save() }) { Text("Сохранить", fontSize = 12.sp) }
            }
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                placeholder = { Text("Поиск по таблице", fontSize = 13.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            )
            message?.let {
                Text(it, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 11.sp, color = Color(0xFF7CFFC4))
            }
            if (current.columns.size > 3) {
                Text(
                    "Таблица листается вбок — по строкам; тап по ячейке открывает значение.",
                    Modifier.padding(horizontal = 12.dp), fontSize = 10.sp, color = Color(0xFF8FA6C4)
                )
            }
            Spacer(Modifier.height(6.dp))

            // заголовок таблицы и строки — общий горизонтальный скролл
            val hScroll = rememberScrollState()
            val matched = remember(filter, current.rows) {
                val q = filter.trim().lowercase()
                if (q.isEmpty()) current.rows.indices.toList()
                else current.rows.indices.filter { i ->
                    current.rowAt(i).any { it.lowercase().contains(q) }
                }
            }
            val shown = matched.take(MAX_ROWS)
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.horizontalScroll(hScroll).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("№", Modifier.width(44.dp), fontSize = 11.sp, color = Color(0xFF8FA6C4))
                    current.columns.forEach { title ->
                        Box(Modifier.width(COL_WIDTH).padding(vertical = 4.dp)) {
                            Text(
                                title,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (matched.isEmpty()) {
                    Text(
                        if (current.rows.isEmpty()) "В таблице ещё нет строк — добавьте первую."
                        else "По запросу «$filter» строк нет.",
                        Modifier.padding(12.dp), fontSize = 13.sp, color = Color(0xFF8FA6C4)
                    )
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(shown) { rowIndex ->
                        val values = current.rowAt(rowIndex)
                        Row(
                            Modifier
                                .horizontalScroll(hScroll)
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .background(
                                    if (rowIndex % 2 == 0) Color(0xFF121A26) else Color(0xFF0E1520),
                                    RoundedCornerShape(4.dp)
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "${rowIndex + 1}",
                                Modifier.width(44.dp),
                                fontSize = 11.sp,
                                color = Color(0xFF8FA6C4)
                            )
                            values.forEachIndexed { col, value ->
                                Box(
                                    Modifier
                                        .width(COL_WIDTH)
                                        .height(38.dp)
                                        .clickable { editCell = rowIndex to col },
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Text(
                                        value,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    if (matched.size > shown.size) {
                        item {
                            Text(
                                "Показаны первые ${shown.size} строк из ${matched.size} — " +
                                    "уточните поиск, чтобы увидеть остальные.",
                                Modifier.padding(12.dp), fontSize = 11.sp, color = Color(0xFF8FA6C4)
                            )
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ правка ячейки
    val cell = editCell
    if (cell != null) {
        val (rowIndex, col) = cell
        var value by remember(cell) { mutableStateOf(current.rowAt(rowIndex).getOrElse(col) { "" }) }
        AlertDialog(
            onDismissRequest = { editCell = null },
            title = { Text(current.columns.getOrElse(col) { "Колонка ${col + 1}" }, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Строка ${rowIndex + 1}", fontSize = 11.sp, color = Color(0xFF8FA6C4))
                    OutlinedTextField(
                        value = value,
                        onValueChange = { value = it },
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val rows = current.rows.toMutableList()
                    val target = (rows.getOrNull(rowIndex) ?: List(current.columns.size) { "" })
                        .toMutableList()
                    while (target.size < current.columns.size) target.add("")
                    target[col] = value.trim()
                    rows[rowIndex] = target
                    list = current.copy(rows = rows)
                    dirty = true
                    editCell = null
                }) { Text("Сохранить значение") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        // удаление строки — только после подтверждения
                        deleteRow = rowIndex
                        editCell = null
                    }) { Text("Удалить строку", color = Color(0xFFFF8A95), fontSize = 12.sp) }
                    TextButton(onClick = { editCell = null }) { Text("Отмена") }
                }
            }
        )
    }

    // ------------------------------------------------------------------ новая строка
    if (addRow) {
        var values by remember { mutableStateOf(List(current.columns.size) { "" }) }
        var query by remember { mutableStateOf("") }
        val visible = remember(query) {
            val q = query.trim().lowercase()
            current.columns.indices.filter { q.isEmpty() || current.columns[it].lowercase().contains(q) }
        }
        AlertDialog(
            onDismissRequest = { addRow = false },
            title = { Text("Новая строка", fontSize = 15.sp) },
            text = {
                Column(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Найти колонку", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        visible.forEach { col ->
                            OutlinedTextField(
                                value = values[col],
                                onValueChange = { values = values.toMutableList().also { v -> v[col] = it } },
                                label = { Text(current.columns.getOrElse(col) { "Колонка" }, fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (values.all { it.isBlank() }) {
                        message = "Пустая строка не добавлена"
                    } else {
                        val rows = current.rows.toMutableList()
                        rows.add(values.toList())
                        list = current.copy(rows = rows)
                        dirty = true
                        message = "Добавлена строка ${rows.size}"
                    }
                    addRow = false
                }) { Text("Добавить") }
            },
            dismissButton = { TextButton(onClick = { addRow = false }) { Text("Отмена") } }
        )
    }

    // ------------------------------------------------------------------ удаление строки
    deleteRow?.let { rowIndex ->
        AlertDialog(
            onDismissRequest = { deleteRow = null },
            title = { Text("Удалить строку?", fontSize = 15.sp) },
            text = {
                Text(
                    "Строка ${rowIndex + 1} будет удалена из таблицы. Действие нельзя отменить " +
                        "без повторного сохранения файла.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val rows = current.rows.toMutableList()
                    if (rowIndex < rows.size) rows.removeAt(rowIndex)
                    list = current.copy(rows = rows)
                    dirty = true
                    message = "Строка ${rowIndex + 1} удалена"
                    deleteRow = null
                }) { Text("Удалить", color = Color(0xFFFF8A95)) }
            },
            dismissButton = { TextButton(onClick = { deleteRow = null }) { Text("Отмена") } }
        )
    }
}

private val COL_WIDTH = 150.dp

/** Сколько строк показывать без поиска: списки бывают на тысячи строк. */
private const val MAX_ROWS = 300
