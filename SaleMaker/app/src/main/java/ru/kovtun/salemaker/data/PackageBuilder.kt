package ru.kovtun.salemaker.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Формирование пакета реестра: XLSX по шаблону + фото + CSV/JSON в ZIP. */
class PackageBuilder(private val context: Context, private val store: Store) {

    data class Result(val file: File, val rows: Int, val photos: Int, val bytes: Long)

    suspend fun build(
        kit: KitInfo,
        registry: Registry,
        records: List<Record>,
        settings: Map<String, String>,
        onProgress: (String) -> Unit,
    ): Result = withContext(Dispatchers.IO) {
        val config = kit.config
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
        val city = settings["city_ctx"]?.takeIf { it.isNotBlank() } ?: kit.city
        val base = packageBaseName(config, settings, city, stamp)
        val work = File(context.cacheDir, "pkg_$stamp").apply { mkdirs() }
        val photosDir = File(work, "photos").apply { mkdirs() }

        onProgress("Формирование XLSX")
        val headers = templateHeaderRows(kit, config)
        val columnCount = maxOf(
            headers.maxOfOrNull { it.size } ?: 0,
            config.checklists.values.maxOfOrNull { it.startColumn + it.fields.size } ?: 0,
            70
        )

        val resolver = ColumnResolver(headers, config, config.template.headerRow)
        // в шапку копируются ВСЕ строки шаблона до start_row (при header_row=1 и start_row=3 —
        // первые две строки), названия столбцов берутся из строки header_row
        val rows = ArrayList(RegistryHeader.headerBlock(headers, config.template.startRow, columnCount))
        val headerCount = rows.size

        var photoCount = 0
        records.forEach { rec ->
            val row = MutableList(columnCount) { "" }

            fun put(prefix: String, value: String) {
                val idx = resolver.find(prefix)
                if (idx >= 0 && idx < columnCount) row[idx] = value
            }
            fun putExact(column: String?, value: String) {
                val idx = resolver.byLetter(column)
                if (idx >= 0 && idx < columnCount) row[idx] = value
            }

            // «Наименование в SAP»: если справочник даёт значение SAP-колонки — берём её
            // (даже пустую, как задано в column_mapping конфига); иначе — введённое в карточке.
            val refRow = store.findReference(kit.id, rec.serial, true).firstOrNull()
            val sapMapped = config.columnMapping.any {
                it.refName.equals("Наименование в SAP", ignoreCase = true)
            }
            val sapValue = if (refRow != null && sapMapped) refRow.nameSap else rec.name
            put("Номер по п/п", rec.pp)
            put("Тип оборудования", rec.type)
            put("Серийный номер", rec.serial)
            put("Наименование в SAP", sapValue)
            put("Инв.номер", rec.inv)

            // постоянные данные (semantic) — по именам колонок шаблона
            config.semantics.forEach { sem ->
                val value = settings[sem.key].orEmpty()
                if (value.isNotEmpty()) {
                    val idx = resolver.find(sem.templateColumn ?: sem.label)
                    if (idx >= 0) row[idx] = value else putExact(sem.excelColumn, value)
                }
            }

            // поля из справочника по column_mapping
            val ref = store.findReference(kit.id, rec.serial, true).firstOrNull()
            if (ref != null) {
                config.columnMapping.forEach { cm ->
                    val value = when (cm.refName) {
                        "Дата ввода в эксплуатацию" -> ref.date
                        "ОС (на балансе/Внесистемный учет)" -> ref.os
                        "Акт УИ" -> ref.act
                        "Местонахождение" -> ref.place
                        "Остаточная стоимость" -> ref.cost
                        "Инв.номер" -> ref.inv
                        else -> ""
                    }
                    if (value.isNotEmpty()) {
                        val idx = resolver.find(cm.templateColumn ?: cm.refName)
                        if (idx >= 0) row[idx] = value else putExact(cm.excelColumn, value)
                    }
                }
            }

            // состояние ТМЦ и начальная цена (колонки P и Q шаблона)
            putExact(config.price.templateConditionCol, rec.condition)
            putExact(config.price.templatePriceCol, rec.price)

            // чек-лист — подряд с checklist_start_column
            val checklist = config.checklistFor(rec.type)
            if (checklist != null) {
                checklist.fields.forEachIndexed { i, field ->
                    val idx = checklist.startColumn - 1 + i
                    if (idx in 0 until columnCount) row[idx] = rec.checklist[field.id].orEmpty()
                }
            }

            // фотографии: колонки шаблона берём из чек-листа этого типа, если он их задаёт
            config.photoSlotsFor(rec.type).forEach { slot ->
                val photo = rec.photos[slot.slot] ?: return@forEach
                val cellValue = if (config.apk.photoCellMode == "fullpath") "photos/${photo.file}" else photo.file
                putExact(slot.excelColumn, cellValue)
                val src = File(store.photoDir(context, registry.id), photo.file)
                if (src.exists()) {
                    src.copyTo(File(photosDir, photo.file), overwrite = true)
                    photoCount++
                }
            }

            rows.add(row)
        }

        val xlsx = File(work, "$base.xlsx")
        XlsxWriter.write(xlsx, rows, headerRows = headerCount, widths = List(columnCount) { 16 })

        if (config.apk.packageIncludeCsv) {
            onProgress("Формирование CSV")
            val csv = StringBuilder("\ufeff")
            csv.append("Серийный номер;Номер по п/п;Тип;Наименование;Инв.номер;Чек-лист;Фото\r\n")
            records.forEach { rec ->
                val cl = rec.checklist.entries.joinToString("; ") { "${it.key}=${it.value}" }.replace("\"", "\"\"")
                val ph = rec.photos.values.joinToString(",") { it.file }
                csv.append(listOf(rec.serial, rec.pp, rec.type, rec.name, rec.inv, cl, ph).joinToString(";") { "\"$it\"" })
                csv.append("\r\n")
            }
            File(work, "$base.csv").writeText(csv.toString(), Charsets.UTF_8)
        }

        if (config.apk.packageIncludeJson) {
            val arr = JSONArray()
            records.forEach { rec ->
                arr.put(JSONObject().apply {
                    put("serial", rec.serial)
                    put("pp", rec.pp)
                    put("type", rec.type)
                    put("name", rec.name)
                    put("inv", rec.inv)
                    put("checklist", JSONObject(rec.checklist as Map<*, *>))
                    put("photos", JSONObject().apply {
                        rec.photos.forEach { (slot, p) -> put(slot.toString(), p.file) }
                    })
                })
            }
            File(work, "$base.json").writeText(arr.toString(1), Charsets.UTF_8)
        }

        onProgress("Упаковка")
        val out = File(context.cacheDir, "$base.zip")
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun add(file: File, name: String) {
                if (!file.exists()) return
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            add(xlsx, "$base.xlsx")
            if (config.apk.packageIncludeCsv) add(File(work, "$base.csv"), "$base.csv")
            if (config.apk.packageIncludeJson) add(File(work, "$base.json"), "$base.json")
            photosDir.listFiles()?.forEach { add(it, "photos/${it.name}") }
        }

        work.deleteRecursively()
        copyToWorkDir(out)
        Result(out, records.size, photoCount, out.length())
    }

    /** Копия пакета в выбранную пользователем папку (SAF). */
    private fun copyToWorkDir(file: File) {
        val uriText = Util.settings(context)["work_dir_uri"] ?: return
        runCatching {
            val tree = android.net.Uri.parse(uriText)
            val resolver = context.contentResolver
            val rootId = android.provider.DocumentsContract.getTreeDocumentId(tree)
            val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
            val target = android.provider.DocumentsContract.createDocument(
                resolver, parent, "application/zip", file.name
            ) ?: return@runCatching
            resolver.openOutputStream(target)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
        }
    }

    /**
     * Имя пакета по правилам `config.yaml` → `package.name_columns`:
     * элемент, совпадающий с названием (или ключом) поля настроек, заменяется его значением;
     * иначе элемент переносится в имя буквально (например, `pdo_kv2`).
     * В конец добавляется дата-время.
     */
    private fun packageBaseName(
        config: ConfigParser.Config,
        settings: Map<String, String>,
        city: String,
        stamp: String,
    ): String {
        val columns = config.packageCfg.nameColumns
        if (columns.isEmpty()) return sanitize("Реестр_${city}_$stamp")
        val semantics = config.semantics
        val parts = ArrayList<String>()
        columns.forEach { raw ->
            val key = raw.trim()
            if (key.isEmpty()) return@forEach
            val sem = semantics.firstOrNull {
                it.label.equals(key, ignoreCase = true) || it.key.equals(key, ignoreCase = true)
            }
            val value = when {
                sem != null -> settings[sem.key].orEmpty().trim()
                key.equals("Город", ignoreCase = true) -> city
                key.contains("дата", ignoreCase = true) || key.contains("время", ignoreCase = true) -> stamp
                else -> key          // произвольный префикс, например pdo_kv2
            }
            if (value.isNotEmpty()) parts.add(value)
        }
        val base = if (parts.isEmpty()) "Реестр_$city" else parts.joinToString("_")
        return sanitize(base + "_" + stamp)
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().trim('.')

    /**
     * Строки шапки шаблона реестра:
     * 1) сам шаблон XLSX из пакета (`config.template.path`), строки 1..`start_row`−1;
     * 2) иначе сохранённые строки `registry_template.csv` (все, не только первая);
     * 3) иначе однострочный заголовок из каталога комплекта.
     */
    private fun templateHeaderRows(kit: KitInfo, config: ConfigParser.Config): List<List<String>> {
        val wanted = (config.template.startRow - 1).coerceAtLeast(1)
        val src = File(kit.dir, KitImporter.TEMPLATE_SRC)
        if (src.exists()) {
            // раскладка по номеру строки: пустые строки шаблона тоже копируются
            val byRow = HashMap<Int, List<String>>()
            runCatching {
                val sheetCfg = config.template.sheet.trim()
                val sheetName = sheetCfg.toIntOrNull()
                    ?.let { index -> XlsxReader.sheetNames(src).getOrNull(index) }
                    ?: sheetCfg.ifBlank { null }
                XlsxReader.read(src, sheetName) { row, cells ->
                    if (row in 1..wanted) {
                        val max = (cells.keys.maxOrNull() ?: -1) + 1
                        byRow[row] = List(max) { cells[it] ?: "" }
                    }
                }
            }
            if (byRow.isNotEmpty()) return (1..wanted).map { byRow[it] ?: emptyList() }
        }
        return kit.templateHeaders.ifEmpty { headersFromKitDir(kit) }
    }

    /**
     * Шапка шаблона реестра из каталога комплекта: XLSX (`template_src.xlsx`/`template.xlsx`)
     * либо `registry_template.csv` пакета АПК (все строки, если их несколько).
     */
    private fun headersFromKitDir(kit: KitInfo): List<List<String>> {
        val out = ArrayList<List<String>>()
        val tf = File(kit.dir, "template.xlsx")
        if (tf.exists()) {
            XlsxReader.read(tf) { row, cells ->
                if (row <= 2) {
                    val max = (cells.keys.maxOrNull() ?: -1) + 1
                    out.add(List(max) { cells[it] ?: "" })
                }
            }
        }
        if (out.isEmpty()) {
            val csv = File(kit.dir, "registry_template.csv")
            if (csv.exists()) {
                runCatching {
                    val table = Csv.parse(csv.readText(Charsets.UTF_8))
                    if (table.headers.isNotEmpty()) out.add(table.headers)
                    table.rows.forEach { row -> if (row.any { it.isNotBlank() }) out.add(row) }
                }
            }
        }
        return out.ifEmpty { listOf(emptyList()) }
    }

    /** Сопоставление колонок шаблона по названию (в первую очередь — строка `header_row`). */
    private class ColumnResolver(
        private val headers: List<List<String>>,
        private val config: ConfigParser.Config,
        private val headerRow: Int = 1,
    ) {
        fun find(prefix: String): Int = RegistryHeader.findColumn(headers, headerRow, prefix)

        fun byLetter(column: String?): Int {
            if (column.isNullOrBlank()) return -1
            return XlsxReader.columnIndex(column.trim().uppercase() + "1")
        }
    }
}
