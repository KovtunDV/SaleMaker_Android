package ru.kovtun.salemaker.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import ru.kovtun.salemaker.DataDraft
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Именованные таблицы «Сбора данных»: сохранение, список, открытие на дополнение.
 *
 * Таблица всегда пишется во внутреннюю память приложения (`files/data_tables/<id>.json`),
 * а если в настройках выбрана папка хранения — дублируется туда как `<Имя>.csv` (данные)
 * и `<Имя>.json` (полная модель: столбцы, автоподстановка, флажки дублей).
 *
 * В одном списке лежат два вида таблиц:
 * - [KIND_DRAFT] — таблица, набранная в «Сборе данных» (до 3 входных столбцов + автозаполнение);
 * - [KIND_LIST] — загруженный произвольный список (`registry.csv` из пакета АПК),
 *   у него произвольное число колонок (см. [DataLists]).
 */
object DataTables {

    private const val PREFS = "data_tables"
    private const val KEY_INDEX = "index"

    /** Таблица, набранная в «Сборе данных». */
    const val KIND_DRAFT = "draft"

    /** Загруженный произвольный список (таблица из пакета АПК). */
    const val KIND_LIST = "list"

    data class Entry(
        val id: String,
        val name: String,
        val cols: Int,
        val rows: Int,
        val updatedAt: Long,
        val inFolder: Boolean,
        val kind: String = KIND_DRAFT,
    )

    data class SaveResult(val id: String, val name: String, val inFolder: Boolean, val folderLabel: String)

    const val FORMAT_CSV = "csv"
    const val FORMAT_XLSX = "xlsx"

    /** Формат экспорта по умолчанию (настраивается в «Настройки → Приложение»). */
    fun defaultFormat(context: Context): String =
        if ((Util.settings(context)["data_export_format"] ?: FORMAT_CSV) == FORMAT_XLSX) FORMAT_XLSX else FORMAT_CSV

    /**
     * Экспорт таблицы в выбранном формате и системное «Поделиться».
     * @param format [FORMAT_CSV] или [FORMAT_XLSX]
     */
    fun exportAndShare(context: Context, resolver: RefAutofill, format: String) {
        val file = buildExportFile(context, resolver, format) ?: return
        shareFile(context, file, mimeOf(format))
    }

    /**
     * Сохранить экспорт в папку устройства (SAF).
     * @param treeUri строка tree-URI папки; null — рабочий каталог из настроек
     * @return true, если файл записан
     */
    fun exportToFolder(
        context: Context,
        resolver: RefAutofill,
        format: String,
        treeUri: String? = null,
    ): Boolean {
        val tree = treeUri ?: Util.settings(context)["work_dir_uri"] ?: return false
        if (tree.isBlank()) return false
        val file = buildExportFile(context, resolver, format) ?: return false
        return try {
            writeToTree(context, tree, file.name, mimeOf(format), file.readBytes())
        } finally {
            runCatching { file.delete() }
        }
    }

    fun mimeOf(format: String): String =
        if (format == FORMAT_XLSX) "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        else "text/csv"

    /** Имя файла экспорта без расширения. */
    fun exportBaseName(): String = sanitize(DataDraft.name.ifBlank { "Сбор_данных" })

    private fun buildExportFile(context: Context, resolver: RefAutofill, format: String): File? = runCatching {
        val fill = DataDraft.autofill
        val rows = DataDraft.tableRows { row ->
            if (!fill.enabled) emptyList()
            else fill.fields.map { field ->
                resolver.value(context, fill, field, row.getOrElse(fill.srcCol) { "" })
            }
        }
        val base = exportBaseName()
        if (format == FORMAT_XLSX) {
            val file = File(context.cacheDir, "$base.xlsx")
            XlsxWriter.write(
                file, rows, headerRows = 1,
                widths = List(rows.firstOrNull()?.size ?: 1) { 20 }
            )
            file
        } else {
            val sb = StringBuilder("\ufeff")
            rows.forEach { line ->
                sb.append(line.joinToString(";") { "\"" + it.replace("\"", "\"\"") + "\"" }).append("\r\n")
            }
            val file = File(context.cacheDir, "$base.csv")
            file.writeText(sb.toString(), Charsets.UTF_8)
            file
        }
    }.getOrNull()

    private fun shareFile(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Передать таблицу"))
    }

    private fun dir(context: Context): File = File(context.filesDir, "data_tables").apply { mkdirs() }

    /** Файл модели таблицы во внутренней памяти. */
    fun modelFile(context: Context, id: String): File = File(dir(context), "$id.json")

    /** CSV-копия таблицы во внутренней памяти. */
    fun csvFile(context: Context, id: String): File = File(dir(context), "$id.csv")

    /** Запись файла в рабочий каталог из настроек (если он выбран). */
    fun writeFileToFolder(context: Context, displayName: String, mime: String, bytes: ByteArray): Boolean =
        writeToFolder(context, displayName, mime, bytes)

    fun sanitize(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().trim('.').ifBlank { "Таблица" }

    fun folderLabel(context: Context): String {
        val uriText = Util.settings(context)["work_dir_uri"]
        if (uriText.isNullOrBlank()) return ""
        return runCatching {
            val id = DocumentsContract.getTreeDocumentId(Uri.parse(uriText))
            id.substringAfterLast(':').ifBlank { id }
        }.getOrDefault("")
    }

    // ------------------------------------------------------------------ список

    fun list(context: Context): List<Entry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_INDEX, null) ?: return emptyList()
        val out = ArrayList<Entry>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Entry(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        cols = o.optInt("cols", 1),
                        rows = o.optInt("rows", 0),
                        updatedAt = o.optLong("updated", 0),
                        inFolder = o.optBoolean("inFolder", false),
                        kind = o.optString("kind", KIND_DRAFT).ifBlank { KIND_DRAFT },
                    )
                )
            }
        }
        return out.sortedByDescending { it.updatedAt }
    }

    /** Добавляет или заменяет запись в списке таблиц (по id). */
    fun putEntry(context: Context, entry: Entry) {
        val entries = list(context).filter { it.id != entry.id }.toMutableList()
        entries.add(entry)
        putIndex(context, entries)
    }

    /** Убирает таблицу из списка (файлы удаляются отдельно). */
    fun removeEntry(context: Context, id: String) {
        putIndex(context, list(context).filter { it.id != id })
    }

    private fun putIndex(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("name", e.name)
                    put("cols", e.cols)
                    put("rows", e.rows)
                    put("updated", e.updatedAt)
                    put("inFolder", e.inFolder)
                    put("kind", e.kind)
                }
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_INDEX, arr.toString()).apply()
    }

    // ------------------------------------------------------------------ сохранить

    fun save(context: Context, resolver: RefAutofill): SaveResult {
        DataDraft.ensure()
        val id = DataDraft.tableId ?: UUID.randomUUID().toString().also { DataDraft.tableId = it }
        if (DataDraft.name.isBlank()) {
            DataDraft.name = "Таблица " +
                SimpleDateFormat("dd.MM.yyyy HH-mm", Locale("ru")).format(Date())
        }
        val name = DataDraft.name.trim()
        DataDraft.name = name
        DataDraft.updatedAt = System.currentTimeMillis()

        val model = DataDraft.toJson()
        val fill = DataDraft.autofill
        val csv = DataDraft.csvText { row ->
            if (!fill.enabled) emptyList()
            else fill.fields.map { field ->
                resolver.value(context, fill, field, row.getOrElse(fill.srcCol) { "" })
            }
        }

        val d = dir(context)
        File(d, "$id.json").writeText(model.toString(), Charsets.UTF_8)
        File(d, "$id.csv").writeText(csv, Charsets.UTF_8)

        val safe = sanitize(name)
        val folder = folderLabel(context)
        var inFolder = false
        if (folder.isNotEmpty()) {
            val csvOk = writeToFolder(context, "$safe.csv", "text/csv", csv.toByteArray(Charsets.UTF_8))
            val jsonOk = writeToFolder(
                context, "$safe.json", "application/json", model.toString().toByteArray(Charsets.UTF_8)
            )
            inFolder = csvOk && jsonOk
        }

        val entries = list(context).filter { it.id != id }.toMutableList()
        entries.add(Entry(id, name, DataDraft.cols, DataDraft.rows.size, DataDraft.updatedAt, inFolder, KIND_DRAFT))
        putIndex(context, entries)
        return SaveResult(id, name, inFolder, folder)
    }

    // ------------------------------------------------------------------ открыть

    fun open(context: Context, id: String): Boolean {
        val f = File(dir(context), "$id.json")
        if (!f.exists()) return false
        return runCatching {
            DataDraft.fromJson(JSONObject(f.readText(Charsets.UTF_8)))
            DataDraft.tableId = id
            true
        }.getOrDefault(false)
    }

    fun delete(context: Context, id: String) {
        File(dir(context), "$id.json").delete()
        File(dir(context), "$id.csv").delete()
        putIndex(context, list(context).filter { it.id != id })
        if (DataDraft.tableId == id) DataDraft.tableId = null
    }

    // ------------------------------------------------------------------ SAF

    /** Запись в рабочий каталог из настроек. */
    private fun writeToFolder(context: Context, displayName: String, mime: String, bytes: ByteArray): Boolean {
        val uriText = Util.settings(context)["work_dir_uri"]
        if (uriText.isNullOrBlank()) return false
        return writeToTree(context, uriText, displayName, mime, bytes)
    }

    /** Запись в произвольную папку (tree-URI), одноимённый файл заменяется. */
    private fun writeToTree(
        context: Context,
        treeText: String,
        displayName: String,
        mime: String,
        bytes: ByteArray,
    ): Boolean {
        if (treeText.isBlank()) return false
        return runCatching {
            val tree = Uri.parse(treeText)
            val resolver = context.contentResolver
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)

            // заменяем одноимённый файл, чтобы не копились «Имя (1).csv»
            runCatching {
                resolver.query(
                    children,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME
                    ),
                    null, null, null
                )?.use { c ->
                    while (c.moveToNext()) {
                        if (c.getString(1) == displayName) {
                            runCatching {
                                DocumentsContract.deleteDocument(
                                    resolver,
                                    DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                                )
                            }
                        }
                    }
                }
            }

            val doc = DocumentsContract.createDocument(resolver, parent, mime, displayName) ?: return false
            resolver.openOutputStream(doc)?.use { it.write(bytes) } ?: return false
            true
        }.getOrDefault(false)
    }
}
