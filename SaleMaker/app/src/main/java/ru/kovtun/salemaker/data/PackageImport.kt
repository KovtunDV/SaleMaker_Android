package ru.kovtun.salemaker.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/**
 * Приём пакетов справочников АПК (схема 1.0, пакеты без manifest).
 *
 * Два типа пакетов определяются по составу ZIP:
 *  - `service_update` — `config.yaml` + `template.xlsx` (+ `reference.xlsx`, `price_reference.xlsx`,
 *    необязательные `checklist_templates.yaml` и `template_foto/`);
 *  - `spr_obor` — один файл `spr_obor.xlsx` (6 колонок справочника оборудования).
 *
 * Плюс третий, дополнительный пункт — приём произвольной таблицы (`.xlsx`/`.csv`) в базу
 * как таблицы «Сбора данных».
 *
 * Все проверки и разбор выполняются ДО применения; при любой ошибке данные не меняются.
 */
class ImportException(message: String) : Exception(message)

object PackageImport {

    enum class Kind(val raw: String, val label: String) {
        SERVICE_UPDATE("service_update", "Обновление служебных справочников"),
        SPR_OBOR("spr_obor", "Справочник оборудования"),
        TABLE("table", "Произвольная таблица"),
    }

    /** Результат проверки пакета — то, что показывается пользователю до применения. */
    data class Info(
        val kind: Kind,
        val zipName: String,
        val copy: File,
        val files: List<String>,
        val configText: String = "",
        val configCity: String = "",
        val configVersion: String = "",
        val templateHeaders: List<List<String>> = emptyList(),
        val hasChecklists: Boolean = false,
        val templates: List<Store.ModelTemplate> = emptyList(),
        /** Имена файлов фотографий шаблонов внутри ZIP (`template_foto/...`). */
        val photoFiles: List<String> = emptyList(),
        val refColumns: List<String> = emptyList(),
        val referenceRows: Int = 0,
        val priceRows: List<Store.PriceRow> = emptyList(),
        val sprRows: List<RefRow> = emptyList(),
        val tableColumns: List<String> = emptyList(),
        val tableRows: List<List<String>> = emptyList(),
    ) {
        val title: String get() = kind.label
        val summaryRows: Int
            get() = when (kind) {
                Kind.SERVICE_UPDATE -> priceRows.size
                Kind.SPR_OBOR -> sprRows.size
                Kind.TABLE -> tableRows.size
            }
    }

    /** Итог применения пакета. */
    data class Report(
        val kind: Kind,
        val zipName: String,
        val kitId: String,
        val configReplaced: Boolean = false,
        val templateRows: Int = 0,
        val templates: Int = 0,
        val referenceAction: String = "",
        val referenceRows: Int = 0,
        val priceRows: Int = 0,
        val tableName: String = "",
        val tableRows: Int = 0,
        val tableColumns: Int = 0,
        val warnings: List<String> = emptyList(),
    ) {
        fun summary(): String = buildString {
            append(kind.label)
            if (configReplaced) append(" · config.yaml обновлён")
            if (templateRows > 0) append(" · строк шапки шаблона: $templateRows")
            if (templates > 0) append(" · шаблонов моделей: $templates")
            if (referenceAction.isNotBlank()) append(" · справочник: $referenceAction ($referenceRows стр.)")
            if (priceRows > 0) append(" · цен: $priceRows")
            if (tableName.isNotBlank()) {
                append(" · таблица «$tableName»: $tableRows стр., $tableColumns столбц.")
            }
        }
    }

    private val SERVICE_REQUIRED = listOf("config.yaml", "template.xlsx", "reference.xlsx", "price_reference.xlsx")
    private const val SPR_FILE = "spr_obor.xlsx"

    /** Обязательные колонки справочника цен — строго в этом порядке. */
    val PRICE_COLUMNS = listOf(
        "Наименование", "Вендор", "Модель", "Состояние ТМЦ", "Начальная цена реализации",
    )

    /** Обязательные колонки справочника оборудования. */
    val SPR_COLUMNS = listOf(
        "Номер по п/п на устройстве", "Тип оборудования", "Серийный номер",
        "Инв.номер", "Наименование в РИТА", "ОС (на балансе/Внесистемный учет)",
    )

    // ------------------------------------------------------------------ проверка

    /** Проверяет пакет и разбирает его во временные структуры. Данные не меняются. */
    suspend fun inspect(
        context: Context,
        store: Store,
        uri: Uri,
        kind: Kind,
    ): Info = withContext(Dispatchers.IO) {
        val name = CheckLoader.displayName(context, uri).ifBlank { "package.zip" }
        val copy = File(context.cacheDir, "import-${System.currentTimeMillis()}.${ext(name)}")
        context.contentResolver.openInputStream(uri)?.use { input ->
            copy.outputStream().use { input.copyTo(it) }
        } ?: throw ImportException("Не удалось прочитать файл")

        try {
            if (kind == Kind.TABLE) return@withContext inspectTable(copy, name)
            val zip = openZip(copy)
            zip.use { z ->
                val files = z.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
                if (files.isEmpty()) throw ImportException("Архив пуст")
                checkZipSlip(files)
                val detected = detect(files)
                    ?: throw ImportException(
                        "Неизвестный пакет: нет ни «$SPR_FILE», ни «config.yaml» + «template.xlsx»"
                    )
                if (detected != kind) {
                    throw ImportException(
                        "Выбран пункт «${kind.label}», а в архиве пакет «${detected.label}»"
                    )
                }
                when (detected) {
                    Kind.SERVICE_UPDATE -> inspectServiceUpdate(context, store, z, name, copy, files)
                    Kind.SPR_OBOR -> inspectSprObor(z, name, copy, files)
                    Kind.TABLE -> error("не используется")
                }
            }
        } catch (e: Exception) {
            copy.delete()
            throw e
        }
    }

    internal fun detect(files: List<String>): Kind? {
        if (files.any { it == SPR_FILE || it.endsWith("/$SPR_FILE") }) return Kind.SPR_OBOR
        val hasConfig = files.any { it == "config.yaml" || it.endsWith("/config.yaml") }
        val hasTemplate = files.any { it == "template.xlsx" || it.endsWith("/template.xlsx") }
        return if (hasConfig && hasTemplate) Kind.SERVICE_UPDATE else null
    }

    internal fun checkZipSlip(names: List<String>) {
        names.forEach { n ->
            if (n.startsWith("/") || n.contains("..") || Regex("^[A-Za-z]:").containsMatchIn(n)) {
                throw ImportException("Недопустимый путь внутри архива: $n")
            }
        }
    }

    private fun openZip(file: File): ZipFile =
        runCatching { ZipFile(file) }.getOrElse {
            throw ImportException("Архив повреждён или это не ZIP: ${it.message}")
        }

    private suspend fun inspectServiceUpdate(
        context: Context,
        store: Store,
        zip: ZipFile,
        zipName: String,
        copy: File,
        files: List<String>,
    ): Info {
        SERVICE_REQUIRED.forEach { need ->
            if (files.none { it == need || it.endsWith("/$need") }) {
                throw ImportException("В пакете нет обязательного файла $need")
            }
        }
        val configText = readText(zip, "config.yaml")
        val config = runCatching { ConfigParser.parse(configText) }.getOrElse {
            throw ImportException("Не удалось разобрать config.yaml: ${it.message}")
        }
        val templateHeaders = readTemplateHeaders(zip, config)
        val priceRows = readPriceRows(extract(zip, "price_reference.xlsx"))
        if (priceRows.isEmpty()) throw ImportException("Справочник цен пуст")
        val refColumns = readFirstRow(extract(zip, "reference.xlsx"))
        if (refColumns.isEmpty()) throw ImportException("reference.xlsx: нет строки заголовков")
        val templates = if (files.any { it == "checklist_templates.yaml" }) {
            readTemplates(context, zip)
        } else {
            emptyList()
        }
        return Info(
            kind = Kind.SERVICE_UPDATE,
            zipName = zipName,
            copy = copy,
            files = files,
            configText = configText,
            configCity = "",
            configVersion = "",
            templateHeaders = templateHeaders,
            hasChecklists = files.any { it == "checklist_templates.yaml" },
            templates = templates,
            refColumns = refColumns,
            referenceRows = store.activeKit()?.let { store.referenceCount(it.id) } ?: 0,
            priceRows = priceRows,
        )
    }

    private fun inspectSprObor(
        zip: ZipFile,
        zipName: String,
        copy: File,
        files: List<String>,
    ): Info {
        val rows = readSprRows(extract(zip, SPR_FILE))
        if (rows.isEmpty()) throw ImportException("spr_obor.xlsx: нет строк справочника")
        return Info(
            kind = Kind.SPR_OBOR,
            zipName = zipName,
            copy = copy,
            files = files,
            refColumns = SPR_COLUMNS,
            sprRows = rows,
        )
    }

    private fun inspectTable(file: File, name: String): Info {
        val (columns, rows) = readAnyTable(file, name)
        if (columns.isEmpty()) throw ImportException("В таблице нет строки заголовков")
        if (rows.isEmpty()) throw ImportException("В таблице нет строк данных")
        return Info(
            kind = Kind.TABLE,
            zipName = name,
            copy = file,
            files = emptyList(),
            tableColumns = columns,
            tableRows = rows,
        )
    }

    // ------------------------------------------------------------------ применение

    /** Применяет уже проверенный пакет. Все изменения — в одной транзакции. */
    suspend fun apply(
        context: Context,
        store: Store,
        info: Info,
        listName: String = "",
    ): Report = withContext(Dispatchers.IO) {
        val report = try {
            when (info.kind) {
                Kind.SERVICE_UPDATE -> applyServiceUpdate(context, store, info)
                Kind.SPR_OBOR -> applySprObor(store, info)
                Kind.TABLE -> applyTable(context, info, listName)
            }
        } catch (e: Exception) {
            throw ImportException("Пакет не применён: ${e.message}")
        }
        store.log("import", "Принят пакет ${info.zipName}: ${report.summary()}")
        info.copy.delete()
        report
    }

    private fun applyServiceUpdate(context: Context, store: Store, info: Info): Report {
        val active = store.activeKit()
        val kitId = active?.id ?: UUID.randomUUID().toString()
        val kitDir = File(context.filesDir, "kits/$kitId").apply { mkdirs() }
        File(kitDir, "config.yaml").writeText(info.configText, Charsets.UTF_8)
        // шаблон реестра и фотографии шаблонов — из того же ZIP
        val templates = runCatching {
            ZipFile(info.copy).use { zip ->
                val entry = zip.entries().asSequence().firstOrNull { it.name == "template.xlsx" }
                if (entry != null) zip.getInputStream(entry).use { input ->
                    File(kitDir, KitImporter.TEMPLATE_SRC).outputStream().use { input.copyTo(it) }
                }
                attachTemplatePhotos(zip, info.photoFiles, kitDir, info.templates)
            }
        }.getOrDefault(info.templates)

        // справочник: заменяем только если на устройстве его нет (строк нет)
        val existingRows = active?.let { store.referenceCount(it.id) } ?: 0
        val keepReference = active != null && existingRows > 0
        val referenceAction = if (keepReference) "сохранён" else "создан пустой"

        store.transaction { db ->
            if (active != null) {
                store.updateKit(
                    db = db,
                    id = kitId,
                    configYaml = info.configText,
                    dir = kitDir.absolutePath,
                    rows = if (keepReference) existingRows else 0,
                    packageType = info.kind.raw,
                    packageLabel = info.kind.label,
                    refColumns = if (keepReference) active.refColumns else info.refColumns,
                    refEmpty = !keepReference,
                    templateHeaders = info.templateHeaders,
                )
                if (!keepReference) store.clearReference(kitId)
                store.insertPrices(db, kitId, info.priceRows)
                if (templates.isNotEmpty()) store.insertModelTemplates(db, kitId, templates)
            } else {
                store.putKit(
                    db = db,
                    id = kitId,
                    meta = KitMeta(
                        kitId = "service_update",
                        city = info.configCity,
                        configYaml = info.configText,
                        dir = kitDir.absolutePath,
                        rows = 0,
                        packageType = info.kind.raw,
                        packageLabel = info.kind.label,
                        refColumns = info.refColumns,
                        refEmpty = true,
                        templateHeaders = info.templateHeaders,
                    ),
                )
                store.insertPrices(db, kitId, info.priceRows)
                if (templates.isNotEmpty()) store.insertModelTemplates(db, kitId, templates)
            }
        }
        return Report(
            kind = info.kind,
            zipName = info.zipName,
            kitId = kitId,
            configReplaced = true,
            templateRows = info.templateHeaders.size,
            templates = templates.size,
            referenceAction = referenceAction,
            referenceRows = if (keepReference) existingRows else 0,
            priceRows = info.priceRows.size,
        )
    }

    private fun applySprObor(store: Store, info: Info): Report {
        val active = store.activeKit()
        val kitId = active?.id ?: UUID.randomUUID().toString()
        store.transaction { db ->
            if (active != null) {
                store.clearReference(kitId)
                store.insertReference(db, kitId, info.sprRows)
                store.updateKit(
                    db = db,
                    id = kitId,
                    configYaml = store.activeKitYaml().orEmpty(),
                    dir = active.dir,
                    rows = info.sprRows.size,
                    packageType = info.kind.raw,
                    packageLabel = info.kind.label,
                    refColumns = SPR_COLUMNS,
                    refEmpty = false,
                    templateHeaders = active.templateHeaders,
                )
            } else {
                store.putKit(
                    db = db,
                    id = kitId,
                    meta = KitMeta(
                        kitId = "spr_obor",
                        city = "",
                        configYaml = "",
                        dir = "",
                        rows = info.sprRows.size,
                        packageType = info.kind.raw,
                        packageLabel = info.kind.label,
                        refColumns = SPR_COLUMNS,
                        refEmpty = false,
                        templateHeaders = emptyList(),
                    ),
                )
                store.insertReference(db, kitId, info.sprRows)
            }
        }
        return Report(
            kind = info.kind,
            zipName = info.zipName,
            kitId = kitId,
            referenceAction = "заменён",
            referenceRows = info.sprRows.size,
        )
    }

    private fun applyTable(context: Context, info: Info, listName: String): Report {
        val name = listName.trim().ifBlank {
            info.zipName.substringBeforeLast('.').ifBlank { "Импорт ${System.currentTimeMillis()}" }
        }
        val saved = DataLists.save(
            context,
            DataList(
                id = DataList.newId(),
                name = name,
                columns = info.tableColumns,
                rows = info.tableRows,
                sourceFile = info.zipName,
                kitId = "table-import",
                importedAt = System.currentTimeMillis(),
            ),
        )
        return Report(
            kind = info.kind,
            zipName = info.zipName,
            kitId = "",
            tableName = saved.name,
            tableRows = info.tableRows.size,
            tableColumns = info.tableColumns.size,
        )
    }

    // ------------------------------------------------------------------ чтение файлов

    private fun readText(zip: ZipFile, name: String): String {
        val entry = zip.entries().asSequence().firstOrNull { it.name == name || it.name.endsWith("/$name") }
            ?: throw ImportException("В пакете нет файла $name")
        return zip.getInputStream(entry).use { String(it.readBytes(), Charsets.UTF_8) }
    }

    private fun extract(zip: ZipFile, name: String): File {
        val entry = zip.entries().asSequence().firstOrNull { it.name == name || it.name.endsWith("/$name") }
            ?: throw ImportException("В пакете нет файла $name")
        val out = File.createTempFile("imp-", "-$name")
        zip.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
        out.deleteOnExit()
        return out
    }

    /** Все строки листа «Справочник» (или первого листа), обрезанные по краям. */
    fun readRows(file: File): List<List<String>> = runCatching {
        val sheets = XlsxReader.sheetNames(file)
        val sheet = sheets.firstOrNull { it.equals("Справочник", ignoreCase = true) }
            ?: sheets.firstOrNull() ?: return emptyList()
        val rows = ArrayList<List<String>>()
        var maxCols = 0
        XlsxReader.read(file, sheet) { _, cells ->
            if (cells.isEmpty()) return@read
            maxCols = maxOf(maxCols, (cells.keys.maxOrNull() ?: 0) + 1)
            val list = ArrayList<String>(maxCols)
            for (i in 0 until maxCols) list.add(cells[i]?.trim() ?: "")
            rows.add(list)
        }
        // выравниваем все строки по максимальному числу колонок и убираем пустые в конце
        rows.map { row -> List(maxCols) { i -> row.getOrElse(i) { "" } } }
            .dropLastWhile { r -> r.all { it.isBlank() } }
    }.getOrElse { throw ImportException("Не удалось прочитать ${file.name}: ${it.message}") }

    private fun readFirstRow(file: File): List<String> =
        readRows(file).firstOrNull()?.filter { it.isNotBlank() } ?: emptyList()

    private fun readTemplateHeaders(zip: ZipFile, config: ConfigParser.Config): List<List<String>> {
        val rows = readRows(extract(zip, "template.xlsx"))
        if (rows.isEmpty()) return emptyList()
        val count = RegistryHeader.headerRowCount(config.template.startRow).coerceAtMost(rows.size)
        return rows.take(count)
    }

    /** Цены: 5 обязательных колонок в указанном порядке. */
    fun readPriceRows(file: File): List<Store.PriceRow> = priceRowsFrom(readRows(file))

    /** Чистый разбор цен (без чтения Excel) — проверяется в тестах. */
    internal fun priceRowsFrom(rows: List<List<String>>): List<Store.PriceRow> {
        if (rows.isEmpty()) throw ImportException("price_reference.xlsx пуст")
        val header = rows.first()
        val need = PRICE_COLUMNS
        val actual = header.take(need.size)
        if (actual.size < need.size || actual.zip(need).any { (a, b) -> !a.equals(b, ignoreCase = true) }) {
            throw ImportException(
                "price_reference.xlsx: ожидаются колонки ${need.joinToString(", ")}, " +
                    "найдено: ${header.joinToString(", ").ifBlank { "—" }}"
            )
        }
        val out = ArrayList<Store.PriceRow>()
        val seen = HashSet<String>()
        rows.drop(1).forEach { row ->
            val name = row.getOrElse(0) { "" }
            val vendor = row.getOrElse(1) { "" }
            val model = row.getOrElse(2) { "" }
            val condition = row.getOrElse(3) { "" }
            val price = row.getOrElse(4) { "" }
            if (name.isBlank() && vendor.isBlank() && model.isBlank()) return@forEach
            val key = listOf(vendor, model, condition).joinToString("|") { it.lowercase() }
            if (!seen.add(key)) return@forEach
            out.add(Store.PriceRow(vendor = vendor, model = model, condition = condition, price = price, name = name))
        }
        return out
    }

    /** Справочник оборудования: 6 колонок. */
    fun readSprRows(file: File): List<RefRow> = sprRowsFrom(readRows(file))

    /** Чистый разбор справочника (без чтения Excel) — проверяется в тестах. */
    internal fun sprRowsFrom(rows: List<List<String>>): List<RefRow> {
        if (rows.isEmpty()) throw ImportException("spr_obor.xlsx пуст")
        val header = rows.first()
        val need = SPR_COLUMNS
        val actual = header.take(need.size)
        if (actual.size < need.size || actual.zip(need).any { (a, b) -> !a.equals(b, ignoreCase = true) }) {
            throw ImportException(
                "spr_obor.xlsx: ожидаются колонки ${need.joinToString(", ")}, " +
                    "найдено: ${header.joinToString(", ").ifBlank { "—" }}"
            )
        }
        // «Наименование в SAP» — отдельная колонка, если она есть в книге
        val sapIdx = header.indexOfFirst { it.trim().equals("Наименование в SAP", ignoreCase = true) }
        val out = ArrayList<RefRow>()
        rows.drop(1).forEach { row ->
            val values = List(need.size) { i -> row.getOrElse(i) { "" } }
            if (values.all { it.isBlank() }) return@forEach
            out.add(
                RefRow(
                    pp = values[0],
                    type = values[1],
                    serial = values[2],
                    inv = values[3],
                    name = values[4],
                    nameSap = if (sapIdx >= 0) row.getOrElse(sapIdx) { "" } else "",
                    os = values[5],
                    cost = "",
                    date = "",
                    place = "",
                    act = "",
                )
            )
        }
        return out
    }

    /** Произвольная таблица: .xlsx или .csv. */
    fun readAnyTable(file: File, name: String = file.name): Pair<List<String>, List<List<String>>> {
        val rows = if (name.endsWith(".csv", ignoreCase = true)) {
            val table = Csv.parse(file.readText(Charsets.UTF_8), ';')
            buildList {
                if (table.headers.isNotEmpty()) add(table.headers)
                addAll(table.rows)
            }
        } else {
            readRows(file)
        }
        if (rows.isEmpty()) return emptyList<String>() to emptyList()
        val header = rows.first().map { it.trim() }.toMutableList()
        header.forEachIndexed { i, v -> if (v.isBlank()) header[i] = "Столбец ${i + 1}" }
        val body = rows.drop(1)
            .filter { r -> r.any { it.isNotBlank() } }
            .map { r -> List(header.size) { i -> r.getOrElse(i) { "" } } }
        return header to body
    }

    private fun readTemplates(context: Context, zip: ZipFile): List<Store.ModelTemplate> {
        val text = readText(zip, "checklist_templates.yaml")
        val options = LoaderOptions().apply {
            maxAliasesForCollections = 2000
            codePointLimit = 256 * 1024 * 1024
        }
        val root = runCatching { Yaml(SafeConstructor(options)).load<Map<String, Any?>>(text) }
            .getOrNull() ?: return emptyList()
        val list = (root["templates"] as? List<*>) ?: return emptyList()
        val out = ArrayList<Store.ModelTemplate>()
        list.forEach { item ->
            val m = item as? Map<*, *> ?: return@forEach
            val type = (m["equipment_type"] as? String).orEmpty()
            val model = (m["model"] as? String).orEmpty()
            if (model.isBlank()) return@forEach
            val fields = LinkedHashMap<String, String>()
            (m["fields"] as? Map<*, *>)?.forEach { (k, v) ->
                if (k != null) fields[k.toString()] = v?.toString().orEmpty()
            }
            out.add(
                Store.ModelTemplate(
                    model = model,
                    type = type,
                    fields = fields,
                    condition = (m["condition"] as? String).orEmpty(),
                    price = (m["initial_price"] as? String)?.trim('"').orEmpty(),
                    photos = emptyList(),
                )
            )
        }
        return out
    }

    private fun ext(name: String): String =
        name.substringAfterLast('.', "zip").lowercase().let { if (it == "xlsx" || it == "csv") it else "zip" }
    /** Номер слота из имени файла `template_foto/<тип>_<модель>_<слот>.jpg`. */
    internal fun photoSlot(fileName: String, type: String, model: String): Int? {
        val base = fileName.substringAfterLast('/').substringBeforeLast('.').trim()
        if (base.isEmpty()) return null
        val cut = base.lastIndexOf('_')
        if (cut <= 0) return null
        val slot = base.substring(cut + 1).toIntOrNull() ?: return null
        if (slot < 1) return null
        val prefix = base.substring(0, cut)
        val want = normName(type) + normName(model)
        if (want.isEmpty()) return null
        val got = normName(prefix)
        // имя могло быть урезано — принимаем совпадение по началу
        return when {
            got == want -> slot
            got.endsWith(normName(model)) && normName(model).isNotEmpty() -> slot
            want.startsWith(got) && got.length >= 6 -> slot
            else -> null
        }
    }

    /** Нормализация для сравнения имён: только буквы/цифры в нижнем регистре. */
    private fun normName(value: String): String =
        buildString { value.lowercase().forEach { if (it.isLetterOrDigit()) append(it) } }

    /** Переносит фото шаблонов из `template_foto/` в каталог комплекта и привязывает к слотам. */
    private fun attachTemplatePhotos(
        zip: ZipFile,
        entries: List<String>,
        kitDir: File,
        templates: List<Store.ModelTemplate>,
    ): List<Store.ModelTemplate> {
        if (templates.isEmpty() || entries.isEmpty()) return templates
        val photoDir = File(kitDir, "model_photos").apply { mkdirs() }
        val byModel = LinkedHashMap<String, MutableList<Store.TemplatePhoto>>()
        entries.forEach { name ->
            val lower = name.lowercase()
            if (!(lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png"))) return@forEach
            val template = templates.firstOrNull { photoSlot(name, it.type, it.model) != null } ?: return@forEach
            val slot = photoSlot(name, template.type, template.model) ?: return@forEach
            val entry = zip.getEntry(name) ?: return@forEach
            val target = File(photoDir, "ref_${template.model.hashCode()}_$slot.jpg")
            runCatching {
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
            }
            if (target.exists() && target.length() > 0) {
                byModel.getOrPut(template.model) { ArrayList() }
                    .add(Store.TemplatePhoto(slot, target.absolutePath))
            }
        }
        if (byModel.isEmpty()) return templates
        return templates.map { t -> byModel[t.model]?.let { t.copy(photos = it.toList()) } ?: t }
    }

}
