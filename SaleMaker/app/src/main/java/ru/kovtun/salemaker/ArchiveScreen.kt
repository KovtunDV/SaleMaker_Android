package ru.kovtun.salemaker

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import ru.kovtun.salemaker.data.CheckList
import ru.kovtun.salemaker.data.Completeness
import ru.kovtun.salemaker.data.DataTables
import ru.kovtun.salemaker.data.KitInfo
import ru.kovtun.salemaker.data.Record
import ru.kovtun.salemaker.data.PackageBuilder
import ru.kovtun.salemaker.data.Registry
import ru.kovtun.salemaker.data.Store
import ru.kovtun.salemaker.data.Util
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Отложенное формирование пакета: ждёт решения по неполным карточкам. */
private data class BuildCheck(
    val registry: Registry,
    val resend: Boolean,
    val problems: List<Pair<Record, List<String>>>,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(store: Store, onBack: () -> Unit, onOpenCard: (String) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var registries by remember { mutableStateOf(store.registries()) }
    var toDelete by remember { mutableStateOf<Registry?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<PackageBuilder.Result?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // проверка полноты перед формированием пакета
    var check by remember { mutableStateOf<BuildCheck?>(null) }

    fun doBuild(reg: Registry, resend: Boolean) {
        val kit = store.activeKit() ?: run { error = "Нет активного комплекта"; return }
        val records = store.records(reg.id)
        if (records.isEmpty()) {
            error = "Реестр пуст — пакет формировать не из чего"
            return
        }
        scope.launch {
            progress = "Проверка реестра"
            try {
                val res = PackageBuilder(context, store).build(
                    kit, reg, records, Util.settings(context)
                ) { stage -> progress = stage }
                if (!resend) store.closeRegistry(reg.id)
                store.log(
                    "package",
                    (if (resend) "Повторно сформирован пакет " else "Сформирован пакет ") +
                        "${res.file.name}, ${res.rows} строк, ${res.photos} фото"
                )
                progress = null
                result = res
                registries = store.registries()
            } catch (e: Exception) {
                progress = null
                error = e.message ?: "Ошибка формирования пакета"
            }
        }
    }

    /**
     * Перед формированием проверяем полноту карточек. Контроль включён — формирование
     * запрещено, пока есть неполные; выключен — показываем предупреждение со списком
     * проблемных карточек и предложением дозаполнить.
     */
    fun buildPackage(reg: Registry, resend: Boolean = false) {
        val kit = store.activeKit() ?: run { error = "Нет активного комплекта"; return }
        val records = store.records(reg.id)
        if (records.isEmpty()) {
            error = "Реестр пуст — пакет формировать не из чего"
            return
        }
        val mode = Completeness.chainMode(context)
        val problems = Completeness.incomplete(records, kit.config) { rec ->
            Completeness.chainRequired(mode, kit.config, rec.type)
        }
        if (problems.isNotEmpty()) {
            check = BuildCheck(reg, resend, problems)
            return
        }
        doBuild(reg, resend)
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Архив реестров") }, navigationIcon = {
            TextButton(onClick = onBack) { Text("Назад") }
        })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(12.dp)) {
            progress?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(18.dp).height(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(it, fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
            }
            error?.let {
                Text(it, color = Color(0xFFFF9AA8), fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
            }

            val open = registries.firstOrNull { it.status == "OPEN" }
            if (open != null) {
                val openCount = remember(open.id) { store.records(open.id).size }
                val openProblems = remember(open.id) {
                    val cfg = store.activeKit()?.config
                    val mode = Completeness.chainMode(context)
                    Completeness.incomplete(store.records(open.id), cfg) { rec ->
                        Completeness.chainRequired(mode, cfg, rec.type)
                    }
                }
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF123A2A))) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Открытый реестр", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(open.name, fontSize = 14.sp)
                        Text(
                            if (openProblems.isEmpty()) "Записей: $openCount"
                            else "Записей: $openCount · неполных: ${openProblems.size}",
                            fontSize = 12.sp,
                            color = if (openProblems.isEmpty()) Color(0xFF8FA6C4) else Color(0xFFE8B23A)
                        )
                        Button(onClick = { buildPackage(open) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Сформировать пакет на отправку")
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            // дополнительно: сохранённые файлы «Сбора данных» и «Чекования»
            val dataFiles = remember { DataTables.list(context) }
            if (dataFiles.isNotEmpty()) {
                Text("Сбор данных", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                    "Сохранённые таблицы и загруженные списки (${dataFiles.size})",
                    fontSize = 11.sp, color = Color(0xFF8FA6C4)
                )
                dataFiles.take(5).forEach { e ->
                    val df = SimpleDateFormat("dd.MM HH:mm", Locale("ru"))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(e.name, fontSize = 12.sp, maxLines = 1)
                            Text(
                                "${if (e.kind == DataTables.KIND_LIST) "список" else "таблица"} · " +
                                    "${e.rows} строк · ${df.format(Date(e.updatedAt))}",
                                fontSize = 10.sp, color = Color(0xFF8FA6C4)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            val sessions = remember { CheckList.sessions(context) }
            if (sessions.isNotEmpty()) {
                Text("Чекование", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(
                    "Сохранённые сессии сверки (${sessions.size})",
                    fontSize = 11.sp, color = Color(0xFF8FA6C4)
                )
                sessions.take(5).forEach { s ->
                    val df = SimpleDateFormat("dd.MM HH:mm", Locale("ru"))
                    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text(s.name.ifBlank { "Без названия" }, fontSize = 12.sp, maxLines = 1)
                        Text(
                            "отмечено ${s.marked} из ${s.total} · ${df.format(Date(s.updatedAt))}",
                            fontSize = 10.sp, color = Color(0xFF8FA6C4)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(registries) { reg ->
                    val count = remember(reg.id) { store.records(reg.id).size }
                    val df = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("ru"))
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121A26))) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(reg.name, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(
                                "${if (reg.status == "OPEN") "открыт" else "закрыт"} · $count записей · ${
                                    df.format(Date(reg.createdAt))
                                }",
                                fontSize = 12.sp, color = Color(0xFF8FA6C4)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (reg.status == "OPEN") {
                                    Button(onClick = { buildPackage(reg) }) { Text("Сформировать пакет", fontSize = 12.sp) }
                                }
                                if (reg.status != "OPEN") {
                                    OutlinedButton(onClick = { buildPackage(reg, resend = true) }) {
                                        Text("Повторно отправить", fontSize = 12.sp)
                                    }
                                }
                                OutlinedButton(onClick = { toDelete = reg }) {
                                    Text("Удалить", color = Color(0xFFFF8A95), fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Удалить реестр?") },
            text = { Text("Записи и фотографии реестра «${toDelete!!.name}» будут удалены безвозвратно.") },
            confirmButton = {
                TextButton(onClick = {
                    val reg = toDelete!!
                    store.records(reg.id).forEach { rec ->
                        rec.photos.values.forEach { File(store.photoDir(context, reg.id), it.file).delete() }
                    }
                    store.deleteRegistry(reg.id)
                    store.log("registry", "Удалён реестр ${reg.name}")
                    toDelete = null
                    registries = store.registries()
                }) { Text("Удалить", color = Color(0xFFFF8A95)) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Отмена") } }
        )
    }

    result?.let { res ->
        AlertDialog(
            onDismissRequest = { result = null },
            title = { Text("Пакет сформирован") },
            text = {
                Text("${res.file.name}\n${res.rows} строк, ${res.photos} фото, ${Util.humanBytes(res.bytes)}")
            },
            confirmButton = {
                TextButton(onClick = {
                    shareFile(context, res.file)
                    result = null
                }) { Text("Поделиться") }
            },
            dismissButton = { TextButton(onClick = { result = null }) { Text("Закрыть") } }
        )
    }

    // полнота данных: список проблемных карточек, тап по карточке — правка записи
    check?.let { pending ->
        val strict = Completeness.strict(context)
        AlertDialog(
            onDismissRequest = { check = null },
            title = {
                Text(if (strict) "Формирование запрещено" else "Есть неполные карточки")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (strict)
                            "Включён контроль полноты данных: пока не заполнены обязательные поля, " +
                                "реестр на отправку не формируется. Нажмите на карточку, чтобы исправить."
                        else
                            "Реестр можно сформировать, но в нём ${pending.problems.size} карточ(ек) " +
                                "с незаполненными обязательными полями. Нажмите на карточку, чтобы дозаполнить.",
                        fontSize = 12.sp
                    )
                    LazyColumn(Modifier.height(360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(pending.problems) { (rec, problems) ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF2B2410)),
                                modifier = Modifier.fillMaxWidth().clickable {
                                    check = null
                                    onOpenCard(rec.id)
                                }
                            ) {
                                Column(Modifier.padding(8.dp)) {
                                    Text(
                                        rec.serial.ifBlank { "без номера" },
                                        fontWeight = FontWeight.Bold, fontSize = 13.sp
                                    )
                                    Text(
                                        problems.joinToString("; "),
                                        fontSize = 10.sp, color = Color(0xFFE8B23A)
                                    )
                                    Text("нажмите, чтобы исправить", fontSize = 9.sp, color = Color(0xFF8FA6C4))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (strict) {
                    TextButton(onClick = { check = null }) { Text("Понятно") }
                } else {
                    TextButton(onClick = {
                        val target = pending.registry
                        val resend = pending.resend
                        check = null
                        doBuild(target, resend)
                    }) { Text("Сформировать всё равно", color = Color(0xFFFFC46B)) }
                }
            },
            dismissButton = {
                TextButton(onClick = { check = null }) { Text("Отмена") }
            }
        )
    }
}

private fun shareFile(context: android.content.Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Передать пакет"))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    store: Store,
    kit: KitInfo?,
    onBack: () -> Unit,
    onImported: (KitInfo?) -> Unit = {},
) {
    var tab by remember { mutableStateOf(0) }
    // комплект обновляется после приёма пакета на вкладке «Приём пакетов»
    var currentKit by remember(kit?.id, kit?.importedAt) { mutableStateOf(kit) }

    Scaffold(topBar = {
        Column {
            TopAppBar(title = { Text("Настройки") }, navigationIcon = {
                TextButton(onClick = onBack) { Text("Назад") }
            })
            TabRow(selectedTabIndex = tab) {
                listOf("Постоянные", "Приложение", "Протокол", "Приём пакетов").forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title, fontSize = 12.sp) })
                }
            }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when (tab) {
                0 -> PermanentTab(store, currentKit)
                1 -> AppOptionsTab(store)
                2 -> LogTab(store)
                else -> Column(
                    Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState())
                ) {
                    KitImportPane(
                        store = store,
                        kit = currentKit,
                        onImported = { info ->
                            currentKit = info
                            onImported(info)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PermanentTab(store: Store, kit: KitInfo?) {
    val context = LocalContext.current
    var values by remember { mutableStateOf(Util.settings(context)) }
    var saved by remember { mutableStateOf(false) }
    var valueMenuKey by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "Подставляются во все новые записи и в реестр. Выбор значений — кнопкой, если он есть в справочнике.",
            fontSize = 12.sp, color = Color(0xFF8FA6C4)
        )

        val semantics = kit?.config?.semantics ?: emptyList()
        if (semantics.isEmpty()) Text("Импортируйте комплект, чтобы увидеть поля.", fontSize = 14.sp)

        semantics.forEach { sem ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(sem.label + if (sem.required) " *" else "", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = values[sem.key].orEmpty(),
                        onValueChange = {
                            values = values.toMutableMap().apply { put(sem.key, it) }
                            saved = false
                        },
                        placeholder = { Text("Ввести значение") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    if (sem.values.isNotEmpty()) {
                        OutlinedButton(onClick = { valueMenuKey = sem.key }) { Text("Список", fontSize = 12.sp) }
                    }
                }
            }
        }

        Button(
            onClick = {
                Util.saveSettings(context, values)
                store.log("settings", "Обновлены постоянные значения")
                saved = true
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Сохранить") }
        if (saved) Text("Сохранено", color = Color(0xFF7CFFC4), fontSize = 13.sp)
    }
    val menuKey = valueMenuKey
    if (menuKey != null) {
        val sem = (kit?.config?.semantics ?: emptyList()).firstOrNull { it.key == menuKey }
        if (sem == null) {
            valueMenuKey = null
        } else {
            AlertDialog(
                onDismissRequest = { valueMenuKey = null },
                title = { Text(sem.label) },
                text = {
                    if (sem.values.isEmpty()) {
                        Text("В комплекте нет списка значений — введите вручную.")
                    } else {
                        LazyColumn(Modifier.height(380.dp)) {
                            items(sem.values) { v ->
                                Text(
                                    v,
                                    fontSize = 14.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            values = values.toMutableMap().apply { put(menuKey, v) }
                                            saved = false
                                            valueMenuKey = null
                                        }
                                        .padding(vertical = 10.dp)
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { valueMenuKey = null }) { Text("Закрыть") }
                }
            )
        }
    }
}

@Composable
private fun AppOptionsTab(store: Store) {
    val context = LocalContext.current
    var values by remember { mutableStateOf(Util.settings(context)) }
    var saved by remember { mutableStateOf(false) }
    var searchCols by remember { mutableStateOf(Util.searchColumns(context)) }
    var slotMenu by remember { mutableStateOf<Int?>(null) }

    fun put(key: String, value: String) {
        // без apply: вызов put внутри apply разрешался в эту же функцию — была бесконечная рекурсия
        val next = values.toMutableMap()
        next[key] = value
        values = next
        // сразу пишем в настройки: выбранный режим не потеряется при переходе между вкладками
        Util.saveSetting(context, key, value)
        saved = false
    }

    /** Столбец поиска в позиции index: null — убрать, иначе вставить/переставить. */
    fun setSlot(index: Int, key: String?) {
        val list = searchCols.toMutableList()
        if (key == null) {
            if (index < list.size) list.removeAt(index)
        } else {
            list.remove(key)
            list.add(index.coerceIn(0, list.size), key)
        }
        if (list.isEmpty()) return
        searchCols = list
        // сразу в настройки: поиск на всех экранах использует новый набор и порядок
        Util.setSearchColumns(context, list)
        values = Util.settings(context)
        slotMenu = null
    }

    val dirPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            Util.saveSetting(context, "work_dir_uri", uri.toString())
            values = Util.settings(context)
            store.log("settings", "Папка рабочих файлов: $uri")
            saved = true
        }
    }

    Column(
        Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Сканер серийных номеров", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        OutlinedTextField(
            value = values["scan_extra_chars"] ?: "-",
            onValueChange = { put("scan_extra_chars", it) },
            label = { Text("Дополнительные символы") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            "Латиница и цифры разрешены всегда. Дополнительно перечислите символы, " +
                "которые могут входить в номер, например: - / . _",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )

        Spacer(Modifier.height(4.dp))
        Text("Камера при фотографировании", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val facing = values["photo_camera_facing"] ?: "0"
            if (facing == "0") Button(onClick = { put("photo_camera_facing", "0") }) { Text("Основная (тыл)") }
            else OutlinedButton(onClick = { put("photo_camera_facing", "0") }) { Text("Основная (тыл)") }
            if (facing == "1") Button(onClick = { put("photo_camera_facing", "1") }) { Text("Фронтальная") }
            else OutlinedButton(onClick = { put("photo_camera_facing", "1") }) { Text("Фронтальная") }
        }
        Text(
            "По умолчанию — основная камера. Настройка применяется при съёмке фото оборудования.",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )

        Spacer(Modifier.height(4.dp))
        Text("Съёмка фото на промышленных ТСД", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(
                checked = (values["photo_system_cam"] ?: "0") == "1",
                onCheckedChange = { put("photo_system_cam", if (it) "1" else "0") }
            )
            Text("Снимать через системную камеру", fontSize = 12.sp)
        }
        Text(
            "Снимок делает системное приложение камеры — надёжнее всего там, где встроенная " +
                "камера вызывает зависания (Urovo DT500UHF и подобные ТСД).",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(
                checked = (values["photo_compat_shot"] ?: "0") == "1",
                onCheckedChange = { put("photo_compat_shot", if (it) "1" else "0") }
            )
            Text("Съёмка с экрана (совместимость)", fontSize = 12.sp)
        }
        Text(
            "Кадр берётся из превью без системного снимка (ImageCapture). Помогает, если " +
                "встроенная камера делает снимок с ошибкой.",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )

        Spacer(Modifier.height(4.dp))
        Text("Камера в сканере", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val scanFacing = values["scan_camera_facing"] ?: "0"
            if (scanFacing == "0") Button(onClick = { put("scan_camera_facing", "0") }) { Text("Основная") }
            else OutlinedButton(onClick = { put("scan_camera_facing", "0") }) { Text("Основная") }
            if (scanFacing == "1") Button(onClick = { put("scan_camera_facing", "1") }) { Text("Фронтальная") }
            else OutlinedButton(onClick = { put("scan_camera_facing", "1") }) { Text("Фронтальная") }
        }

        Spacer(Modifier.height(4.dp))
        Text("Режим считывания штрихкода", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(
                checked = (values["scan_barcode_tap"] ?: "0") == "1",
                onCheckedChange = { put("scan_barcode_tap", if (it) "1" else "0") }
            )
            Text("Цикл чтения по тапу", fontSize = 13.sp)
        }
        Text(
            "Выключено — камера читает непрерывно. Включено — чтение начинается тапом по кадру " +
                "и длится 6 секунд (как снимок в режиме «Текст»).",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )
        Text(
            "Код вне зоны не принимается, а значение подтверждается двумя одинаковыми чтениями — " +
                "это снижает ложные срабатывания.",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )

        Spacer(Modifier.height(4.dp))
        Text("Поиск по справочнику", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(
                checked = (values["search_mode"] ?: Util.SEARCH_SOFT) == Util.SEARCH_HARD,
                onCheckedChange = { put("search_mode", if (it) Util.SEARCH_HARD else Util.SEARCH_SOFT) }
            )
            Text("Жёсткий поиск", fontSize = 13.sp)
        }
        Text(
            "Выключено (мягкий) — сначала точное совпадение, затем вхождение части значения. " +
                "Включено (жёсткий) — только полное совпадение. Это основная настройка: " +
                "чекбокс «Жёсткий» на экранах поиска и сканера лишь быстро переключает её.",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )
        Text("Столбцы поиска (до 3, порядок важен)", fontSize = 12.sp, color = Color(0xFF8FA6C4))
        (0..2).forEach { index ->
            val key = searchCols.getOrNull(index)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${index + 1}.", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                OutlinedButton(onClick = { slotMenu = index }) {
                    Text(if (key == null) "не выбран" else Util.searchColumnLabel(key), fontSize = 12.sp)
                }
                if (key != null) {
                    TextButton(onClick = { setSlot(index, null) }) {
                        Text("убрать", fontSize = 11.sp, color = Color(0xFFFF8A95))
                    }
                }
            }
        }
        Text(
            "Поиск идёт по включённым столбцам в этом порядке. В окне поиска столбцы можно " +
                "выключить тапом по чипу — набор запоминается и действует во всей программе, " +
                "включая «Сбор данных».",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )

        Spacer(Modifier.height(4.dp))
        Text("Контроль полноты данных", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(
                checked = (values[Completeness.KEY_STRICT] ?: "0") == "1",
                onCheckedChange = { put(Completeness.KEY_STRICT, if (it) "1" else "0") }
            )
            Text("Запретить формирование реестра при неполных карточках", fontSize = 13.sp)
        }
        Text(
            "Взведено — реестр на отправку не формируется, пока в карточках не заполнены " +
                "обязательные поля чек-листа (и обязательные фото этого чек-листа). " +
                "Снято — реестр формируется с предупреждением: " +
                "приложение перечислит неполные карточки, тап по карточке открывает её на дозаполнение.",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )

        Spacer(Modifier.height(4.dp))
        Text("Связка «вендор → модель → состояние»", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        val chainMode = values[Completeness.KEY_CHAIN] ?: Completeness.CHAIN_CONFIG
        listOf(
            Completeness.CHAIN_CONFIG to "По настройкам чек-листа",
            Completeness.CHAIN_ON to "Требовать всегда",
            Completeness.CHAIN_OFF to "Не требовать",
        ).forEach { (mode, label) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.RadioButton(
                    selected = chainMode == mode,
                    onClick = { put(Completeness.KEY_CHAIN, mode) }
                )
                Text(label, fontSize = 13.sp)
            }
        }
        Text(
            "Настройка приоритетнее конфигурации. «По настройкам чек-листа» — связка обязательна, " +
                "только если в чек-листе поля «Производитель» и «Модель» помечены обязательными. " +
                "Остальные поля и фото проверяются строго по конфигурации чек-листа выбранного типа.",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )

        Spacer(Modifier.height(4.dp))
        Text("Звуки", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(
                checked = (values["sound_camera"] ?: "1") != "0",
                onCheckedChange = { put("sound_camera", if (it) "1" else "0") }
            )
            Text("Щелчок камеры при съёмке", fontSize = 13.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Checkbox(
                checked = (values["sound_scanner"] ?: "1") != "0",
                onCheckedChange = { put("sound_scanner", if (it) "1" else "0") }
            )
            Text("Сигнал при успешном сканировании", fontSize = 13.sp)
        }

        Spacer(Modifier.height(4.dp))
        Text("Место хранения рабочих файлов", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(
            run {
                val uriText = values["work_dir_uri"]
                if (uriText.isNullOrBlank()) "Внутренняя память приложения"
                else runCatching {
                    val id = android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(uriText))
                    id.substringAfterLast(':').ifBlank { id }
                }.getOrDefault("Выбранная папка")
            },
            fontSize = 13.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { dirPicker.launch(null) }) { Text("Выбрать папку", fontSize = 12.sp) }
            if (!values["work_dir_uri"].isNullOrBlank()) {
                OutlinedButton(onClick = {
                    Util.saveSetting(context, "work_dir_uri", "")
                    values = Util.settings(context)
                }) { Text("Сбросить", fontSize = 12.sp) }
            }
        }
        Text(
            "Сформированные пакеты (ZIP) и сохранённые таблицы «Сбор данных» дополнительно " +
                "записываются в эту папку. Фото и база остаются во внутренней памяти приложения.",
            fontSize = 11.sp, color = Color(0xFF8FA6C4)
        )

        Button(
            onClick = {
                Util.saveSettings(context, values)
                store.log("settings", "Обновлены настройки приложения")
                saved = true
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Сохранить") }
        if (saved) Text("Сохранено", color = Color(0xFF7CFFC4), fontSize = 13.sp)
    }

    // выбор столбца для позиции поиска
    val slot = slotMenu
    if (slot != null) {
        AlertDialog(
            onDismissRequest = { slotMenu = null },
            title = { Text("Столбец ${slot + 1} поиска") },
            text = {
                Column(Modifier.height(420.dp).verticalScroll(rememberScrollState())) {
                    Util.SEARCH_FIELD_KEYS.forEach { key ->
                        Text(
                            Util.searchColumnLabel(key),
                            fontSize = 14.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { setSlot(slot, key) }
                                .padding(vertical = 10.dp)
                        )
                    }
                    if (searchCols.getOrNull(slot) != null) {
                        Text(
                            "Убрать из поиска",
                            fontSize = 14.sp, color = Color(0xFFFF8A95),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { setSlot(slot, null) }
                                .padding(vertical = 10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { slotMenu = null }) { Text("Закрыть") }
            }
        )
    }
}

@Composable
private fun LogTab(store: Store) {
    var refresh by remember { mutableStateOf(0) }
    val events = remember(refresh) { store.events(200) }
    val df = SimpleDateFormat("dd.MM HH:mm", Locale("ru"))

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Протокол событий", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { refresh++ }) { Text("Обновить", fontSize = 12.sp) }
        }
        if (events.isEmpty()) Text("Пока пусто.", fontSize = 13.sp, color = Color(0xFF8FA6C4))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(events) { (ts, kind, msg) ->
                Text("${df.format(Date(ts))}  [$kind]  $msg", fontSize = 11.sp, color = Color(0xFFB6C6DA))
            }
        }
    }
}
