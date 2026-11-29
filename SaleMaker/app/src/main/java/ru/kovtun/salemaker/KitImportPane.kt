package ru.kovtun.salemaker

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
import ru.kovtun.salemaker.data.KitImporter
import ru.kovtun.salemaker.data.KitInfo
import ru.kovtun.salemaker.data.KitLog
import ru.kovtun.salemaker.data.Store
import ru.kovtun.salemaker.data.Util
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val KIT_MUTED = Color(0xFF8FA6C4)

/**
 * Приём пакета АПК: выбор ZIP, проверка, диалог приёмки, отчёт, протоколы.
 *
 * Используется на вкладке «Приём пакетов» в настройках (главный экран оставлен
 * только с состоянием комплекта).
 */
@Composable
fun KitImportPane(
    store: Store,
    kit: KitInfo?,
    onImported: (KitInfo?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val importer = remember { KitImporter(context, store) }

    var progress by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var inspection by remember { mutableStateOf<KitImporter.Inspection?>(null) }
    var password by remember { mutableStateOf("") }
    var appendToList by remember { mutableStateOf(false) }
    var listNameInput by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<KitImporter.Report?>(null) }
    var busy by remember { mutableStateOf(false) }
    var logTick by remember { mutableStateOf(0) }

    fun stage(p: KitImporter.Progress): String = if (p.total > 0) "${p.stage}: ${p.done}/${p.total}" else p.stage

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            progress = "Чтение пакета…"
            error = null
            report = null
            try {
                val info = importer.open(uri) { p -> progress = stage(p) }
                password = ""
                appendToList = false
                listNameInput = info.suggestedListName
                inspection = info
            } catch (e: Exception) {
                error = e.message ?: "Ошибка проверки пакета"
            } finally {
                progress = null
            }
        }
    }

    fun accept() {
        val info = inspection ?: return
        if (info.needsPassword && password.isBlank()) {
            error = "Пакет обезличен: введите транспортный пароль"
            return
        }
        scope.launch {
            busy = true
            error = null
            progress = "Приём пакета…"
            try {
                val result = importer.apply(
                    KitImporter.Options(
                        password = password,
                        listMode = if (appendToList) KitImporter.ListMode.APPEND else KitImporter.ListMode.NEW,
                        listName = listNameInput.trim(),
                    )
                ) { p -> progress = stage(p) }
                inspection = null
                report = result
                KitLog.add(context, KitLog.fromReport(result))
                logTick++
                onImported(result.kit)
            } catch (e: Exception) {
                error = e.message ?: "Ошибка импорта"
            } finally {
                busy = false
                progress = null
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Приём пакетов", fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(
            "ZIP-пакет, полученный из SaleMaker. Пакет проверяется по манифесту и контрольным суммам, " +
                "затем принимается одной транзакцией.",
            fontSize = 11.sp, color = KIT_MUTED
        )

        if (kit != null) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
                Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Текущий комплект", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(
                        listOfNotNull(
                            kit.packageLabel.ifBlank { null },
                            "Справочник: " + if (kit.refEmpty) "${kit.refColumns.size} колонок (без строк)"
                            else Util.pluralRows(kit.refRows),
                            "Город: ${kit.city}",
                            "Комплект: ${kit.kitId}",
                            kit.dictionaryVersion.ifBlank { null }?.let { "Версия справочника: $it" },
                            "Принят: " + SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("ru")).format(Date(kit.importedAt)),
                        ).joinToString("\n"),
                        fontSize = 11.sp, color = KIT_MUTED
                    )
                }
            }
        } else {
            Text("Комплект не импортирован — примите ZIP-пакет.", fontSize = 11.sp, color = Color(0xFFFFC46B))
        }

        Button(
            onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy
        ) { Text(if (kit == null) "Принять пакет АПК" else "Принять новый пакет") }

        progress?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(it, fontSize = 12.sp)
            }
        }

        error?.let {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF3A1520))) {
                Text(it, Modifier.padding(10.dp), color = Color(0xFFFF9AA8), fontSize = 12.sp)
            }
        }

        report?.let { r ->
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF10241B))) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Пакет принят", fontWeight = FontWeight.Bold, color = Color(0xFF7CFFC4))
                    Text(r.summary(), fontSize = 12.sp)
                    if (r.listName.isNotBlank()) {
                        Text(
                            if (r.listInFolder) "Таблица записана в рабочую папку."
                            else "Таблица сохранена во внутренней памяти приложения (папка хранения не выбрана).",
                            fontSize = 10.sp, color = KIT_MUTED
                        )
                        Text(
                            "Открыть можно в «Сбор данных» → «Открыть».",
                            fontSize = 10.sp, color = KIT_MUTED
                        )
                    }
                    r.warnings.forEach { Text("• $it", fontSize = 10.sp, color = Color(0xFFFFC46B)) }
                    TextButton(onClick = { report = null }) { Text("Закрыть", fontSize = 11.sp) }
                }
            }
        }

        // ---- последние протоколы приёма
        Text("Последние протоколы приёма", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        val entries = remember(logTick, kit?.importedAt) { KitLog.list(context) }
        if (entries.isEmpty()) {
            Text("Пока ни один пакет не принимался.", fontSize = 11.sp, color = KIT_MUTED)
        } else {
            entries.take(8).forEach { entry ->
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(entry.title(), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(entry.summary, fontSize = 11.sp)
                        if (entry.warnings.isNotEmpty()) {
                            Text(
                                "предупреждений: ${entry.warnings.size}",
                                fontSize = 10.sp, color = Color(0xFFFFC46B)
                            )
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ диалог приёмки
    val info = inspection
    if (info != null) {
        val listFile = info.manifest.registry?.file?.ifBlank { "registry.csv" } ?: "registry.csv"
        AlertDialog(
            onDismissRequest = { if (!busy) { inspection = null; error = null } },
            title = { Text(info.manifest.typeLabel) },
            text = {
                Column(
                    Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LabelValue("Тип пакета", info.manifest.type.raw)
                    LabelValue("Комплект", info.manifest.kitId)
                    if (info.manifest.createdAt.isNotBlank()) {
                        LabelValue("Собран", info.manifest.createdAt)
                    }
                    if (info.manifest.city.isNotBlank()) LabelValue("Город", info.manifest.city)
                    if (info.manifest.dictionaryVersion.isNotBlank()) {
                        LabelValue("Версия справочника", info.manifest.dictionaryVersion)
                    }
                    LabelValue("Размер", Util.humanBytes(info.bytes))
                    error?.let {
                        Text(it, fontSize = 12.sp, color = Color(0xFFFF9AA8), fontWeight = FontWeight.Bold)
                    }

                    Text("Файлы пакета", fontSize = 12.sp, color = KIT_MUTED)
                    info.files.forEach { f ->
                        Text("• ${f.name} (${Util.humanBytes(f.size)})", fontSize = 11.sp)
                    }

                    if (info.needsPassword) {
                        Text(
                            "Пакет обезличен — введите транспортный пароль, чтобы восстановить данные.",
                            fontSize = 11.sp, color = Color(0xFFFFC46B)
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Транспортный пароль", fontSize = 12.sp) },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    val hasList = info.manifest.has(listFile)
                    if (hasList) {
                        Text("Произвольный список", fontSize = 12.sp, color = KIT_MUTED)
                        OutlinedTextField(
                            value = listNameInput,
                            onValueChange = { listNameInput = it },
                            label = { Text("Название таблицы", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = appendToList, onCheckedChange = { appendToList = it })
                            Text("Дополнить существующую таблицу с этим именем", fontSize = 11.sp)
                        }
                    }

                    info.existingList?.let { existing ->
                        Text(
                            "Есть таблица «${existing.name}» — можно дополнить её.",
                            fontSize = 11.sp, color = KIT_MUTED
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { accept() }, enabled = !busy) {
                    Text(if (busy) "Приём…" else "Принять")
                }
            },
            dismissButton = {
                TextButton(onClick = { inspection = null; error = null }, enabled = !busy) { Text("Отмена") }
            }
        )
    }
}
