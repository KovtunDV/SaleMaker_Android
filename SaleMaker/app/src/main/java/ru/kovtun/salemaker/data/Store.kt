package ru.kovtun.salemaker.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class RefRow(
    val pp: String,
    val serial: String,
    val type: String,
    val name: String,
    /** Наименование в SAP из справочника — уходит в выходной реестр. */
    val nameSap: String = "",
    val inv: String,
    val cost: String,
    val date: String,
    val place: String,
    val os: String,
    val act: String,
)

data class Record(
    val id: String,
    val registry: String,
    val serial: String,
    val pp: String,
    val type: String,
    val name: String,
    val inv: String,
    val checklist: MutableMap<String, String> = mutableMapOf(),
    val condition: String = "",
    val price: String = "",
    val photos: MutableMap<Int, PhotoFile> = mutableMapOf(),
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class PhotoFile(val slot: Int, val file: String, val size: Long)

data class Registry(
    val id: String,
    val name: String,
    val createdAt: Long,
    val status: String,
    val kit: String,
    val closedAt: Long?,
)

data class KitInfo(
    val id: String,
    val kitId: String,
    val city: String,
    val importedAt: Long,
    val refRows: Int,
    val config: ConfigParser.Config,
    val templateHeaders: List<List<String>>,
    val dir: String,
    /** Тип пакета АПК: service_update / reference_only / custom_list / full. */
    val packageType: String = "",
    val packageLabel: String = "",
    /** `created_at` из манифеста и версия справочника — для журнала импорта. */
    val createdAt: String = "",
    val dictionaryVersion: String = "",
    val createdBy: String = "",
    /** Колонки справочника оборудования (из reference.csv или манифеста). */
    val refColumns: List<String> = emptyList(),
    /** Справочник создан пустым по схеме (service_update без данных). */
    val refEmpty: Boolean = false,
) {
}

/** Метаданные комплекта при записи в базу. */
data class KitMeta(
    val kitId: String,
    val city: String,
    val configYaml: String,
    val dir: String,
    val rows: Int,
    val packageType: String = "",
    val packageLabel: String = "",
    val createdAt: String = "",
    val dictionaryVersion: String = "",
    val createdBy: String = "",
    val refColumns: List<String> = emptyList(),
    val refEmpty: Boolean = false,
    val templateHeaders: List<List<String>> = emptyList(),
)

/** Локальное хранилище: комплект, справочник, реестры, записи, фото, журнал. */
class Store(context: Context) : SQLiteOpenHelper(context, "salemaker.db", null, 4) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE kits(id TEXT PRIMARY KEY, kit_id TEXT, city TEXT, imported_at INTEGER,
               ref_rows INTEGER, active INTEGER, config_yaml TEXT, dir TEXT, package_type TEXT,
               package_label TEXT, created_at TEXT, dict_version TEXT, created_by TEXT,
               ref_columns TEXT, ref_empty INTEGER, template_headers TEXT)"""
        )
        db.execSQL(
            """CREATE TABLE ref(rowid INTEGER PRIMARY KEY AUTOINCREMENT, kit TEXT, pp TEXT, pp_norm TEXT,
               serial TEXT, serial_norm TEXT, type TEXT, name TEXT, name_sap TEXT, inv TEXT, cost TEXT, date TEXT,
               place TEXT, os TEXT, act TEXT)"""
        )
        db.execSQL("CREATE INDEX idx_ref_serial ON ref(kit, serial_norm)")
        db.execSQL("CREATE INDEX idx_ref_pp ON ref(kit, pp_norm)")
        db.execSQL(
            """CREATE TABLE registries(id TEXT PRIMARY KEY, name TEXT, created_at INTEGER, status TEXT,
               kit TEXT, closed_at INTEGER)"""
        )
        db.execSQL(
            """CREATE TABLE records(id TEXT PRIMARY KEY, registry TEXT, serial TEXT, pp TEXT, type TEXT,
               name TEXT, inv TEXT, checklist TEXT, condition_text TEXT, price_text TEXT,
               created_at INTEGER, updated_at INTEGER)"""
        )
        db.execSQL("CREATE INDEX idx_records_registry ON records(registry)")
        db.execSQL("CREATE INDEX idx_records_serial ON records(registry, serial)")
        db.execSQL("CREATE TABLE photos(record_id TEXT, slot INTEGER, file TEXT, size INTEGER, PRIMARY KEY(record_id, slot))")
        db.execSQL("CREATE TABLE events(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, kind TEXT, message TEXT)")
        db.execSQL(
            """CREATE TABLE price(kit TEXT, vendor TEXT, model TEXT, condition_text TEXT, price_text TEXT,
               name TEXT)"""
        )
        db.execSQL("CREATE INDEX idx_price_vm ON price(kit, vendor, model)")
        db.execSQL(
            """CREATE TABLE model_templates(kit TEXT, model TEXT, type TEXT, fields TEXT,
               condition_text TEXT, price_text TEXT, photos TEXT)"""
        )
        db.execSQL("CREATE INDEX idx_mt_model ON model_templates(kit, model)")
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        // страховка: убираем дубли шаблонов/прайса, накопленные прошлыми импортами
        runCatching {
            db.execSQL("DELETE FROM model_templates WHERE rowid NOT IN (SELECT MIN(rowid) FROM model_templates GROUP BY model)")
        }
        runCatching {
            db.execSQL(
                "DELETE FROM price WHERE rowid NOT IN " +
                    "(SELECT MIN(rowid) FROM price GROUP BY vendor, model, condition_text)"
            )
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 4) {
            // наименование в SAP — отдельно от «Наименования в РИТА»: РИТА видно в карточке,
            // в выходной реестр уходит только значение колонки SAP из справочника
            runCatching { db.execSQL("ALTER TABLE ref ADD COLUMN name_sap TEXT") }
        }
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE records ADD COLUMN condition_text TEXT") }
            runCatching { db.execSQL("ALTER TABLE records ADD COLUMN price_text TEXT") }
            runCatching {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS price(kit TEXT, vendor TEXT, model TEXT,
                       condition_text TEXT, price_text TEXT, name TEXT)"""
                )
            }
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_price_vm ON price(kit, vendor, model)") }
            runCatching {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS model_templates(kit TEXT, model TEXT, type TEXT,
                       fields TEXT, condition_text TEXT, price_text TEXT, photos TEXT)"""
                )
            }
            runCatching { db.execSQL("CREATE INDEX IF NOT EXISTS idx_mt_model ON model_templates(kit, model)") }
        }
        if (oldVersion < 3) {
            // метаданные пакета АПК: тип, дата сборки, версия справочника, колонки и схема
            listOf(
                "ALTER TABLE kits ADD COLUMN package_type TEXT",
                "ALTER TABLE kits ADD COLUMN package_label TEXT",
                "ALTER TABLE kits ADD COLUMN created_at TEXT",
                "ALTER TABLE kits ADD COLUMN dict_version TEXT",
                "ALTER TABLE kits ADD COLUMN created_by TEXT",
                "ALTER TABLE kits ADD COLUMN ref_columns TEXT",
                "ALTER TABLE kits ADD COLUMN ref_empty INTEGER",
                "ALTER TABLE kits ADD COLUMN template_headers TEXT",
            ).forEach { runCatching { db.execSQL(it) } }
        }
    }

    // ---------------------------------------------------------------- комплект

    /** Транзакция: пакет применяется атомарно — при ошибке откатываются все изменения. */
    fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = block(db)
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Записывает комплект и делает его активным.
     *
     * @param keepReferenceFrom id прежнего комплекта, чей справочник нужно сохранить
     *        (`service_update`: справочник уже существует — не заменять).
     */
    fun putKit(db: SQLiteDatabase, id: String, meta: KitMeta, keepReferenceFrom: String? = null) {
        if (keepReferenceFrom != null && keepReferenceFrom != id) {
            db.execSQL(
                """INSERT INTO ref(kit, pp, pp_norm, serial, serial_norm, type, name, inv, cost, date,
                   place, os, act) SELECT ?, pp, pp_norm, serial, serial_norm, type, name, inv, cost,
                   date, place, os, act FROM ref WHERE kit = ?""",
                arrayOf(id, keepReferenceFrom)
            )
        }
        db.execSQL("DELETE FROM ref WHERE kit <> ?", arrayOf(id))
        db.execSQL("DELETE FROM kits WHERE id <> ?", arrayOf(id))
        db.execSQL("UPDATE kits SET active = 0")
        db.insertWithOnConflict("kits", null, ContentValues().apply {
            put("id", id)
            put("kit_id", meta.kitId)
            put("city", meta.city)
            put("imported_at", System.currentTimeMillis())
            put("ref_rows", meta.rows)
            put("active", 1)
            put("config_yaml", meta.configYaml)
            put("dir", meta.dir)
            put("package_type", meta.packageType)
            put("package_label", meta.packageLabel)
            put("created_at", meta.createdAt)
            put("dict_version", meta.dictionaryVersion)
            put("created_by", meta.createdBy)
            put("ref_columns", JSONArray(meta.refColumns).toString())
            put("ref_empty", if (meta.refEmpty) 1 else 0)
            put("template_headers", headersJson(meta.templateHeaders))
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Обновляет активный комплект при приёме пакета (без удаления справочника). */
    fun updateKit(
        db: SQLiteDatabase,
        id: String,
        configYaml: String,
        dir: String,
        rows: Int,
        packageType: String,
        packageLabel: String,
        refColumns: List<String>,
        refEmpty: Boolean,
        templateHeaders: List<List<String>>,
    ) {
        db.execSQL(
            "UPDATE kits SET config_yaml = ?, dir = ?, ref_rows = ?, package_type = ?, " +
                "package_label = ?, ref_columns = ?, ref_empty = ?, template_headers = ?, " +
                "imported_at = ? WHERE id = ?",
            arrayOf(
                configYaml, dir, rows, packageType, packageLabel,
                JSONArray(refColumns).toString(), if (refEmpty) 1 else 0,
                headersJson(templateHeaders), System.currentTimeMillis(), id,
            )
        )
    }

    fun referenceCount(kit: String): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM ref WHERE kit = ?", arrayOf(kit)).use { c ->
            if (c.moveToNext()) c.getInt(0) else 0
        }

    fun clearReference(kit: String) {
        writableDatabase.delete("ref", "kit = ?", arrayOf(kit))
    }

    fun insertReference(kit: String, rows: List<RefRow>) {
        insertReference(writableDatabase, kit, rows)
    }

    fun insertReference(db: SQLiteDatabase, kit: String, rows: List<RefRow>) {
        db.beginTransaction()
        try {
            rows.forEach { r ->
                db.insert("ref", null, ContentValues().apply {
                    put("kit", kit)
                    put("pp", r.pp)
                    put("pp_norm", r.pp.trim().uppercase())
                    put("serial", r.serial)
                    put("serial_norm", r.serial.trim().uppercase())
                    put("type", r.type)
                    put("name", r.name)
                    put("name_sap", r.nameSap)
                    put("inv", r.inv)
                    put("cost", r.cost)
                    put("date", r.date)
                    put("place", r.place)
                    put("os", r.os)
                    put("act", r.act)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun headersJson(headers: List<List<String>>): String {
        val arr = JSONArray()
        headers.forEach { row -> arr.put(JSONArray(row)) }
        return arr.toString()
    }

    private fun parseHeaders(json: String?): List<List<String>> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val row = arr.optJSONArray(i) ?: JSONArray()
                (0 until row.length()).map { row.optString(it) }
            }
        }.getOrDefault(emptyList())
    }

    fun jsonStrings(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).map { arr.optString(it) }
        }.getOrDefault(emptyList())
    }

    /** Исходный config.yaml активного комплекта (нужен, если в пакете его нет). */
    fun activeKitYaml(): String? =
        readableDatabase.rawQuery("SELECT config_yaml FROM kits WHERE active = 1 LIMIT 1", null).use { c ->
            if (c.moveToNext()) c.getString(0) else null
        }

    fun activeKit(): KitInfo? {
        readableDatabase.rawQuery(
            "SELECT id, kit_id, city, imported_at, ref_rows, config_yaml, dir, package_type, " +
                "package_label, created_at, dict_version, created_by, ref_columns, ref_empty, " +
                "template_headers FROM kits WHERE active = 1 LIMIT 1",
            null
        ).use { c ->
            if (!c.moveToFirst()) return null
            val yaml = c.getString(5) ?: ""
            val config = runCatching { ConfigParser.parse(yaml) }.getOrNull() ?: return null
            return KitInfo(
                id = c.getString(0),
                kitId = c.getString(1) ?: "",
                city = c.getString(2) ?: "",
                importedAt = c.getLong(3),
                refRows = c.getInt(4),
                config = config,
                templateHeaders = parseHeaders(c.getString(14)),
                dir = c.getString(6) ?: "",
                packageType = c.getString(7) ?: "",
                packageLabel = c.getString(8) ?: "",
                createdAt = c.getString(9) ?: "",
                dictionaryVersion = c.getString(10) ?: "",
                createdBy = c.getString(11) ?: "",
                refColumns = jsonStrings(c.getString(12)),
                refEmpty = c.getInt(13) == 1,
            )
        }
    }

    /**
     * @param exactOnly true — «жёсткий» поиск (полное совпадение), false — «мягкий»
     *                  (сначала точное, затем по вхождению)
     */
    fun findReference(
        kit: String,
        query: String,
        bySerial: Boolean,
        exactOnly: Boolean = false,
    ): List<RefRow> = findReferenceMulti(kit, query, listOf(if (bySerial) "serial" else "pp"), exactOnly)

    /**
     * Поиск по нескольким столбцам справочника в порядке настройки (до 3 столбцов).
     *
     * Сначала перебираются точные совпадения по каждому включённому столбцу, и только если
     * их нет и режим «мягкий» — по вхождению части значения. Порядок столбцов сохраняется
     * в результатах: выше те, что найдены по столбцу с большим приоритетом.
     *
     * @param fields ключи полей [RefRow]: serial, pp, type, name, inv, cost, date, place, os, act
     */
    fun findReferenceMulti(
        kit: String,
        query: String,
        fields: List<String>,
        exactOnly: Boolean = false,
    ): List<RefRow> {
        val norm = query.trim().uppercase()
        if (norm.isEmpty()) return emptyList()
        val columns = fields.mapNotNull { searchColumnOf(it) }.distinct()
        if (columns.isEmpty()) return emptyList()
        val out = ArrayList<RefRow>()
        columns.forEach { column -> out += refRows(kit, "${searchExpr(column)} = ?", norm) }
        if (out.isEmpty() && !exactOnly) {
            columns.forEach { column -> out += refRows(kit, "${searchExpr(column)} LIKE ?", "%$norm%") }
        }
        return out.distinctBy { it.pp + "|" + it.serial }
    }

    private fun searchColumnOf(field: String): String? = when (field) {
        "serial", "pp", "type", "name", "inv", "cost", "date", "place", "os", "act" -> field
        else -> null
    }

    /** Для serial/pp есть нормализованные колонки с индексом, остальные сравниваем в верхнем регистре. */
    private fun searchExpr(column: String): String = when (column) {
        "serial" -> "serial_norm"
        "pp" -> "pp_norm"
        else -> "UPPER($column)"
    }

    private fun refRows(kit: String, where: String, arg: String): List<RefRow> {
        val out = ArrayList<RefRow>()
        readableDatabase.rawQuery(
            "SELECT pp, serial, type, name, inv, cost, date, place, os, act, name_sap FROM ref " +
                "WHERE kit = ? AND $where LIMIT 50",
            arrayOf(kit, arg)
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    RefRow(
                        pp = c.getString(0) ?: "", serial = c.getString(1) ?: "",
                        type = c.getString(2) ?: "", name = c.getString(3) ?: "",
                        nameSap = c.getString(10) ?: "",
                        inv = c.getString(4) ?: "", cost = c.getString(5) ?: "",
                        date = c.getString(6) ?: "", place = c.getString(7) ?: "",
                        os = c.getString(8) ?: "", act = c.getString(9) ?: "",
                    )
                )
            }
        }
        return out
    }

    /**
     * Поиск по любому полю справочника (ключ поиска настраивается в таблице «Сбор данных»).
     * @param field serial / pp / type / name / inv / cost / date / place / os / act
     */
    fun findReferenceBy(kit: String, field: String, query: String): List<RefRow> {
        val norm = query.trim().uppercase()
        if (norm.isEmpty()) return emptyList()
        val column = when (field) {
            "serial" -> "serial_norm"
            "pp" -> "pp_norm"
            "type" -> "type"
            "name" -> "name"
            "inv" -> "inv"
            "cost" -> "cost"
            "date" -> "date"
            "place" -> "place"
            "os" -> "os"
            "act" -> "act"
            else -> return findReference(kit, query, true)
        }
        val expr = if (column.endsWith("_norm")) column else "UPPER($column)"
        val out = ArrayList<RefRow>()
        for (sql in listOf(
            "SELECT pp, serial, type, name, inv, cost, date, place, os, act, name_sap FROM ref WHERE kit = ? AND $expr = ? LIMIT 50",
            "SELECT pp, serial, type, name, inv, cost, date, place, os, act, name_sap FROM ref WHERE kit = ? AND $expr LIKE ? LIMIT 50"
        )) {
            readableDatabase.rawQuery(sql, arrayOf(kit, if (sql.contains("LIKE")) "%$norm%" else norm)).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        RefRow(
                            pp = c.getString(0) ?: "", serial = c.getString(1) ?: "",
                            type = c.getString(2) ?: "", name = c.getString(3) ?: "",
                        nameSap = c.getString(10) ?: "",
                            inv = c.getString(4) ?: "", cost = c.getString(5) ?: "",
                            date = c.getString(6) ?: "", place = c.getString(7) ?: "",
                            os = c.getString(8) ?: "", act = c.getString(9) ?: "",
                        )
                    )
                }
            }
            if (out.isNotEmpty()) break
        }
        return out
    }

    // ---------------------------------------------------------------- реестры

    fun openRegistry(): Registry? {
        readableDatabase.rawQuery(
            "SELECT id, name, created_at, status, kit, closed_at FROM registries WHERE status = 'OPEN' ORDER BY created_at DESC LIMIT 1",
            null
        ).use { c ->
            if (!c.moveToFirst()) return null
            return Registry(c.getString(0), c.getString(1), c.getLong(2), c.getString(3), c.getString(4),
                if (c.isNull(5)) null else c.getLong(5))
        }
    }

    fun createRegistry(name: String, kit: String): Registry = createRegistry(writableDatabase, name, kit)

    fun createRegistry(db: SQLiteDatabase, name: String, kit: String): Registry {
        val id = UUID.randomUUID().toString()
        db.insert("registries", null, ContentValues().apply {
            put("id", id)
            put("name", name)
            put("created_at", System.currentTimeMillis())
            put("status", "OPEN")
            put("kit", kit)
        })
        return Registry(id, name, System.currentTimeMillis(), "OPEN", kit, null)
    }

    fun closeRegistry(id: String) {
        writableDatabase.execSQL(
            "UPDATE registries SET status = 'CLOSED', closed_at = ? WHERE id = ?",
            arrayOf(System.currentTimeMillis(), id)
        )
    }

    fun deleteRegistry(id: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("photos", "record_id IN (SELECT id FROM records WHERE registry = ?)", arrayOf(id))
            db.delete("records", "registry = ?", arrayOf(id))
            db.delete("registries", "id = ?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun registries(): List<Registry> {
        val out = ArrayList<Registry>()
        readableDatabase.rawQuery(
            "SELECT id, name, created_at, status, kit, closed_at FROM registries ORDER BY created_at DESC", null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Registry(c.getString(0), c.getString(1), c.getLong(2), c.getString(3), c.getString(4),
                        if (c.isNull(5)) null else c.getLong(5))
                )
            }
        }
        return out
    }

    // ---------------------------------------------------------------- записи

    fun records(registry: String): List<Record> {
        val out = ArrayList<Record>()
        readableDatabase.rawQuery(
            "SELECT id, registry, serial, pp, type, name, inv, checklist, condition_text, price_text, created_at, updated_at FROM records WHERE registry = ? ORDER BY created_at",
            arrayOf(registry)
        ).use { c ->
            while (c.moveToNext()) {
                val rec = Record(
                    id = c.getString(0), registry = c.getString(1), serial = c.getString(2) ?: "",
                    pp = c.getString(3) ?: "", type = c.getString(4) ?: "", name = c.getString(5) ?: "",
                    inv = c.getString(6) ?: "", condition = c.getString(8) ?: "",
                    price = c.getString(9) ?: "", createdAt = c.getLong(10), updatedAt = c.getLong(11)
                )
                parseChecklist(c.getString(7))?.let { rec.checklist.putAll(it) }
                out.add(rec)
            }
        }
        out.forEach { rec -> rec.photos.putAll(photos(rec.id)) }
        return out
    }

    fun record(id: String): Record? = recordsFor("SELECT * FROM records WHERE id = ?", arrayOf(id)).firstOrNull()

    private fun recordsFor(sql: String, args: Array<String>): List<Record> {
        val out = ArrayList<Record>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val rec = Record(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    registry = c.getString(c.getColumnIndexOrThrow("registry")),
                    serial = c.getString(c.getColumnIndexOrThrow("serial")) ?: "",
                    pp = c.getString(c.getColumnIndexOrThrow("pp")) ?: "",
                    type = c.getString(c.getColumnIndexOrThrow("type")) ?: "",
                    name = c.getString(c.getColumnIndexOrThrow("name")) ?: "",
                    inv = c.getString(c.getColumnIndexOrThrow("inv")) ?: "",
                    condition = c.getString(c.getColumnIndexOrThrow("condition_text")) ?: "",
                    price = c.getString(c.getColumnIndexOrThrow("price_text")) ?: "",
                    createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                    updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
                )
                parseChecklist(c.getString(c.getColumnIndexOrThrow("checklist")))?.let { rec.checklist.putAll(it) }
                out.add(rec)
            }
        }
        out.forEach { rec -> rec.photos.putAll(photos(rec.id)) }
        return out
    }

    fun findBySerial(registry: String, serial: String): Record? {
        val norm = serial.trim().uppercase()
        readRecords(registry).firstOrNull { it.serial.trim().uppercase() == norm }?.let { return it }
        return null
    }

    fun readRecords(registry: String): List<Record> {
        val out = ArrayList<Record>()
        readableDatabase.rawQuery(
            "SELECT id, registry, serial, pp, type, name, inv, checklist, condition_text, price_text, created_at, updated_at FROM records WHERE registry = ?",
            arrayOf(registry)
        ).use { c ->
            while (c.moveToNext()) {
                val rec = Record(
                    id = c.getString(0), registry = c.getString(1), serial = c.getString(2) ?: "",
                    pp = c.getString(3) ?: "", type = c.getString(4) ?: "", name = c.getString(5) ?: "",
                    inv = c.getString(6) ?: "", condition = c.getString(8) ?: "",
                    price = c.getString(9) ?: "", createdAt = c.getLong(10), updatedAt = c.getLong(11)
                )
                parseChecklist(c.getString(7))?.let { rec.checklist.putAll(it) }
                out.add(rec)
            }
        }
        return out
    }

    fun saveRecord(rec: Record) {
        saveRecord(writableDatabase, rec)
    }

    fun saveRecord(db: SQLiteDatabase, rec: Record) {
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("id", rec.id)
                put("registry", rec.registry)
                put("serial", rec.serial)
                put("pp", rec.pp)
                put("type", rec.type)
                put("name", rec.name)
                put("inv", rec.inv)
                put("checklist", JSONObject(rec.checklist as Map<*, *>).toString())
                put("condition_text", rec.condition)
                put("price_text", rec.price)
                put("created_at", if (rec.createdAt == 0L) System.currentTimeMillis() else rec.createdAt)
                put("updated_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("records", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            db.delete("photos", "record_id = ?", arrayOf(rec.id))
            rec.photos.forEach { (slot, p) ->
                db.insert("photos", null, ContentValues().apply {
                    put("record_id", rec.id)
                    put("slot", slot)
                    put("file", p.file)
                    put("size", p.size)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteRecord(id: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("photos", "record_id = ?", arrayOf(id))
            db.delete("records", "id = ?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun photos(recordId: String): Map<Int, PhotoFile> {
        val out = HashMap<Int, PhotoFile>()
        readableDatabase.rawQuery("SELECT slot, file, size FROM photos WHERE record_id = ?", arrayOf(recordId)).use { c ->
            while (c.moveToNext()) {
                out[c.getInt(0)] = PhotoFile(c.getInt(0), c.getString(1) ?: "", c.getLong(2))
            }
        }
        return out
    }

    private fun parseChecklist(json: String?): Map<String, String>? {
        if (json.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(json)
            obj.keys().asSequence().associateWith { obj.optString(it) }
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- журнал

    fun log(kind: String, message: String) {
        writableDatabase.insert("events", null, ContentValues().apply {
            put("ts", System.currentTimeMillis())
            put("kind", kind)
            put("message", message)
        })
    }

    fun events(limit: Int = 200): List<Triple<Long, String, String>> {
        val out = ArrayList<Triple<Long, String, String>>()
        readableDatabase.rawQuery("SELECT ts, kind, message FROM events ORDER BY ts DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) out.add(Triple(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: ""))
        }
        return out
    }

    fun photoDir(context: Context, registry: String): File =
        File(context.filesDir, "photos/$registry").apply { mkdirs() }

    fun jsonArrayOfRecords(records: List<Record>): JSONArray {
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(JSONObject().apply {
                put("serial", r.serial)
                put("pp", r.pp)
                put("type", r.type)
                put("name", r.name)
                put("inv", r.inv)
                put("checklist", JSONObject(r.checklist as Map<*, *>))
                put("photos", JSONObject().apply {
                    r.photos.forEach { (slot, p) -> put(slot.toString(), p.file) }
                })
            })
        }
        return arr
    }

    // ------------------------------------------------------- прайс и шаблоны

    data class PriceRow(
        val vendor: String,
        val model: String,
        val condition: String,
        val price: String,
        val name: String,
    )

    data class TemplatePhoto(val slot: Int, val file: String)

    data class ModelTemplate(
        val model: String,
        val type: String,
        val fields: Map<String, String>,
        val condition: String,
        val price: String,
        val photos: List<TemplatePhoto>,
    )

    fun insertPrices(kit: String, rows: List<PriceRow>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            insertPrices(db, kit, rows)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Прайс всегда из активного комплекта: таблица очищается и заполняется заново. */
    fun insertPrices(db: SQLiteDatabase, kit: String, rows: List<PriceRow>) {
        db.delete("price", null, null)
        rows.forEach { r ->
            db.insert("price", null, ContentValues().apply {
                put("kit", kit)
                put("vendor", r.vendor)
                put("model", r.model)
                put("condition_text", r.condition)
                put("price_text", r.price)
                put("name", r.name)
            })
        }
    }

    fun aliases(): Pair<List<String>, List<String>> {
        val vendors = ArrayList<String>()
        val models = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT vendor FROM price WHERE vendor <> '' ORDER BY vendor", null
        ).use { c -> while (c.moveToNext()) vendors.add(c.getString(0)) }
        readableDatabase.rawQuery(
            "SELECT DISTINCT model FROM price WHERE model <> '' ORDER BY model", null
        ).use { c -> while (c.moveToNext()) models.add(c.getString(0)) }
        return vendors to models
    }

    fun vendors(): List<String> =
        readableDatabase.rawQuery(
            "SELECT DISTINCT vendor FROM price WHERE vendor <> '' ORDER BY vendor", null
        ).use { c -> ArrayList<String>().also { out -> while (c.moveToNext()) out.add(c.getString(0)) } }

    fun models(vendor: String): List<String> =
        readableDatabase.rawQuery(
            "SELECT DISTINCT model FROM price WHERE model <> '' AND (? = '' OR vendor = ?) ORDER BY model",
            arrayOf(vendor, vendor)
        ).use { c -> ArrayList<String>().also { out -> while (c.moveToNext()) out.add(c.getString(0)) } }

    fun conditions(vendor: String, model: String): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT condition_text FROM price WHERE condition_text <> '' AND vendor = ? AND model = ?",
            arrayOf(vendor, model)
        ).use { c -> while (c.moveToNext()) out.add(c.getString(0)) }
        val rank = listOf("Рабочее", "Удовлетворительное", "Дефектное")
        return out.sortedWith(compareBy({ rank.indexOf(it).let { i -> if (i < 0) 99 else i } }, { it }))
    }

    fun priceFor(vendor: String, model: String, condition: String): String =
        readableDatabase.rawQuery(
            "SELECT price_text FROM price WHERE vendor = ? AND model = ? AND condition_text = ? LIMIT 1",
            arrayOf(vendor, model, condition)
        ).use { c -> if (c.moveToNext()) c.getString(0) ?: "" else "" }

    fun insertModelTemplates(kit: String, list: List<ModelTemplate>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            insertModelTemplates(db, kit, list)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Шаблоны всегда из активного комплекта: таблица очищается и заполняется заново. */
    fun insertModelTemplates(db: SQLiteDatabase, kit: String, list: List<ModelTemplate>) {
        db.delete("model_templates", null, null)
        list.forEach { t ->
            db.insert("model_templates", null, ContentValues().apply {
                put("kit", kit)
                put("model", t.model)
                put("type", t.type)
                put("fields", JSONObject(t.fields as Map<*, *>).toString())
                put("condition_text", t.condition)
                put("price_text", t.price)
                put("photos", JSONArray(t.photos.map {
                    JSONObject().put("slot", it.slot).put("file", it.file)
                }).toString())
            })
        }
    }

    fun modelTemplate(model: String): ModelTemplate? =
        readableDatabase.rawQuery(
            "SELECT model, type, fields, condition_text, price_text, photos FROM model_templates " +
                "WHERE model = ? COLLATE NOCASE LIMIT 1",
            arrayOf(model)
        ).use { c ->
            if (!c.moveToNext()) return null
            val fields = HashMap<String, String>()
            runCatching {
                val o = JSONObject(c.getString(2))
                o.keys().forEach { k -> fields[k] = o.optString(k) }
            }
            val photos = ArrayList<TemplatePhoto>()
            runCatching {
                val arr = JSONArray(c.getString(5))
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    photos.add(TemplatePhoto(o.optInt("slot"), o.optString("file")))
                }
            }
            ModelTemplate(
                model = c.getString(0) ?: "",
                type = c.getString(1) ?: "",
                fields = fields,
                condition = c.getString(3) ?: "",
                price = c.getString(4) ?: "",
                photos = photos,
            )
        }

    fun priceCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM price", null).use { c ->
            if (c.moveToNext()) c.getInt(0) else 0
        }

    fun templateCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM model_templates", null).use { c ->
            if (c.moveToNext()) c.getInt(0) else 0
        }

    // ------------------------------------------- фильтры по типу оборудования

    data class PriceIndexRow(val name: String, val vendor: String, val model: String)

    private fun norm(s: String) = s.trim().lowercase().replace('ё', 'е').replace("  ", " ")

    /** Строгое совпадение типа: алиасы чек-листа не расширяют выборку. */
    private fun typeMatches(priceName: String, type: String): Boolean {
        val n = norm(priceName)
        return n.isNotBlank() && n == norm(type)
    }

    private fun priceIndex(): List<PriceIndexRow> {
        val out = ArrayList<PriceIndexRow>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT name, vendor, model FROM price WHERE model <> ''", null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(PriceIndexRow(c.getString(0) ?: "", c.getString(1) ?: "", c.getString(2) ?: ""))
            }
        }
        return out
    }

    fun vendorsForType(type: String, aliases: List<String>): List<String> {
        if (type.isBlank()) return vendors()
        return priceIndex()
            .filter { typeMatches(it.name, type) }
            .map { it.vendor }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    }

    /** Модели только из прайса — ровно для этого типа (и вендора, если он выбран). */
    fun priceModelsForType(type: String, vendor: String): List<String> {
        if (type.isBlank()) return emptyList()
        return priceIndex()
            .filter { typeMatches(it.name, type) }
            .filter { vendor.isBlank() || it.vendor.equals(vendor, true) }
            .map { it.model }
            .distinct()
            .sortedBy { it.lowercase() }
    }

    fun templateModelsForType(type: String, aliases: List<String>): List<String> {
        if (type.isBlank()) return emptyList()
        val out = ArrayList<String>()
        readableDatabase.rawQuery("SELECT DISTINCT model, type FROM model_templates", null).use { c ->
            while (c.moveToNext()) {
                val model = c.getString(0) ?: ""
                val tplType = c.getString(1) ?: ""
                if (model.isNotBlank() && typeMatches(tplType, type)) out.add(model)
            }
        }
        return out.distinct()
    }

    /** Есть ли такая запись в любом реестре. */
    fun findAnyBySerial(serial: String): Record? {
        val value = serial.trim()
        if (value.isBlank()) return null
        val id = readableDatabase.rawQuery(
            "SELECT id FROM records WHERE TRIM(serial) = ? COLLATE NOCASE LIMIT 1",
            arrayOf(value)
        ).use { c -> if (c.moveToNext()) c.getString(0) else null } ?: return null
        return record(id)
    }

    /** Удаляет фото слота из БД сразу, не дожидаясь сохранения записи. */
    fun deletePhoto(recordId: String, slot: Int) {
        if (recordId.isBlank()) return
        writableDatabase.delete("photos", "record_id = ? AND slot = ?", arrayOf(recordId, slot.toString()))
    }

    /** Все модели из шаблонов комплекта (когда тип не выбран). */
    fun allTemplateModels(): List<String> =
        readableDatabase.rawQuery(
            "SELECT DISTINCT model FROM model_templates WHERE model <> '' ORDER BY model", null
        ).use { c -> ArrayList<String>().also { out -> while (c.moveToNext()) out.add(c.getString(0)) } }

    /** Все шаблоны моделей из комплекта. */
    fun kitTemplates(): List<ModelTemplate> {
        val out = ArrayList<ModelTemplate>()
        readableDatabase.rawQuery(
            "SELECT model, type, fields, condition_text, price_text, photos FROM model_templates ORDER BY type, model",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val fields = HashMap<String, String>()
                runCatching {
                    val o = JSONObject(c.getString(2) ?: "{}")
                    o.keys().forEach { k -> fields[k] = o.optString(k) }
                }
                val photos = ArrayList<TemplatePhoto>()
                runCatching {
                    val arr = JSONArray(c.getString(5) ?: "[]")
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        photos.add(TemplatePhoto(o.optInt("slot"), o.optString("file")))
                    }
                }
                out.add(
                    ModelTemplate(
                        model = c.getString(0) ?: "",
                        type = c.getString(1) ?: "",
                        fields = fields,
                        condition = c.getString(3) ?: "",
                        price = c.getString(4) ?: "",
                        photos = photos,
                    )
                )
            }
        }
        return out
    }
}
