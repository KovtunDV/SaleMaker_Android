package ru.kovtun.salemaker.data

import android.content.Context
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import ru.kovtun.salemaker.BuildConfig
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile

/**
 * Приёмка пакета АПК (`salemaker.apk-kit/1`, format_version 2).
 *
 * Правила: `docs/APK_PACKAGE_PARSING.md`.
 * - сначала читается и проверяется манифест и контрольные суммы всех файлов ([open]);
 * - изменения применяются единой транзакцией ([apply]) — при ошибке ничего не меняется;
 * - тип пакета определяет сценарий: `service_update`, `reference_only`, `custom_list`, `full`;
 * - обезличенные поля восстанавливаются транспортным паролем (`substitution-v3`).
 */
class KitImporter(private val context: Context, private val store: Store) {

    data class Progress(val stage: String, val done: Int = 0, val total: Int = 0)

    class KitException(message: String) : Exception(message)

    enum class ListMode { NEW, APPEND }

    data class Options(
        val password: String = "",
        /** Произвольный список: новая таблица или дополнение существующей с тем же именем. */
        val listMode: ListMode = ListMode.NEW,
        val listName: String = "",
    )

    /** Итог проверки пакета: показывается оператору до каких-либо изменений. */
    data class Inspection(
        val manifest: ApkManifest,
        val files: List<KitFileSpec>,
        val bytes: Long,
        val needsPassword: Boolean,
        val existingKit: KitInfo?,
        val existingReference: Int,
        val referenceAction: ReferenceAction,
        /** Название таблицы, если в пакете произвольный список. */
        val suggestedListName: String,
        /** Уже сохранённая таблица с таким названием (для «дополнить»). */
        val existingList: DataTables.Entry?,
        val warnings: List<String>,
    )

    data class Report(
        val manifest: ApkManifest,
        val kit: KitInfo?,
        val referenceAction: ReferenceAction,
        val referenceRows: Int,
        val priceRows: Int,
        val templateModels: Int,
        /** Куда сохранён произвольный список: таблица «Сбора данных». */
        val listName: String,
        val listRows: Int,
        val listCols: Int,
        val listTotalRows: Int,
        val listInFolder: Boolean,
        val warnings: List<String>,
    ) {
        /** Краткий текст для журнала и экрана. */
        fun summary(): String = buildString {
            append(manifest.typeLabel)
            append(". Справочник ").append(referenceAction.short)
            if (referenceRows > 0) append(" (" + Util.pluralRows(referenceRows) + ")")
            if (priceRows > 0) append(", цен: $priceRows")
            if (templateModels > 0) append(", шаблонов: $templateModels")
            if (listName.isNotBlank()) {
                append(", в таблицы: «").append(listName).append("» +")
                append(Util.pluralRows(listRows))
                append(" (").append(listCols).append(" колонок, всего ")
                append(Util.pluralRows(listTotalRows)).append(")")
            }
        }
    }

    private var archive: File? = null
    private var manifest: ApkManifest? = null

    // ------------------------------------------------------------------ проверка

    /** Копирует пакет во внутренний кэш, читает манифест и проверяет SHA-256 всех файлов. */
    suspend fun open(uri: Uri, onProgress: (Progress) -> Unit): Inspection = withContext(Dispatchers.IO) {
        onProgress(Progress("Копирование пакета"))
        val dir = File(context.cacheDir, "apk-kit").apply { mkdirs() }
        archive?.delete()
        val tmp = File(dir, "incoming.zip")
        context.contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { out -> input.copyTo(out, 256 * 1024) }
        } ?: throw KitException("Не удалось прочитать файл пакета")

        val parsed = try {
            ZipFile(tmp).use { zip ->
                val entry = zip.getEntry(MANIFEST)
                    ?: throw KitException("В пакете нет manifest.json")
                val text = zip.getInputStream(entry).use { String(it.readBytes(), Charsets.UTF_8) }
                val m = try {
                    ApkManifest.parse(text)
                } catch (e: KitFormatException) {
                    throw KitException(e.message ?: "Некорректный manifest.json")
                }
                verify(zip, m, onProgress)
                m
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }

        try {
            val minVersion = parsed.minAppVersion
            if (minVersion.isNotBlank() && compareVersions(APP_VERSION, minVersion) < 0) {
                throw KitException("Пакет требует версию приложения $minVersion, установлена $APP_VERSION")
            }
            requireFiles(parsed)

            val existing = store.activeKit()
            val existingRows = existing?.let { store.referenceCount(it.id) } ?: 0
            val action = referenceAction(parsed, existingRows)
            if (parsed.needsPassword && parsed.anonymization?.algorithm != "substitution-v3") {
                throw KitException(
                    "Неподдерживаемый алгоритм обезличивания: ${parsed.anonymization?.algorithm} " +
                        "(поддерживается substitution-v3)"
                )
            }

            archive = tmp
            manifest = parsed
            val listFile = registryFile(parsed)
            val suggestedList = if (parsed.has(listFile)) defaultListName(parsed) else ""
            Inspection(
                manifest = parsed,
                files = parsed.files,
                bytes = tmp.length(),
                needsPassword = parsed.needsPassword,
                existingKit = existing,
                existingReference = existingRows,
                referenceAction = action,
                suggestedListName = suggestedList,
                existingList = if (suggestedList.isBlank()) null else DataLists.findByName(context, suggestedList),
                warnings = warningsOf(parsed, existing, existingRows),
            )
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    private fun requireFiles(m: ApkManifest) {
        when (m.type) {
            KitType.CUSTOM_LIST -> {
                val file = registryFile(m)
                if (!m.has(file)) throw KitException("В пакете нет $file — произвольный список нечего принимать")
            }
            else -> {
                if (m.type == KitType.SERVICE_UPDATE || m.type == KitType.FULL) {
                    if (!m.has(CONFIG)) throw KitException("В пакете нет config.yaml")
                }
                val ref = referenceFile(m)
                if (!m.has(ref)) throw KitException("В пакете нет $ref")
            }
        }
    }

    private fun warningsOf(m: ApkManifest, existing: KitInfo?, existingRows: Int): List<String> {
        val out = ArrayList<String>()
        out += m.notes
        if (m.type == KitType.SERVICE_UPDATE && existingRows > 0) {
            out += "Справочник оборудования уже есть (" + Util.pluralRows(existingRows) + ") — он не будет заменён."
        }
        val refRows = m.reference?.rows ?: 0
        if (m.type.replacesReference && refRows > 0 && existingRows > 0 && refRows < existingRows) {
            out += "В пакете $refRows строк справочника, в текущем — $existingRows: замена уменьшит справочник."
        }
        if (!m.has(CONFIG) && existing == null && m.type != KitType.CUSTOM_LIST) {
            out += "В пакете нет config.yaml — будут настройки по умолчанию."
        }
        if (m.type == KitType.CUSTOM_LIST && existing == null) {
            out += "Справочника нет: сначала примите пакет со справочником (service_update, reference_only или full)."
        }
        return out
    }

    private fun referenceAction(m: ApkManifest, existingRows: Int): ReferenceAction =
        KitScenario.referenceAction(m.type, existingRows)

    private fun verify(zip: ZipFile, m: ApkManifest, onProgress: (Progress) -> Unit) {
        onProgress(Progress("Проверка целостности", 0, m.files.size))
        m.files.forEachIndexed { index, f ->
            val entry = zip.getEntry(f.name)
                ?: throw KitException("В пакете нет файла ${f.name}")
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            zip.getInputStream(entry).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                    size += n
                }
            }
            if (f.size >= 0 && f.size != size) {
                throw KitException("Файл ${f.name} повреждён: размер $size вместо ${f.size}")
            }
            val actual = Transport.hex(digest.digest())
            if (!actual.equals(f.sha256, ignoreCase = true)) {
                throw KitException("Файл ${f.name} повреждён: не совпадает SHA-256")
            }
            onProgress(Progress("Проверка целостности", index + 1, m.files.size))
        }
    }

    // ------------------------------------------------------------------ применение

    /** Применяет проверенный пакет единой транзакцией. */
    suspend fun apply(options: Options, onProgress: (Progress) -> Unit): Report = withContext(Dispatchers.IO) {
        val file = archive?.takeIf { it.exists() } ?: throw KitException("Пакет не проверен — выберите файл заново")
        val m = manifest ?: throw KitException("Пакет не проверен — выберите файл заново")

        ZipFile(file).use { zip ->
            verify(zip, m, {})
            val cipher = cipherFor(m, options.password)
            val text = { name: String ->
                val entry = zip.getEntry(name) ?: throw KitException("В пакете нет файла $name")
                zip.getInputStream(entry).use { String(it.readBytes(), Charsets.UTF_8) }
            }

            // --- config.yaml (для service_update/full обязателен, иначе остаётся текущий)
            onProgress(Progress("Чтение настроек"))
            val configText = if (m.has(CONFIG)) text(CONFIG) else store.activeKitYaml() ?: ""
            val config = try {
                ConfigParser.parse(configText)
            } catch (e: Exception) {
                throw KitException("Не удалось разобрать config.yaml: ${e.message}")
            }

            // --- цена и шаблоны моделей (только если комплект создаётся)
            val createsKit = m.type != KitType.CUSTOM_LIST
            val priceRows = if (createsKit && m.has(priceFile(m))) {
                onProgress(Progress("Справочник цен"))
                KitSections.prices(text(priceFile(m)), m, config)
            } else {
                emptyList()
            }

            val templates = if (createsKit && m.has(templatesFile(m))) {
                onProgress(Progress("Шаблоны моделей"))
                parseTemplates(text(templatesFile(m)))
            } else {
                emptyList()
            }

            // --- шапка шаблона реестра (registry_template.csv):
            // сохраняем ВСЕ строки шапки, а не только первую — в шаблоне их может быть несколько
            // (header_row указывает, в какой из них названия столбцов, start_row — где данные)
            val templateHeaders = if (createsKit && m.has(registryTemplateFile(m))) {
                val table = Csv.parse(text(registryTemplateFile(m)), m.delimiter.firstOrNull())
                buildList {
                    if (table.headers.isNotEmpty()) add(table.headers)
                    table.rows.forEach { row -> if (row.any { it.isNotBlank() }) add(row) }
                }
            } else {
                store.activeKit()?.templateHeaders ?: emptyList()
            }

            // --- справочник оборудования
            val existing = store.activeKit()
            val existingRows = existing?.let { store.referenceCount(it.id) } ?: 0
            val action = referenceAction(m, existingRows)
            var refColumns: List<String> = existing?.refColumns ?: emptyList()
            var refRows: List<RefRow> = emptyList()
            if (action == ReferenceAction.REPLACE) {
                onProgress(Progress("Справочник оборудования"))
                val parsed = KitSections.reference(text(referenceFile(m)), m, config, cipher) { done, total ->
                    onProgress(Progress("Справочник оборудования", done, total))
                }
                refColumns = parsed.columns
                refRows = parsed.rows
            } else if (action == ReferenceAction.CREATE_EMPTY || action == ReferenceAction.KEEP) {
                val table = Csv.parse(text(referenceFile(m)), m.delimiter.firstOrNull())
                if (refColumns.isEmpty()) {
                    refColumns = m.reference?.columns?.takeIf { it.isNotEmpty() } ?: table.headers
                }
            }

            // --- произвольный список (custom_list, либо registry.csv внутри full):
            // это таблица «Сбора данных», записи реестра из неё не создаются
            val listFile = registryFile(m)
            val parsedList = if (m.has(listFile)) {
                onProgress(Progress("Произвольный список"))
                KitSections.list(text(listFile), m, cipher)
            } else {
                null
            }

            onProgress(Progress("Применение пакета"))
            val kitId = if (createsKit) UUID.randomUUID().toString() else (existing?.id ?: "")
            val kitDir = if (createsKit) File(context.filesDir, "kits/$kitId").apply { mkdirs() } else null
            if (kitDir != null) {
                runCatching {
                    if (m.has(CONFIG)) File(kitDir, CONFIG).writeText(configText, Charsets.UTF_8)
                    if (m.has(templatesFile(m))) {
                        File(kitDir, templatesFile(m)).writeText(text(templatesFile(m)), Charsets.UTF_8)
                    }
                    if (m.has(registryTemplateFile(m))) {
                        File(kitDir, registryTemplateFile(m))
                            .writeText(text(registryTemplateFile(m)), Charsets.UTF_8)
                    }
                    // сам шаблон XLSX (config → template.path) — если он есть в пакете
                    val templatePath = config.template.path.trim()
                    if (templatePath.isNotEmpty()) {
                        val entry = zip.getEntry(templatePath)
                        if (entry != null && !entry.isDirectory) {
                            zip.getInputStream(entry).use { input ->
                                File(kitDir, TEMPLATE_SRC).outputStream().use { input.copyTo(it) }
                            }
                        }
                    }
                }.onFailure { store.log("kit", "не удалось сохранить файлы пакета: ${it.message}") }
            }

            // шаблоны моделей: эталонные фото пишем в каталог нового комплекта
            val templateRows = if (kitDir != null && templates.isNotEmpty()) {
                writeTemplatePhotos(kitDir, templates)
            } else {
                emptyList()
            }

            val referenceAfter = when (action) {
                ReferenceAction.REPLACE -> refRows.size
                ReferenceAction.KEEP -> existingRows
                ReferenceAction.CREATE_EMPTY -> 0
                ReferenceAction.NONE -> existingRows
            }

            store.transaction { db ->
                if (createsKit) {
                    val keepFrom = if (action == ReferenceAction.KEEP) existing?.id else null
                    store.putKit(
                        db = db,
                        id = kitId,
                        meta = KitMeta(
                            kitId = m.kitId,
                            city = m.city,
                            configYaml = configText,
                            dir = kitDir?.absolutePath ?: "",
                            rows = referenceAfter,
                            packageType = m.type.raw,
                            packageLabel = m.typeLabel,
                            createdAt = m.createdAt,
                            dictionaryVersion = m.dictionaryVersion,
                            createdBy = m.createdBy,
                            refColumns = refColumns,
                            refEmpty = action == ReferenceAction.CREATE_EMPTY,
                            templateHeaders = templateHeaders,
                        ),
                        keepReferenceFrom = keepFrom,
                    )
                    if (refRows.isNotEmpty()) store.insertReference(db, kitId, refRows)
                    if (priceRows.isNotEmpty()) store.insertPrices(db, kitId, priceRows)
                    if (templateRows.isNotEmpty()) store.insertModelTemplates(db, kitId, templateRows)
                }
            }

            // список сохраняется вне транзакции БД: это файлы и индекс таблиц
            var listName = ""
            var listImported = 0
            var listCols = 0
            var listTotal = 0
            var listInFolder = false
            if (parsedList != null && parsedList.columns.isNotEmpty()) {
                onProgress(Progress("Сохранение таблицы"))
                val baseName = options.listName.trim().ifBlank { defaultListName(m) }
                val existingList = DataLists.findByName(context, baseName)
                val now = System.currentTimeMillis()
                val saved = if (options.listMode == ListMode.APPEND) {
                    val target = existingList?.let { entry -> DataLists.load(context, entry.id) }
                    if (target == null) {
                        DataLists.save(
                            context,
                            DataList(
                                id = DataList.newId(),
                                name = baseName,
                                columns = parsedList.columns,
                                rows = parsedList.rows,
                                sourceFile = listFile,
                                kitId = m.kitId,
                                importedAt = now,
                            )
                        )
                    } else {
                        DataLists.save(
                            context,
                            target.copy(
                                rows = target.rows + parsedList.rows,
                                kitId = m.kitId,
                                sourceFile = listFile,
                            )
                        )
                    }
                } else {
                    DataLists.save(
                        context,
                        DataList(
                            id = DataList.newId(),
                            name = uniqueListName(context, baseName),
                            columns = parsedList.columns,
                            rows = parsedList.rows,
                            sourceFile = listFile,
                            kitId = m.kitId,
                            importedAt = now,
                        )
                    )
                }
                val stored = DataLists.load(context, saved.id)
                listName = saved.name
                listImported = parsedList.rows.size
                listCols = parsedList.columns.size
                listTotal = stored?.rows?.size ?: parsedList.rows.size
                listInFolder = saved.inFolder
            }

            // старые каталоги комплектов больше не нужны (справочник и шапка — в базе)
            if (createsKit) {
                runCatching {
                    File(context.filesDir, "kits").listFiles()?.forEach { dir ->
                        if (dir.isDirectory && dir.name != kitId) dir.deleteRecursively()
                    }
                }
            }

            val warnings = ArrayList(warningsOf(m, existing, existingRows))
            val declaredPrice = m.priceReference?.rows ?: 0
            if (declaredPrice > 0 && priceRows.size < declaredPrice) {
                warnings += "Справочник цен: строк $declaredPrice, сохранено ${priceRows.size} — " +
                    "записи с одинаковыми вендор, модель и состояние объединены."
            }
            val report = Report(
                manifest = m,
                kit = store.activeKit(),
                referenceAction = action,
                referenceRows = referenceAfter,
                priceRows = priceRows.size,
                templateModels = templateRows.size,
                listName = listName,
                listRows = listImported,
                listCols = listCols,
                listTotalRows = listTotal,
                listInFolder = listInFolder,
                warnings = warnings,
            )
            store.log(
                "kit",
                "Принят пакет ${m.kitId} (${m.type.raw}, ${m.city.ifBlank { "без города" }}): " +
                    report.summary()
            )
            file.delete()
            archive = null
            manifest = null
            report
        }
    }

    private fun cipherFor(m: ApkManifest, password: String): Transport.Cipher? {
        if (!m.needsPassword) return null
        if (password.isBlank()) throw KitException("Пакет обезличен: введите транспортный пароль")
        val alphabet = m.anonymization?.alphabet?.takeIf { it.length > 1 } ?: ApkManifest.DEFAULT_ALPHABET
        val cipher = Transport.Cipher(password, alphabet)
        if (!cipher.matches(m.passwordHash)) throw KitException("Неверный транспортный пароль")
        return cipher
    }

    // ------------------------------------------------------------------ шаблоны

    private class TemplateWithPhotos(val template: Store.ModelTemplate, val photos: List<Pair<Int, String>>)

    private fun parseTemplates(text: String): List<TemplateWithPhotos> {
        val options = LoaderOptions().apply {
            maxAliasesForCollections = 2000
            codePointLimit = 256 * 1024 * 1024
        }
        val root = Yaml(SafeConstructor(options)).load<Map<String, Any?>>(text) ?: emptyMap()
        val list = root["templates"] as? List<*> ?: emptyList<Any?>()
        val out = ArrayList<TemplateWithPhotos>()
        list.forEach { item ->
            val map = item as? Map<*, *> ?: return@forEach
            val model = map["model"]?.toString()?.trim().orEmpty()
            if (model.isBlank()) return@forEach
            val fields = HashMap<String, String>()
            (map["fields"] as? Map<*, *>)?.forEach { (k, v) -> fields[k.toString()] = yamlText(v) }
            val photos = ArrayList<Pair<Int, String>>()
            (map["photos"] as? List<*>)?.forEach { ph ->
                val pm = ph as? Map<*, *> ?: return@forEach
                val slot = (pm["slot"] as? Number)?.toInt() ?: return@forEach
                val data = pm["data"]?.toString() ?: return@forEach
                photos.add(slot to data)
            }
            out.add(
                TemplateWithPhotos(
                    Store.ModelTemplate(
                        model = model,
                        type = yamlText(map["equipment_type"]),
                        fields = fields,
                        condition = yamlText(map["condition"]),
                        price = yamlText(map["initial_price"]),
                        photos = emptyList(),
                    ),
                    photos,
                )
            )
        }
        return out
    }

    private fun writeTemplatePhotos(kitDir: File, list: List<TemplateWithPhotos>): List<Store.ModelTemplate> {
        val photoDir = File(kitDir, "model_photos").apply { mkdirs() }
        return list.map { item ->
            val photos = ArrayList<Store.TemplatePhoto>()
            item.photos.forEach { (slot, data) ->
                val target = File(photoDir, "ref_${item.template.model.hashCode()}_$slot.jpg")
                runCatching { target.writeBytes(Base64.decode(data, Base64.DEFAULT)) }
                if (target.exists() && target.length() > 0) photos.add(Store.TemplatePhoto(slot, target.absolutePath))
            }
            item.template.copy(photos = photos)
        }
    }

    private fun yamlText(v: Any?): String = when (v) {
        null -> ""
        is java.util.Date -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(v)
        else -> v.toString()
    }

    /** Имя таблицы для произвольного списка: «Список_Мурманск_2026-11-28_16-53». */
    private fun defaultListName(m: ApkManifest): String {
        val city = m.city.ifBlank { "Пакет" }
        val stamp = m.createdAt
            .take(16)
            .replace('T', '_')
            .replace(':', '-')
            .takeIf { Regex("""^\d{4}-\d{2}-\d{2}_\d{2}-\d{2}$""").matches(it) }
            ?: java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm", java.util.Locale.US).format(java.util.Date())
        return "Список_${city}_$stamp"
    }

    /** Свободное имя таблицы: «Имя», «Имя (2)», «Имя (3)»… */
    private fun uniqueListName(context: Context, base: String): String {
        if (DataLists.findByName(context, base) == null) return base
        var index = 2
        while (index < 1000) {
            val candidate = "$base ($index)"
            if (DataLists.findByName(context, candidate) == null) return candidate
            index++
        }
        return "$base ${System.currentTimeMillis()}"
    }

    // ------------------------------------------------------------------ служебное

    private fun referenceFile(m: ApkManifest): String =
        m.reference?.file?.ifBlank { REFERENCE } ?: REFERENCE

    private fun priceFile(m: ApkManifest): String =
        m.priceReference?.file?.ifBlank { PRICE } ?: PRICE

    private fun templatesFile(m: ApkManifest): String =
        m.templates?.file?.ifBlank { TEMPLATES } ?: TEMPLATES

    private fun registryTemplateFile(m: ApkManifest): String =
        m.registryTemplate?.file?.ifBlank { REGISTRY_TEMPLATE } ?: REGISTRY_TEMPLATE

    private fun registryFile(m: ApkManifest): String =
        m.registry?.file?.ifBlank { REGISTRY } ?: REGISTRY

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split(".").map { it.toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    companion object {
        val APP_VERSION: String = BuildConfig.VERSION_NAME

        const val MANIFEST = "manifest.json"
        const val CONFIG = "config.yaml"
        const val REFERENCE = "reference.csv"
        const val PRICE = "price_reference.csv"
        const val TEMPLATES = "checklist_templates.yaml"
        const val REGISTRY_TEMPLATE = "registry_template.csv"
        const val REGISTRY = "registry.csv"

        /** Копия шаблона XLSX из пакета (config → template.path) в каталоге комплекта. */
        const val TEMPLATE_SRC = "template_src.xlsx"
    }
}
