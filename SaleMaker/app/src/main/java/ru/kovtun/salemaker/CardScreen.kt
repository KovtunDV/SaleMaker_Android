package ru.kovtun.salemaker

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import ru.kovtun.salemaker.data.Completeness
import ru.kovtun.salemaker.data.ConfigParser
import ru.kovtun.salemaker.data.KitInfo
import ru.kovtun.salemaker.data.PhotoFile
import ru.kovtun.salemaker.data.Record
import ru.kovtun.salemaker.data.Registry
import ru.kovtun.salemaker.data.Store
import ru.kovtun.salemaker.data.Util
import java.io.File
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardScreen(
    store: Store,
    kit: KitInfo?,
    registry: Registry?,
    recordId: String?,
    cameraGranted: Boolean,
    requestCamera: () -> Unit,
    onBack: () -> Unit,
    onScanSerial: () -> Unit,
) {
    val context = LocalContext.current
    val config = kit?.config

    var rec by remember {
        mutableStateOf(
            recordId?.let { id -> store.record(id) }?.let { loaded ->
                // файлы могли быть удалены — не показываем слот как заполненный
                val dir = store.photoDir(context, loaded.registry)
                loaded.photos.keys.toList().forEach { slot ->
                    val name = loaded.photos[slot]?.file ?: return@forEach
                    if (!File(dir, name).exists()) {
                        loaded.photos.remove(slot)
                        store.deletePhoto(loaded.id, slot)
                    }
                }
                loaded
            } ?: Record(
                id = UUID.randomUUID().toString(),
                registry = registry?.id ?: "",
                serial = "", pp = "", type = "", name = "", inv = "",
            )
        )
    }
    var tick by remember { mutableStateOf(0) }
    var showTypePicker by remember { mutableStateOf(false) }
    var valuePickerField by remember { mutableStateOf<ConfigParser.Field?>(null) }
    var pendingSlot by remember { mutableStateOf<Int?>(null) }
    var tmpFile by remember { mutableStateOf<File?>(null) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var showDelete by remember { mutableStateOf(false) }
    var showTemplates by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf<String?>(null) }
    var viewPhoto by remember { mutableStateOf<Int?>(null) }
    var applyTemplatePhotos by remember { mutableStateOf(true) }
    var saveTemplateWithPhotos by remember { mutableStateOf(true) }
    var pendingPhotos by remember { mutableStateOf<List<Pair<Int, String>>>(emptyList()) }
    var cascadeHint by remember { mutableStateOf("") }
    var templateConfirm by remember { mutableStateOf<ru.kovtun.salemaker.data.Store.ModelTemplate?>(null) }
    var templateName by remember { mutableStateOf("") }
    var savedWarnings by remember { mutableStateOf<List<String>?>(null) }
    // снимок последнего сохранённого состояния (карты копируются, иначе изменения фото не видны)
    fun snapshotOf(r: Record) = r.copy(
        checklist = LinkedHashMap(r.checklist),
        photos = LinkedHashMap(r.photos),
    )
    var savedSnapshot by remember { mutableStateOf(snapshotOf(rec)) }
    var showUnsaved by remember { mutableStateOf(false) }
    // существующая запись: серийный номер не редактируется (только удаление записи)
    val isNew = recordId == null
    var serialLocked by remember { mutableStateOf(false) }
    var templateNotice by remember { mutableStateOf<String?>(null) }
    var cameraFacing by remember {
        mutableStateOf(Util.settings(context)["photo_camera_facing"]?.toIntOrNull() ?: 0)  // 0 — основная
    }

    var captureSlot by remember { mutableStateOf<Int?>(null) }

    fun acceptCapture(slot: Int, file: File) {
        if (!file.exists()) return
        val name = Util.photoName(rec.serial, slot)
        val dir = store.photoDir(context, rec.registry)
        val dst = File(dir, name)
        val size = Util.compressToLimit(file, dst, config?.apk?.photoMaxSizeKb ?: 200)
        if (size > 0) {
            rec.photos[slot] = PhotoFile(slot, name, size)
            if (recordId != null) store.saveRecord(rec)
            tick++
        }
    }

    // съёмка через системное приложение камеры (надёжный путь для промышленных ТСД)
    var sysSlot by remember { mutableStateOf<Int?>(null) }
    var sysFile by remember { mutableStateOf<File?>(null) }
    val systemCamLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val slot = sysSlot
        val file = sysFile
        sysSlot = null
        sysFile = null
        if (res.resultCode == Activity.RESULT_OK && slot != null && file != null) {
            if (file.exists() && file.length() > 0) {
                acceptCapture(slot, file)
            } else {
                errors = listOf("Системная камера не сохранила снимок")
            }
        }
    }

    fun capture(slot: Int) {
        if (!cameraGranted) {
            errors = listOf("Нет доступа к камере — разрешите его в системном запросе и повторите")
            requestCamera()
            return
        }
        if (rec.serial.isBlank()) {
            errors = listOf("Сначала укажите серийный номер — по нему формируется имя файла")
            return
        }
        // в настройках включена съёмка через системную камеру
        if (Util.settings(context)["photo_system_cam"] == "1") {
            val file = File(context.cacheDir, "sys-${System.currentTimeMillis()}.jpg")
            val launched = runCatching {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                sysSlot = slot
                sysFile = file
                systemCamLauncher.launch(intent)
            }.isSuccess
            if (!launched) {
                sysSlot = null
                sysFile = null
                errors = listOf("Системная камера недоступна на этом устройстве")
            }
            return
        }
        val f = File(context.cacheDir, "cap-${System.currentTimeMillis()}.jpg")
        tmpFile = f
        pendingSlot = slot
        captureSlot = slot
    }

    fun applyPendingPhotos() {
        if (rec.serial.isBlank() || pendingPhotos.isEmpty()) return
        val dir = store.photoDir(context, rec.registry)
        pendingPhotos.forEach { (slot, path) ->
            val src = File(path)
            if (src.exists()) {
                val dst = File(dir, Util.photoName(rec.serial, slot))
                runCatching {
                    src.copyTo(dst, overwrite = true)
                    rec.photos[slot] = PhotoFile(slot, dst.name, dst.length())
                }
            }
        }
        pendingPhotos = emptyList()
        tick++
    }

    fun disabledTemplates(): Set<String> =
        (Util.settings(context)["disabled_kit_templates"] ?: "")
            .split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun isTemplateEnabled(model: String): Boolean = model !in disabledTemplates()

    // ---------------------------------------------------------- связка вендор-модель-состояние

    /** Цена по текущей связке из прайса (пусто — пары нет в прайсе). */
    fun priceForLink(): String {
        val vendor = rec.checklist["manufacturer"].orEmpty()
        val model = rec.checklist["model"].orEmpty()
        if (vendor.isBlank() || model.isBlank() || rec.condition.isBlank()) return ""
        return runCatching { store.priceFor(vendor, model, rec.condition) }.getOrDefault("")
    }

    /** Цена не редактируется: всегда пересчитывается по связке (fallback — шаблон/прежнее значение). */
    fun syncPrice(fallback: String = "") {
        val next = priceForLink().ifBlank { fallback }
        if (next != rec.price) rec = rec.copy(price = next)
    }

    fun modelAvailable(vendor: String, model: String): Boolean {
        if (vendor.isBlank()) {
            return store.allTemplateModels().any { it.equals(model, ignoreCase = true) }
        }
        return store.priceModelsForType(rec.type, vendor).any { it.equals(model, ignoreCase = true) }
    }

    fun conditionAvailable(vendor: String, model: String, condition: String): Boolean {
        if (vendor.isBlank() || model.isBlank()) return false
        return store.conditions(vendor, model).any { it.equals(condition, ignoreCase = true) }
    }

    /**
     * Перепроверка цепочки после смены любого параметра: модель должна быть доступна вендору,
     * состояние — паре вендор+модель. Недоступное значение сбрасывается, цена пересчитывается.
     */
    fun recheckChain(): List<String> {
        val notes = ArrayList<String>()
        val vendor = rec.checklist["manufacturer"].orEmpty()
        val model = rec.checklist["model"].orEmpty()
        if (model.isNotBlank() && !modelAvailable(vendor, model)) {
            rec.checklist.remove("model")
            rec = rec.copy(condition = "")
            notes.add("Модель «$model» недоступна для вендора «$vendor» — выбор сброшен")
        }
        val modelNow = rec.checklist["model"].orEmpty()
        if (rec.condition.isNotBlank() && !conditionAvailable(vendor, modelNow, rec.condition)) {
            val cond = rec.condition
            rec = rec.copy(condition = "")
            notes.add("Состояние «$cond» недоступно для выбранной модели — сброшено")
        }
        syncPrice()
        return notes
    }

    fun applySavedTemplate(t: ru.kovtun.salemaker.data.Templates.Entry) {
        rec.checklist.clear()
        rec.checklist.putAll(t.values)
        if (t.type.isNotBlank() && rec.type.isBlank()) rec = rec.copy(type = t.type)
        // состояние из шаблона; цена не редактируется — берётся по связке, шаблон лишь запасной вариант
        if (t.condition.isNotBlank()) rec = rec.copy(condition = t.condition)
        syncPrice(fallback = t.price)
        if (applyTemplatePhotos && t.photos.isNotEmpty()) {
            pendingPhotos = t.photos.map { it.first to it.second }
            applyPendingPhotos()
        }
        cascadeHint = buildString {
            append("Применён шаблон «${t.name}»")
            if (t.condition.isNotBlank()) append(" · состояние: ${t.condition}")
        }
        tick++
    }

    fun applyTemplateNow(tpl: ru.kovtun.salemaker.data.Store.ModelTemplate) {
        rec.checklist["model"] = tpl.model
        if (rec.type.isBlank() && tpl.type.isNotBlank()) rec = rec.copy(type = tpl.type)
        tpl.fields.forEach { (k, v) -> if (k != "model" && v.isNotBlank()) rec.checklist[k] = v }
        if (tpl.condition.isNotBlank()) rec = rec.copy(condition = tpl.condition)
        syncPrice(fallback = tpl.price)
        pendingPhotos = if (applyTemplatePhotos) tpl.photos.map { it.slot to it.file } else emptyList()
        applyPendingPhotos()
        cascadeHint = "Применён шаблон «${tpl.model}»" +
            if (pendingPhotos.isNotEmpty()) " (эталонные фото — после ввода серийного номера)" else ""
        tick++
    }

    /**
     * Модель выбрана: состояние подставляется только если в прайсе оно одно,
     * иначе предлагаем выбрать из доступных. Цена всегда следует за связкой.
     */
    fun applyPriceOnly(model: String) {
        val vendor = rec.checklist["manufacturer"].orEmpty()
        // состояние могло остаться от прежней модели — проверяем доступность
        if (rec.condition.isNotBlank() && !conditionAvailable(vendor, model, rec.condition)) {
            rec = rec.copy(condition = "")
        }
        val conds = store.conditions(vendor, model)
        val auto = ru.kovtun.salemaker.data.CardLink.autoCondition(conds)
        when {
            auto != null -> {
                rec = rec.copy(condition = auto)
                cascadeHint = ""
            }
            ru.kovtun.salemaker.data.CardLink.needChoice(conds) -> {
                // несколько состояний — не угадываем, предлагаем выбрать
                rec = rec.copy(condition = "")
                picker = "condition"
                cascadeHint = "Доступно состояний: ${conds.size} — выберите нужное"
            }
            else -> cascadeHint = "В прайсе нет состояний для этой связки"
        }
        syncPrice()
        tick++
    }

    fun applyModel(model: String) {
        rec.checklist["model"] = model
        // состояние относится к прежней модели: выбираем заново (или подставится единственное)
        rec = rec.copy(condition = "")
        val typeNorm = { v: String -> v.trim().lowercase().replace('ё', 'е') }
        val tpl = store.modelTemplate(model)?.takeIf {
            (rec.type.isBlank() || typeNorm(it.type) == typeNorm(rec.type)) &&
                isTemplateEnabled(it.model) && it.fields.isNotEmpty()
        }
        if (tpl != null) {
            templateConfirm = tpl      // спрашиваем подтверждение, молча не применяем
            tick++
            return
        }
        applyPriceOnly(model)
    }

    LaunchedEffect(rec.serial) { applyPendingPhotos() }

    val checklist = config?.checklistFor(rec.type)
    val _tick = tick  // подписка на изменения чек-листа и фото

    /** Сохранение карточки. [thenLeave] — выйти после сохранения (неполноту показываем предупреждением). */
    fun doSave(thenLeave: Boolean) {
        val regId = rec.registry.ifBlank { registry?.id.orEmpty() }
        val dup = if (rec.serial.isNotBlank() && regId.isNotBlank())
            store.findBySerial(regId, rec.serial) else null
        if (dup != null && dup.id != rec.id) {
            errors = listOf("Номер ${rec.serial} уже есть в реестре (${dup.type}) — дубль не сохраняется")
            showUnsaved = false
            return
        }
        // сохраняем как есть, проверка заполненности — уже после сохранения
        // если наименование не заполнено — берём из справочника («Наименование в РИТА»)
        if (rec.name.isBlank() && rec.serial.isNotBlank() && regId.isNotBlank()) {
            val refName = store.findReference(regId, rec.serial, true).firstOrNull()?.name.orEmpty()
            if (refName.isNotBlank()) rec = rec.copy(name = refName)
        }
        rec = rec.copy(updatedAt = System.currentTimeMillis())
        store.saveRecord(rec)
        store.log("record", "Сохранена запись ${rec.serial}")
        errors = emptyList()
        savedSnapshot = snapshotOf(rec)
        val chain = Completeness.chainRequired(Completeness.chainMode(context), config, rec.type)
        val missing = validate(rec, config, checklist, chain)
        if (thenLeave) {
            if (missing.isEmpty()) onBack() else savedWarnings = missing
        } else if (missing.isNotEmpty()) {
            savedWarnings = missing
        }
    }

    /** Выход с проверкой несохранённых изменений. */
    fun attemptLeave() {
        if (rec != savedSnapshot) showUnsaved = true else onBack()
    }

    androidx.activity.compose.BackHandler { attemptLeave() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (recordId == null) "Новая запись" else "Запись") },
            navigationIcon = { TextButton(onClick = { attemptLeave() }) { Text("Назад") } }
        )
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(12.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // серийный номер: в созданной записи не редактируется — только двойной тап
            // показывает предупреждение (изменить нельзя, можно только удалить запись)
            OutlinedTextField(
                value = rec.serial,
                onValueChange = { if (isNew) { rec = rec.copy(serial = it); errors = emptyList() } },
                label = { Text("Серийный номер *") },
                singleLine = true,
                readOnly = !isNew,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (isNew) Modifier else Modifier.onDoubleTapOnly { serialLocked = true })
            )
            if (isNew) {
                OutlinedButton(onClick = onScanSerial, modifier = Modifier.fillMaxWidth()) {
                    Text("Сканировать номер")
                }
            }


            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Тип оборудования", fontSize = 13.sp, color = Color(0xFF8FA6C4), modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { showTypePicker = true }) {
                    Text(
                        rec.type.ifBlank { "Выбрать" }, fontSize = 13.sp,
                        // пустой тип подсвечивается жёлтым, как остальные незаполненные значения
                        color = if (rec.type.isBlank()) Color(0xFFFFB86B) else Color.Unspecified
                    )
                }
            }

            val refInfo = remember(rec.serial, kit?.id) {
                if (rec.serial.isBlank() || kit == null) emptyList()
                else store.findReference(kit.id, rec.serial, true)
            }.firstOrNull()
            // наименование оборудования — из справочника (колонка «Наименование в РИТА»),
            // если в справочнике пусто — из самой записи
            val equipmentName = refInfo?.name?.takeIf { it.isNotBlank() } ?: rec.name
            if (equipmentName.isNotBlank()) {
                Text(equipmentName, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            refInfo?.let { r ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (r.cost.isNotBlank()) Text("Остаточная стоимость: ${r.cost}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    if (r.place.isNotBlank()) Text("Местонахождение: ${r.place}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    if (r.os.isNotBlank()) Text("На балансе: ${r.os}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    if (r.date.isNotBlank()) Text("Ввод в эксплуатацию: ${r.date}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                }
            }
            val details = listOfNotNull(
                rec.pp.takeIf { it.isNotBlank() }?.let { "п/п $it" },
                rec.inv.takeIf { it.isNotBlank() }?.let { "инв. $it" },
            ).joinToString(" · ")
            if (details.isNotBlank()) Text(details, fontSize = 12.sp, color = Color(0xFF8FA6C4))

            val vendorValue = rec.checklist["manufacturer"].orEmpty()
            val modelValue = rec.checklist["model"].orEmpty()
            val linkComplete = vendorValue.isNotBlank() && modelValue.isNotBlank() && rec.condition.isNotBlank()
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF11202F))) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Вендор → модель → состояние (обязательно)", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                // модель и вендор выбираются только после типа оборудования
                                if (rec.type.isBlank()) {
                                    errors = listOf("Сначала выберите тип оборудования")
                                } else {
                                    picker = "vendor"
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                vendorValue.ifBlank { "Вендор" }, fontSize = 11.sp,
                                color = if (vendorValue.isBlank()) Color(0xFFFFB86B) else Color.Unspecified
                            )
                        }
                        OutlinedButton(
                            onClick = { picker = "model" },
                            modifier = Modifier.weight(1f)
                        ) {
                            val modelHint = when {
                                modelValue.isNotBlank() -> modelValue
                                rec.type.isBlank() && vendorValue.isBlank() -> "Мои шаблоны — выбрать"
                                rec.type.isNotBlank() && vendorValue.isBlank() -> "Шаблоны — выбрать"
                                else -> "Модель"
                            }
                            Text(
                                modelHint, fontSize = 10.sp, maxLines = 1,
                                color = if (modelValue.isBlank()) Color(0xFFFFB86B) else Color.Unspecified
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { picker = "condition" },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                rec.condition.ifBlank { "Состояние" }, fontSize = 11.sp,
                                color = if (rec.condition.isBlank()) Color(0xFFFFB86B) else Color.Unspecified
                            )
                        }
                        // цена не редактируется: вычисляется по связке из прайса
                        Text(
                            if (rec.price.isNotBlank()) "Цена из прайса: ${rec.price}"
                            else if (linkComplete) "В прайсе нет цены"
                            else "Цена: —",
                            fontSize = 11.sp,
                            color = if (rec.price.isNotBlank()) Color(0xFF7CFFC4) else Color(0xFF8FA6C4),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (!linkComplete) {
                        Text(
                            "Связка не заполнена — карточка будет считаться неполной",
                            fontSize = 10.sp, color = Color(0xFFFFB86B)
                        )
                    }
                    if (cascadeHint.isNotBlank()) {
                        Text(cascadeHint, fontSize = 11.sp, color = Color(0xFF4CFFB0))
                    }
                }
            }

            if (checklist == null) {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF2A1E12))) {
                    Text(
                        "Для типа «${rec.type.ifBlank { "не выбран" }}» не настроен чек-лист.",
                        Modifier.padding(12.dp), color = Color(0xFFFFC78A), fontSize = 13.sp
                    )
                }
            } else {
                Text("Чек-лист: ${checklist.name}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                checklist.fields.filter { it.id != "manufacturer" && it.id != "model" }.forEach { field ->
                    val value = rec.checklist[field.id].orEmpty()
                    val missingRequired = field.required && value.isBlank()
                    val fieldBg = if (missingRequired) Color(0xFF3A1520) else Color.Transparent
                    val fieldShape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
                    when {
                        field.type == "bool" -> Column(
                            Modifier.background(fieldBg, fieldShape).padding(4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = value.equals("Да", true) || value == "true",
                                    onCheckedChange = { rec.checklist[field.id] = if (it) "Да" else "Нет"; tick++ }
                                )
                                Text(field.label + if (field.required) " *" else "", fontSize = 14.sp)
                            }
                            OutlinedTextField(
                                value = value,
                                onValueChange = { rec.checklist[field.id] = it; tick++ },
                                placeholder = { Text("или впишите значение") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        field.values.isNotEmpty() -> Column(
                            Modifier.background(fieldBg, fieldShape).padding(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(field.label + if (field.required) " *" else "", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(
                                    value = value,
                                    onValueChange = { rec.checklist[field.id] = it; tick++ },
                                    placeholder = { Text("Выбрать или ввести") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(onClick = { valuePickerField = field }) { Text("Список") }
                            }
                        }

                        else -> OutlinedTextField(
                            value = value,
                            modifier = Modifier.fillMaxWidth().background(fieldBg, fieldShape),
                            onValueChange = { rec.checklist[field.id] = it; tick++ },
                            label = { Text(field.label + if (field.required) " *" else "") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (field.type == "number") KeyboardType.Number else KeyboardType.Text
                            )
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Фотографии", fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = {
                        cameraFacing = if (cameraFacing == 1) 0 else 1
                        Util.saveSetting(context, "photo_camera_facing", cameraFacing.toString())
                    }
                ) { Text(if (cameraFacing == 1) "Камера: фронт" else "Камера: тыл", fontSize = 10.sp) }
            }
            // слоты и подсказки берём из выбранного чек-листа, если он их задаёт
            val checklistSlots = checklist?.photoSlots.orEmpty()
            val slots = if (checklistSlots.isNotEmpty()) checklistSlots
            else config?.photoSlots ?: emptyList()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                slots.chunked(3).forEach { rowSlots ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowSlots.forEach { slot ->
                            val photo = rec.photos[slot.slot]
                            val required = slot.required
                            val color = when {
                                photo != null -> Color(0xFF4CFFB0)
                                required -> Color(0xFFFF5C6C)
                                else -> Color(0xFF3A4759)
                            }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(92.dp)
                                    .background(Color(0xFF121A26), RoundedCornerShape(10.dp))
                                    .border(2.dp, color, RoundedCornerShape(10.dp))
                                    .clickable {
                                        if (photo == null) capture(slot.slot) else viewPhoto = slot.slot
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("${slot.slot}", fontWeight = FontWeight.Bold, color = color)
                                    Text(
                                        when {
                                            photo != null -> "${Util.humanBytes(photo.size)} · нажмите"
                                            // подсказка из photo_slots выбранного чек-листа
                                            slot.hint.isNotBlank() -> slot.hint
                                            required -> "обязательно"
                                            else -> "нет"
                                        },
                                        fontSize = 9.sp, color = color,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        maxLines = 2
                                    )
                                }
                            }
                        }
                        repeat(3 - rowSlots.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }

            if (errors.isNotEmpty()) {
                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF3A1520))) {
                    Column(Modifier.padding(10.dp)) {
                        errors.forEach { Text("• $it", color = Color(0xFFFF9AA8), fontSize = 12.sp) }
                    }
                }
            }

            OutlinedButton(onClick = { showTemplates = true }, modifier = Modifier.fillMaxWidth()) {
                Text("Сохранить шаблон чек-листа")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { doSave(thenLeave = true) },
                    modifier = Modifier.weight(1f)
                ) { Text("Сохранить") }

                if (recordId != null) {
                    OutlinedButton(onClick = { showDelete = true }, modifier = Modifier.weight(1f)) {
                        Text("Удалить", color = Color(0xFFFF8A95))
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    // изменения не сохранены — спрашиваем перед выходом
    if (showUnsaved) {
        AlertDialog(
            onDismissRequest = { showUnsaved = false },
            title = { Text("Изменения не сохранены", fontSize = 16.sp) },
            text = {
                Text(
                    "В запись внесены изменения. Сохранить их перед выходом?",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showUnsaved = false
                    doSave(thenLeave = true)
                }) { Text("Сохранить") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showUnsaved = false }) { Text("Отмена", fontSize = 12.sp) }
                    TextButton(onClick = {
                        showUnsaved = false
                        onBack()
                    }) { Text("Выйти без сохранения", color = Color(0xFFFF8A95), fontSize = 12.sp) }
                }
            }
        )
    }

    // попытка изменить серийный номер созданной записи
    if (serialLocked) {
        AlertDialog(
            onDismissRequest = { serialLocked = false },
            title = { Text("Серийный номер", fontSize = 16.sp) },
            text = {
                Text(
                    "Запрещено изменять серийный номер в созданной записи, только удаление.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    serialLocked = false
                    if (recordId != null) showDelete = true
                }) { Text("Удалить запись", color = Color(0xFFFF8A95)) }
            },
            dismissButton = {
                TextButton(onClick = { serialLocked = false }) { Text("Закрыть") }
            }
        )
    }
    if (showTypePicker) {
        val types = config?.equipmentTypes?.ifEmpty { config.checklists.keys.toList() } ?: emptyList()
        AlertDialog(
            onDismissRequest = { showTypePicker = false },
            title = { Text("Тип оборудования") },
            text = {
                Column(Modifier.height(320.dp).verticalScroll(rememberScrollState())) {
                    types.forEach { t ->
                        Text(
                            t, Modifier.fillMaxWidth().clickable {
                                rec = rec.copy(type = t)
                                rec.checklist.clear()
                                config?.checklistFor(t)?.fields?.forEach { f ->
                                    if (!f.default.isNullOrBlank()) rec.checklist[f.id] = f.default
                                }
                                showTypePicker = false
                                tick++
                            }.padding(12.dp),
                            fontSize = 15.sp
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTypePicker = false }) { Text("Закрыть") } }
        )
    }

    val slotToShoot = captureSlot
    val shootFile = tmpFile
    if (slotToShoot != null && shootFile != null) {
        PhotoCaptureScreen(
            outputFile = shootFile,
            initialFacing = cameraFacing,
            onCaptured = { file ->
                acceptCapture(slotToShoot, file)
                captureSlot = null
                pendingSlot = null
                tmpFile = null
            },
            onCancel = {
                captureSlot = null
                pendingSlot = null
                tmpFile = null
            }
        )
        return
    }

    picker?.let { kind ->
        val vendor = rec.checklist["manufacturer"].orEmpty()
        val aliases = config?.checklistFor(rec.type)?.aliases ?: emptyList()
        val items = when (kind) {
            "vendor" -> store.vendorsForType(rec.type, aliases)
            "model" -> {
                if (vendor.isBlank()) {
                    val typeNorm = rec.type.trim().lowercase().replace('ё', 'е')
                    val saved = ru.kovtun.salemaker.data.Templates.list(context)
                        .filter { rec.type.isBlank() || it.type.trim().lowercase().replace('ё', 'е') == typeNorm }
                        .map { "★ ${it.name}" }
                    // только включённые шаблоны выбранного типа
                    val disabled = disabledTemplates()
                    saved + store.templateModelsForType(rec.type, aliases).filter { it !in disabled }
                } else {
                    store.priceModelsForType(rec.type, vendor)
                }
            }
            else -> if (vendor.isBlank()) emptyList() else store.conditions(vendor, rec.checklist["model"].orEmpty())
        }
        AlertDialog(
            onDismissRequest = { picker = null },
            title = {
                Text(
                    when (kind) {
                        "vendor" -> "Вендор"
                        "model" -> "Модель"
                        else -> "Состояние ТМЦ"
                    }
                )
            },
            text = {
                if (items.isEmpty()) {
                    Text(
                        when (kind) {
                            "condition" -> "Сначала выберите вендора и модель"
                            "model" -> if (vendor.isBlank())
                                "Нет доступных шаблонов для типа «${rec.type.ifBlank { "не выбран" }}»"
                            else "У этого вендора нет моделей выбранного типа"
                            else -> "Для этого типа нет вендоров в справочнике цен"
                        }
                    )
                } else {
                    LazyColumn(Modifier.height(420.dp)) {
                        items(items) { value ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    when (kind) {
                                        "vendor" -> {
                                            rec.checklist["manufacturer"] = value
                                            // модель могла принадлежать другому вендору — перепроверяем цепочку
                                            val notes = recheckChain()
                                            cascadeHint = notes.joinToString("\n").ifBlank {
                                                "Вендор изменён — связка перепроверена"
                                            }
                                            picker = null
                                        }
                                        "model" -> {
                                            if (value.startsWith("★ ")) {
                                                ru.kovtun.salemaker.data.Templates.list(context)
                                                    .firstOrNull { it.name == value.removePrefix("★ ") }
                                                    ?.let { applySavedTemplate(it) }
                                                picker = null
                                            } else {
                                                applyModel(value)
                                                // если у модели несколько состояний, applyModel уже
                                                // открыл окно выбора — его нельзя закрывать
                                                if (picker != "condition") picker = null
                                            }
                                        }
                                        else -> {
                                            rec = rec.copy(condition = value)
                                            syncPrice()
                                            picker = null
                                        }
                                    }
                                    tick++
                                }.padding(vertical = 10.dp)
                            ) { Text(value, fontSize = 14.sp) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picker = null }) { Text("Закрыть") } }
        )
    }

    valuePickerField?.let { field ->
        AlertDialog(
            onDismissRequest = { valuePickerField = null },
            title = { Text(field.label) },
            text = {
                Column(Modifier.height(360.dp).verticalScroll(rememberScrollState())) {
                    field.values.forEach { v ->
                        Text(
                            v, Modifier.fillMaxWidth().clickable {
                                rec.checklist[field.id] = v
                                valuePickerField = null
                                tick++
                            }.padding(10.dp), fontSize = 14.sp
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { valuePickerField = null }) { Text("Закрыть") } }
        )
    }

    savedWarnings?.let { missing ->
        AlertDialog(
            onDismissRequest = { savedWarnings = null },
            title = { Text("Запись сохранена") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Запись сохранена, но не всё заполнено:", fontSize = 13.sp)
                    missing.forEach { Text("• $it", fontSize = 12.sp, color = Color(0xFFFFC78A)) }
                }
            },
            confirmButton = {
                TextButton(onClick = { savedWarnings = null }) { Text("Дозаполнить") }
            },
            dismissButton = {
                TextButton(onClick = {
                    savedWarnings = null
                    onBack()
                }) { Text("К списку") }
            }
        )
    }

    templateNotice?.let { text ->
        AlertDialog(
            onDismissRequest = { templateNotice = null },
            title = { Text("Шаблон") },
            text = { Text(text, fontSize = 13.sp) },
            confirmButton = { TextButton(onClick = { templateNotice = null }) { Text("Ок") } }
        )
    }

    templateConfirm?.let { tpl ->
        AlertDialog(
            onDismissRequest = { templateConfirm = null },
            title = { Text("Применить шаблон?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Для модели «${tpl.model}» есть шаблон:", fontSize = 13.sp)
                    Text("Тип: ${tpl.type}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    Text("Полей: ${tpl.fields.size}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    if (tpl.condition.isNotBlank()) Text("Состояние: ${tpl.condition}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    if (tpl.price.isNotBlank()) Text("Цена: ${tpl.price}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    if (tpl.photos.isNotEmpty()) Text("Эталонных фото: ${tpl.photos.size}", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    Text("Применить значения и фото шаблона?", fontSize = 12.sp)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val model = tpl.model
                    templateConfirm = null
                    applyTemplateNow(tpl)
                    tick++
                }) { Text("Применить") }
            },
            dismissButton = {
                TextButton(onClick = {
                    templateConfirm = null
                    cascadeHint = "Указана только модель «${tpl.model}» — шаблон не применён"
                    tick++
                }) { Text("Только модель") }
            }
        )
    }

    viewPhoto?.let { slot ->
        val photo = rec.photos[slot]
        if (photo == null) {
            viewPhoto = null
        } else {
            val file = File(store.photoDir(context, rec.registry), photo.file)
            val bitmap = remember(photo.file) {
                runCatching { android.graphics.BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            }
            AlertDialog(
                onDismissRequest = { viewPhoto = null },
                title = { Text("Фото ${slot}") },
                text = {
                    if (bitmap != null) {
                        androidx.compose.foundation.Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "Фото $slot",
                            modifier = Modifier.fillMaxWidth(),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit
                        )
                    } else {
                        Text("Файл фото не найден: ${photo.file}", fontSize = 12.sp)
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            rec.photos.remove(slot)
                            File(store.photoDir(context, rec.registry), photo.file).delete()
                            store.deletePhoto(rec.id, slot)   // фиксируем сразу, чтобы слот не «воскресал»
                            viewPhoto = null
                            tick++
                        }) { Text("Удалить", color = Color(0xFFFF8A95), fontSize = 12.sp) }
                        TextButton(onClick = {
                            viewPhoto = null
                            capture(slot)
                        }) { Text("Переснять", fontSize = 12.sp) }
                        TextButton(onClick = { viewPhoto = null }) { Text("Закрыть", fontSize = 12.sp) }
                    }
                }
            )
        }
    }

    if (showTemplates) {
        val templates = ru.kovtun.salemaker.data.Templates.list(context)
        AlertDialog(
            onDismissRequest = { showTemplates = false },
            title = { Text("Шаблон чек-листа") },
            text = {
                Column(Modifier.height(440.dp).verticalScroll(rememberScrollState())) {
                    Text("Сохранить текущие значения как шаблон:", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    OutlinedTextField(
                        value = templateName,
                        onValueChange = { templateName = it },
                        placeholder = { Text("Дополнение к названию, например «офисный»") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = saveTemplateWithPhotos,
                            onCheckedChange = { saveTemplateWithPhotos = it },
                            enabled = rec.photos.isNotEmpty()
                        )
                        Text(
                            "Сохранить с фото (${rec.photos.size})",
                            fontSize = 13.sp
                        )
                    }
                    Button(
                        enabled = (templateName.isNotBlank() || rec.checklist["model"].orEmpty().isNotBlank()) &&
                            rec.checklist.isNotEmpty(),
                        onClick = {
                            val model = rec.checklist["model"].orEmpty().trim()
                            val suffix = templateName.trim()
                            // название = модель + дополнение
                            val composed = when {
                                model.isBlank() -> suffix
                                suffix.isBlank() -> model
                                else -> "$model · $suffix"
                            }
                            val existed = ru.kovtun.salemaker.data.Templates.list(context)
                                .any { it.name.equals(composed, ignoreCase = true) }
                            val dir = store.photoDir(context, rec.registry)
                            ru.kovtun.salemaker.data.Templates.save(
                                context = context,
                                name = composed,
                                type = rec.type,
                                values = rec.checklist,
                                withPhotos = saveTemplateWithPhotos && rec.photos.isNotEmpty(),
                                photos = rec.photos.values.map { it.slot to File(dir, it.file) },
                                condition = rec.condition,
                                price = rec.price,
                            )
                            val kitDuplicate = model.isNotBlank() && store.modelTemplate(model) != null
                            if (kitDuplicate) {
                                val updated = disabledTemplates().toMutableSet().apply { add(model) }
                                Util.saveSetting(
                                    context, "disabled_kit_templates", updated.joinToString("\n")
                                )
                            }
                            val msg = buildString {
                                append(if (existed) "Шаблон «$composed» заменён — прежний удалён." else "Шаблон «$composed» сохранён.")
                                if (kitDuplicate) {
                                    append("\nШаблон этой модели из справочника отключён, чтобы не дублировался.")
                                }
                            }
                            store.log("template", msg.replace("\n", " "))
                            templateName = ""
                            showTemplates = false
                            templateNotice = msg
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                    ) { Text("Сохранить шаблон") }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = applyTemplatePhotos,
                            onCheckedChange = { applyTemplatePhotos = it }
                        )
                        Text("Применять фото из шаблона", fontSize = 13.sp)
                    }

                    Text("Шаблоны из справочника (комплект):", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    val kitTemplates = remember { store.kitTemplates() }
                    val disabledNow = disabledTemplates()
                    if (kitTemplates.isEmpty()) {
                        Text("Шаблонов в комплекте нет", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    } else {
                        kitTemplates.forEach { tpl ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = tpl.model !in disabledNow,
                                    onCheckedChange = { on ->
                                        val updated = disabledTemplates().toMutableSet()
                                        if (on) updated.remove(tpl.model) else updated.add(tpl.model)
                                        Util.saveSetting(context, "disabled_kit_templates", updated.joinToString("\n"))
                                        tick++
                                    }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(tpl.model, fontSize = 13.sp)
                                    Text(
                                        buildString {
                                            append(tpl.type.ifBlank { "без типа" })
                                            append(" · полей ${tpl.fields.size}")
                                            if (tpl.photos.isNotEmpty()) append(" · фото ${tpl.photos.size}")
                                        },
                                        fontSize = 11.sp, color = Color(0xFF8FA6C4)
                                    )
                                }
                            }
                        }
                    }

                    Text("Сохранённые шаблоны (применяются кнопкой «Модель»):", fontSize = 12.sp, color = Color(0xFF8FA6C4))
                    if (templates.isEmpty()) {
                        Text("Сохранённых шаблонов нет", fontSize = 13.sp)
                    } else {
                        templates.forEach { t ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(t.name, fontSize = 14.sp)
                                    Text(
                                        buildString {
                                            append(t.type.ifBlank { "без типа" })
                                            append(" · ${t.values.size} полей")
                                            if (t.condition.isNotBlank()) append(" · ${t.condition}")
                                            if (t.price.isNotBlank()) append(" · ${t.price}")
                                            if (t.photos.isNotEmpty()) append(" · фото ${t.photos.size}")
                                            append(" · ${ru.kovtun.salemaker.data.Templates.date(t.createdAt)}")
                                        },
                                        fontSize = 11.sp, color = Color(0xFF8FA6C4)
                                    )
                                }
                                TextButton(onClick = {
                                    val file = ru.kovtun.salemaker.data.Templates.exportZip(context, t)
                                    val uri = FileProvider.getUriForFile(
                                        context, "${context.packageName}.fileprovider", file
                                    )
                                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                        type = "application/zip"
                                        putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(
                                        android.content.Intent.createChooser(send, "Передать шаблон")
                                    )
                                }) { Text("поделиться", fontSize = 10.sp) }
                                TextButton(onClick = {
                                    ru.kovtun.salemaker.data.Templates.delete(context, t.name)
                                    tick++
                                }) { Text("удалить", fontSize = 10.sp, color = Color(0xFFFF8A95)) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTemplates = false }) { Text("Закрыть") } }
        )
    }

    if (showDelete) {
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text("Удалить запись?") },
            text = { Text("Запись и её фотографии будут удалены безвозвратно.") },
            confirmButton = {
                TextButton(onClick = {
                    rec.photos.values.forEach { File(store.photoDir(context, rec.registry), it.file).delete() }
                    store.deleteRecord(rec.id)
                    store.log("record", "Удалена запись ${rec.serial}")
                    showDelete = false
                    onBack()
                }) { Text("Удалить", color = Color(0xFFFF8A95)) }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Отмена") } }
        )
    }
}

private fun validate(
    rec: Record,
    config: ConfigParser.Config?,
    checklist: ConfigParser.Checklist?,
    chainRequired: Boolean,
): List<String> {
    val out = ArrayList<String>()
    if (rec.serial.isBlank()) out.add("Не указан серийный номер")
    if (rec.type.isBlank()) out.add("Не выбран тип оборудования")
    // связка вендор → модель → состояние: по настройке приложения, иначе по конфигурации
    if (chainRequired) {
        if (rec.checklist["manufacturer"].orEmpty().isBlank()) out.add("Не выбран вендор")
        if (rec.checklist["model"].orEmpty().isBlank()) out.add("Не выбрана модель")
        if (rec.condition.isBlank()) out.add("Не выбрано состояние ТМЦ")
    }
    if (config != null) {
        if (checklist != null) {
            checklist.fields
                .filter { it.required && it.id !in Completeness.CHAIN_FIELDS }
                .forEach { f ->
                    if (rec.checklist[f.id].isNullOrBlank()) out.add("Не заполнено: ${f.label}")
                }
        }
        // обязательность фото — строго по чек-листу этого типа оборудования
        config.photoSlotsFor(rec.type).filter { it.required }.forEach { s ->
            if (rec.photos[s.slot] == null) out.add("Нет обязательного фото ${s.slot} (${s.hint})")
        }
    }
    return out
}

/**
 * Двойной тап, который не мешает полю ввода: событие наблюдается в первой фазе
 * и не поглощается, поэтому поле остаётся доступным как обычно.
 */
private fun Modifier.onDoubleTapOnly(onDoubleTap: () -> Unit): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        var lastPress = 0L
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press) {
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
