package ru.kovtun.salemaker.data

import android.content.Context
import ru.kovtun.salemaker.BuildConfig
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import android.util.Base64
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile

/** Импорт комплекта АПК: проверка manifest.json, разбор config.yaml, справочника и шаблона. */
class KitImporter(private val context: Context, private val store: Store) {

    data class Progress(val stage: String, val done: Int = 0, val total: Int = 0)

    class KitException(message: String) : Exception(message)

    suspend fun import(uri: Uri, onProgress: (Progress) -> Unit): KitInfo = withContext(Dispatchers.IO) {
        onProgress(Progress("Копирование архива"))

        val tmp = File(context.cacheDir, "kit-in.zip")
        context.contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { out -> input.copyTo(out, 256 * 1024) }
        } ?: throw KitException("Не удалось открыть файл комплекта")

        ZipFile(tmp).use { zip ->
            val manifestEntry = zip.getEntry("manifest.json")
                ?: throw KitException("В архиве нет manifest.json")
            val manifest = JSONObject(zip.getInputStream(manifestEntry).readBytes().toString(Charsets.UTF_8))

            val schema = manifest.optString("schema")
            if (schema != "salemaker.apk-kit/1") {
                throw KitException("Неподдерживаемая схема комплекта: $schema")
            }
            val minVersion = manifest.optString("min_app_version", "0")
            if (compareVersions(APP_VERSION, minVersion) < 0) {
                throw KitException("Комплект требует версию приложения $minVersion, установлена $APP_VERSION")
            }

            // проверка контрольных сумм
            onProgress(Progress("Проверка целостности"))
            val files = manifest.optJSONArray("files") ?: throw KitException("В manifest.json нет списка файлов")
            val verified = HashMap<String, Long>()
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                val name = f.optString("name")
                val entry = zip.getEntry(name) ?: throw KitException("В архиве нет файла $name")
                val bytes = zip.getInputStream(entry).readBytes()
                val expected = f.optString("sha256")
                val actual = sha256(bytes)
                if (!expected.equals(actual, ignoreCase = true)) {
                    throw KitException("Файл $name повреждён (не совпадает SHA-256)")
                }
                verified[name] = bytes.size.toLong()
            }

            val configText = zip.getInputStream(zip.getEntry("config.yaml")!!).readBytes().toString(Charsets.UTF_8)
            val config = try {
                ConfigParser.parse(configText)
            } catch (e: Exception) {
                throw KitException("Не удалось разобрать config.yaml: ${e.message}")
            }

            // шапка шаблона (1–2 строки) — колонки реестра
            onProgress(Progress("Чтение шаблона"))
            val headers = ArrayList<List<String>>()
            zip.getEntry("template.xlsx")?.let { entry ->
                val tf = File(context.cacheDir, "template.xlsx")
                zip.getInputStream(entry).use { input -> tf.outputStream().use { input.copyTo(it) } }
                XlsxReader.read(tf) { row, cells ->
                    if (row <= 2) {
                        val max = (cells.keys.maxOrNull() ?: -1) + 1
                        headers.add(List(max) { cells[it] ?: "" })
                    }
                }
            }

            // распаковываем нужные файлы в приватный каталог комплекта
            val kitDir = File(context.filesDir, "kits/${System.currentTimeMillis()}").apply { mkdirs() }
            val kitId = manifest.optString("kit_id", UUID.randomUUID().toString())
            listOf("config.yaml", "template.xlsx", "reference.xlsx", "checklist_templates.yaml", "price_reference.xlsx")
                .forEach { name ->
                    zip.getEntry(name)?.let { entry ->
                        zip.getInputStream(entry).use { input ->
                            File(kitDir, name).outputStream().use { input.copyTo(it) }
                        }
                    }
                }

            val refFile = File(kitDir, "reference.xlsx")
            if (!refFile.exists()) throw KitException("В комплекте нет reference.xlsx")

            // справочник: потоковый разбор и запись батчами
            val kitRowId = UUID.randomUUID().toString()
            store.clearReference(kitRowId)
            var header: Map<Int, String> = emptyMap()
            var batch = ArrayList<RefRow>(500)
            var total = 0
            var lastReport = 0L

            fun flush() {
                if (batch.isNotEmpty()) {
                    store.insertReference(kitRowId, batch)
                    batch = ArrayList(500)
                }
            }

            XlsxReader.read(refFile) { row, cells ->
                if (row == 1) {
                    header = cells
                    return@read
                }
                if (row % 500 == 0) {
                    flush()
                    val now = System.currentTimeMillis()
                    if (now - lastReport > 200) {
                        lastReport = now
                        onProgress(Progress("Разбор справочника", row, 0))
                    }
                }
                val byName = { name: String ->
                    header.entries.firstOrNull { it.value.trim().equals(name, true) }?.key?.let { cells[it] } ?: ""
                }
                val serial = byName(config.serialColumn)
                val pp = byName(config.ppColumn)
                if (serial.isBlank() && pp.isBlank()) return@read
                batch.add(
                    RefRow(
                        pp = pp,
                        serial = serial,
                        type = byName(config.equipmentTypeColumn),
                        name = byName("Наименование в SAP"),
                        inv = byName("Инв.номер"),
                        cost = byName("Остаточная стоимость"),
                        date = excelDateText(byName("Дата ввода в эксплуатацию")),
                        place = byName("Местонахождение"),
                        os = byName("ОС (на балансе/Внесистемный учет)"),
                        act = byName("акт УИ"),
                    )
                )
                total++
            }
            flush()

            // ---- прайс-лист (вендор → модель → состояние → цена)
            val priceFile = File(kitDir, "price_reference.xlsx")
            if (priceFile.exists()) {
                onProgress(Progress("Справочник цен"))
                parsePrices(priceFile, config)?.let { store.insertPrices(kitRowId, it) }
            }

            // ---- шаблоны моделей (поля + состояние + цена + эталонные фото)
            val tplFile = File(kitDir, "checklist_templates.yaml")
            if (tplFile.exists()) {
                onProgress(Progress("Шаблоны моделей"))
                runCatching {
                    store.insertModelTemplates(kitRowId, parseTemplates(tplFile, File(kitDir, "model_photos")))
                }.onFailure { store.log("kit", "шаблоны моделей: ${it.message}") }
            }

            onProgress(Progress("Применение комплекта"))
            store.putKit(kitRowId, kitId, manifest.optString("city", ""), configText, kitDir.absolutePath, total)
            store.log("kit", "Импортирован комплект $kitId (${manifest.optString("city")}), строк: $total")
            tmp.delete()

            KitInfo(
                id = kitRowId,
                kitId = kitId,
                city = manifest.optString("city", ""),
                importedAt = System.currentTimeMillis(),
                refRows = total,
                config = config,
                templateHeaders = headers,
                dir = kitDir.absolutePath,
            )
        }
    }

    private fun parsePrices(file: File, config: ConfigParser.Config): List<Store.PriceRow>? {
        val out = ArrayList<Store.PriceRow>()
        var header: Map<Int, String> = emptyMap()
        XlsxReader.read(file) { row, cells ->
            if (row == config.price.headerRow) {
                header = cells
                return@read
            }
            if (row <= config.price.headerRow) return@read
            fun col(name: String): String =
                header.entries.firstOrNull { it.value.trim().equals(name, true) }?.key?.let { cells[it] } ?: ""
            val vendor = col(config.price.vendorColumn).trim()
            val model = col(config.price.modelColumn).trim()
            if (vendor.isBlank() && model.isBlank()) return@read
            out.add(
                Store.PriceRow(
                    vendor = vendor,
                    model = model,
                    condition = col(config.price.conditionColumn).trim(),
                    price = col(config.price.priceColumn).trim(),
                    name = col(config.price.nameColumn).trim(),
                )
            )
        }
        return out
    }

    /** Значение из YAML как строка; даты — в виде ГГГГ-ММ-ДД. */
    private fun yamlText(v: Any?): String = when (v) {
        null -> ""
        is java.util.Date -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(v)
        else -> v.toString()
    }

    private fun parseTemplates(file: File, photoDir: File): List<Store.ModelTemplate> {
        photoDir.mkdirs()
        val options = LoaderOptions().apply {
            maxAliasesForCollections = 2000
            codePointLimit = 256 * 1024 * 1024
        }
        val root = Yaml(SafeConstructor(options)).load<Map<String, Any?>>(file.readText()) ?: emptyMap()
        val list = root["templates"] as? List<*> ?: emptyList<Any?>()
        val out = ArrayList<Store.ModelTemplate>()
        list.forEach { item ->
            val m = item as? Map<*, *> ?: return@forEach
            val model = m["model"]?.toString()?.trim().orEmpty()
            if (model.isBlank()) return@forEach
            val fields = HashMap<String, String>()
            (m["fields"] as? Map<*, *>)?.forEach { (k, v) -> fields[k.toString()] = yamlText(v) }
            val photos = ArrayList<Store.TemplatePhoto>()
            (m["photos"] as? List<*>)?.forEach { ph ->
                val pm = ph as? Map<*, *> ?: return@forEach
                val slot = (pm["slot"] as? Number)?.toInt() ?: return@forEach
                val data = pm["data"]?.toString() ?: return@forEach
                val target = File(photoDir, "ref_${model.hashCode()}_$slot.jpg")
                runCatching { target.writeBytes(Base64.decode(data, Base64.DEFAULT)) }
                if (target.exists() && target.length() > 0) photos.add(Store.TemplatePhoto(slot, target.absolutePath))
            }
            out.add(
                Store.ModelTemplate(
                    model = model,
                    type = yamlText(m["equipment_type"]),
                    fields = fields,
                    condition = yamlText(m["condition"]),
                    price = yamlText(m["initial_price"]),
                    photos = photos,
                )
            )
        }
        return out
    }

    private fun sha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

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
    }
}
