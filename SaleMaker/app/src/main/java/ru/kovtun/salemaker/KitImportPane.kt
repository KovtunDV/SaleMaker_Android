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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.kovtun.salemaker.data.ImportException
import ru.kovtun.salemaker.data.KitInfo
import ru.kovtun.salemaker.data.KitLog
import ru.kovtun.salemaker.data.PackageImport
import ru.kovtun.salemaker.data.Store

private val IMP_MUTED = Color(0xFF8FA6C4)
private val IMP_OK = Color(0xFF7CFFC4)
private val IMP_ERR = Color(0xFFFF6B6B)

/**
 * Приём пакетов (схема 1.0, без manifest):
 *  - «Обновление служебных справочников» — service_update*.zip;
 *  - «Справочник оборудования» — spr_obor.zip;
 *  - «Произвольная таблица» — любой .xlsx/.csv в базу как таблица «Сбора данных».
 */
@Composable
fun KitImportPane(
    store: Store,
    kit: KitInfo?,
    onImported: (KitInfo?) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var kind by remember { mutableStateOf<PackageImport.Kind?>(null) }
    var info by remember { mutableStateOf<PackageImport.Info?>(null) }
    var report by remember { mutableStateOf<PackageImport.Report?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<String?>(null) }
    var listName by remember { mutableStateOf("") }
    var logTick by remember { mutableStateOf(0) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = kind ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            error = null
            report = null
            progress = "Проверка пакета…"
            try {
                val checked = PackageImport.inspect(context, store, uri, target)
                info = checked
                listName = checked.zipName.substringBeforeLast('.')
            } catch (e: Exception) {
                error = e.message ?: "Ошибка проверки пакета"
            } finally {
                busy = false
                progress = null
            }
        }
    }

    fun pick(k: PackageImport.Kind) {
        kind = k
        error = null
        report = null
        val mime = if (k == PackageImport.Kind.TABLE) arrayOf("*/*") else arrayOf("application/zip", "application/x-zip-compressed", "*/*")
        picker.launch(mime)
    }

    fun accept() {
        val checked = info ?: return
        scope.launch {
            busy = true
            error = null
            progress = "Применение пакета…"
            try {
                val result = PackageImport.apply(context, store, checked, listName.trim())
                report = result
                info = null
                KitLog.add(
                    context,
                    KitLog.Entry(
                        at = System.currentTimeMillis(),
                        type = result.kind.label,
                        kitId = result.kitId,
                        city = "",
                        summary = result.summary(),
                        warnings = result.warnings,
                        ok = true,
                    )
                )
                logTick++
                onImported(store.activeKit())
            } catch (e: Exception) {
                error = e.message ?: "Ошибка применения пакета"
            } finally {
                busy = false
                progress = null
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Приём пакетов", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text(
            "Пакеты формирует SaleMaker. Тип определяется по составу ZIP — manifest и контрольные " +
                "суммы не нужны.",
            fontSize = 11.sp, color = IMP_MUTED
        )

        ImportCard(
            title = "Обновление служебных справочников",
            subtitle = "service_update*.zip: config.yaml, template.xlsx, reference.xlsx (схема), " +
                "price_reference.xlsx, checklist_templates.yaml",
            enabled = !busy,
            onPick = { pick(PackageImport.Kind.SERVICE_UPDATE) },
        )
        ImportCard(
            title = "Справочник оборудования",
            subtitle = "spr_obor.zip: spr_obor.xlsx — 6 колонок, заменяет локальный справочник",
            enabled = !busy,
            onPick = { pick(PackageImport.Kind.SPR_OBOR) },
        )
        ImportCard(
            title = "Произвольная таблица",
            subtitle = "любой .xlsx или .csv — сохраняется в базу как таблица «Сбора данных»",
            enabled = !busy,
            onPick = { pick(PackageImport.Kind.TABLE) },
        )

        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.height(18.dp).fillMaxWidth(0.06f), strokeWidth = 2.dp)
                Text(progress ?: "Обработка…", fontSize = 12.sp, color = IMP_MUTED)
            }
        }

        error?.let {
            Text(it, color = IMP_ERR, fontSize = 12.sp)
            TextButton(onClick = { error = null }) { Text("Скрыть", fontSize = 11.sp) }
        }

        report?.let { r ->
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF16321F))) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Пакет принят", color = IMP_OK, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(r.kind.label, fontSize = 12.sp)
                    Text(r.summary(), fontSize = 12.sp, color = Color(0xFFDDEEFF))
                    Text(r.zipName, fontSize = 10.sp, color = IMP_MUTED)
                    TextButton(onClick = { report = null }) { Text("Закрыть", fontSize = 11.sp) }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Text("Протоколы приёма", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        val entries = remember(logTick, report) { KitLog.list(context) }
        if (entries.isEmpty()) {
            Text("Пакеты ещё не принимались.", fontSize = 11.sp, color = IMP_MUTED)
        } else {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                entries.forEach { e ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(e.title(), fontSize = 11.sp, color = if (e.ok) IMP_OK else IMP_ERR)
                        Text(e.summary, fontSize = 10.sp, color = Color(0xFFDDEEFF))
                        e.warnings.forEach { w -> Text("· $w", fontSize = 10.sp, color = Color(0xFFFFC46B)) }
                    }
                }
            }
        }

        kit?.let {
            Text(
                "Текущий комплект: ${it.city.ifBlank { "без города" }} · справочник: ${it.refRows} стр.",
                fontSize = 10.sp, color = IMP_MUTED
            )
        }
    }

    info?.let { checked ->
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text(checked.title, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(checked.zipName, fontSize = 11.sp, color = IMP_MUTED)
                    when (checked.kind) {
                        PackageImport.Kind.SERVICE_UPDATE -> {
                            Text("config.yaml — заменяется", fontSize = 12.sp)
                            Text("строк шапки шаблона: ${checked.templateHeaders.size}", fontSize = 12.sp)
                            Text(
                                "шаблоны моделей: " + if (checked.hasChecklists) "${checked.templates.size}" else "нет файла",
                                fontSize = 12.sp
                            )
                            Text("схема справочника: ${checked.refColumns.size} колонок", fontSize = 12.sp)
                            Text(
                                "справочник: " + if (checked.referenceRows > 0)
                                    "уже есть (${checked.referenceRows} стр.) — не заменяется"
                                else "пуст — будет создан по схеме",
                                fontSize = 12.sp
                            )
                            Text("справочник цен: ${checked.priceRows.size} строк", fontSize = 12.sp)
                        }
                        PackageImport.Kind.SPR_OBOR -> {
                            Text("колонки: ${PackageImport.SPR_COLUMNS.size}", fontSize = 12.sp)
                            Text("строк справочника: ${checked.sprRows.size}", fontSize = 12.sp)
                            Text("текущий справочник будет заменён", fontSize = 12.sp, color = Color(0xFFFFC46B))
                        }
                        PackageImport.Kind.TABLE -> {
                            Text("столбцов: ${checked.tableColumns.size}", fontSize = 12.sp)
                            Text("строк: ${checked.tableRows.size}", fontSize = 12.sp)
                            OutlinedTextField(
                                value = listName,
                                onValueChange = { listName = it },
                                label = { Text("Имя таблицы", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { accept() }) { Text("Принять", color = IMP_OK) }
            },
            dismissButton = {
                TextButton(onClick = { info = null }) { Text("Отмена") }
            }
        )
    }
}

@Composable
private fun ImportCard(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onPick: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF101B26))) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(subtitle, fontSize = 11.sp, color = IMP_MUTED)
            Button(onClick = onPick, enabled = enabled) { Text("Выбрать файл", fontSize = 12.sp) }
        }
    }
}
