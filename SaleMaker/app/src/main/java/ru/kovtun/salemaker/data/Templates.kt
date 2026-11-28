package ru.kovtun.salemaker.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Сохранённые шаблоны чек-листа (набор значений для типа оборудования + фото). */
object Templates {

    data class Entry(
        val name: String,
        val type: String,
        val values: Map<String, String>,
        val photos: List<Pair<Int, String>>,
        val createdAt: Long,
        /** Состояние ТМЦ, выбранное при сохранении шаблона. */
        val condition: String = "",
        /** Цена, выбранная при сохранении шаблона. */
        val price: String = "",
    )

    private fun file(context: Context) = File(context.filesDir, "templates.json")

    private fun photosDir(context: Context, name: String): File =
        File(File(context.filesDir, "template_photos"), sanitize(name)).apply { mkdirs() }

    fun list(context: Context): List<Entry> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val values = HashMap<String, String>()
                o.optJSONObject("values")?.let { v -> v.keys().forEach { k -> values[k] = v.optString(k) } }
                val photos = ArrayList<Pair<Int, String>>()
                o.optJSONArray("photos")?.let { ph ->
                    for (j in 0 until ph.length()) {
                        val p = ph.getJSONObject(j)
                        val path = p.optString("file")
                        if (path.isNotBlank() && File(path).exists()) photos.add(p.optInt("slot") to path)
                    }
                }
                Entry(
                    name = o.optString("name"),
                    type = o.optString("type"),
                    values = values,
                    photos = photos,
                    createdAt = o.optLong("createdAt"),
                    condition = o.optString("condition"),
                    price = o.optString("price"),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveAll(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().apply {
                put("name", e.name)
                put("type", e.type)
                put("createdAt", e.createdAt)
                put("values", JSONObject(e.values as Map<*, *>))
                put("condition", e.condition)
                put("price", e.price)
                put("photos", JSONArray(e.photos.map { (slot, path) ->
                    JSONObject().put("slot", slot).put("file", path)
                }))
            })
        }
        file(context).writeText(arr.toString())
    }

    /**
     * Сохраняет шаблон. При withPhotos = true файлы фото копируются в папку шаблона,
     * чтобы шаблон не зависел от реестра.
     */
    fun save(
        context: Context,
        name: String,
        type: String,
        values: Map<String, String>,
        withPhotos: Boolean = false,
        photos: List<Pair<Int, File>> = emptyList(),
        condition: String = "",
        price: String = "",
    ) {
        val dir = photosDir(context, name)
        dir.listFiles()?.forEach { it.delete() }
        val saved = ArrayList<Pair<Int, String>>()
        if (withPhotos) {
            photos.forEach { (slot, src) ->
                if (src.exists()) {
                    val dst = File(dir, "slot_$slot.jpg")
                    runCatching { src.copyTo(dst, overwrite = true) }
                    if (dst.exists()) saved.add(slot to dst.absolutePath)
                }
            }
        }
        val entries = list(context).filter { it.name != name }.toMutableList()
        entries.add(
            0,
            Entry(
                name = name,
                type = type,
                values = values.toMap(),
                photos = saved,
                createdAt = System.currentTimeMillis(),
                condition = condition.trim(),
                price = price.trim(),
            )
        )
        saveAll(context, entries)
    }

    /** Упаковывает шаблон (значения + фото) в ZIP для передачи. */
    fun exportZip(context: Context, entry: Entry): File {
        val dir = File(context.cacheDir, "template_export").apply { mkdirs() }
        val safe = sanitize(entry.name)
        val zipFile = File(dir, "Шаблон_$safe.zip")
        java.util.zip.ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
            val photosJson = org.json.JSONArray()
            entry.photos.forEachIndexed { i, (slot, path) ->
                val src = File(path)
                if (!src.exists()) return@forEachIndexed
                val name = "photos/slot_$slot.jpg"
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                src.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                photosJson.put(JSONObject().put("slot", slot).put("file", name))
            }
            val meta = JSONObject().apply {
                put("name", entry.name)
                put("type", entry.type)
                put("values", JSONObject(entry.values as Map<*, *>))
                put("condition", entry.condition)
                put("price", entry.price)
                put("photos", photosJson)
                put("createdAt", entry.createdAt)
            }
            zip.putNextEntry(java.util.zip.ZipEntry("template.json"))
            zip.write(meta.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return zipFile
    }

    fun delete(context: Context, name: String) {
        photosDir(context, name).deleteRecursively()
        saveAll(context, list(context).filter { it.name != name })
    }

    fun date(ts: Long): String =
        SimpleDateFormat("dd.MM.yyyy HH:mm", Locale("ru")).format(Date(ts))

    private fun sanitize(name: String): String =
        name.replace(Regex("[^A-Za-zА-Яа-я0-9_\\- ]"), "_").take(60).ifBlank { "template" }
}
