package ru.kovtun.salemaker.data

/**
 * Разбор разделов пакета АПК: справочник оборудования, справочник цен и произвольный список.
 *
 * Правила — `docs/APK_PACKAGE_PARSING.md`. Колонки сопоставляются по имени
 * (регистр, «ё» и знаки препинания не важны), дубликаты заголовков — по позиции из манифеста.
 * Обезличенные поля восстанавливаются по номеру записи в CSV (нумерация с 1).
 */
internal object KitSections {

    class ParsedReference(val columns: List<String>, val rows: List<RefRow>)

    // ------------------------------------------------------------------ справочник

    fun reference(
        text: String,
        manifest: ApkManifest,
        config: ConfigParser.Config,
        cipher: Transport.Cipher?,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): ParsedReference {
        val section = manifest.reference
        var headers: List<String> = section?.columns.orEmpty()
        var index = ColumnIndex(headers)
        var masked: Set<Int> = emptySet()
        val rows = ArrayList<RefRow>()
        Csv.forEachRow(
            text = text,
            delimiter = manifest.delimiter.firstOrNull(),
            onHeader = { csvHeaders ->
                if (csvHeaders.isNotEmpty()) headers = csvHeaders
                index = ColumnIndex(headers, section?.columns)
                masked = maskedPositions(index, manifest.anonymizedFor(section))
            },
            onRow = { number, raw ->
                val cells = restoreRow(raw, masked, cipher, number)
                // строка без единого значения не несёт данных; остальные принимаем целиком,
                // даже если у оборудования нет серийного номера
                if (cells.all { it.isBlank() }) return@forEachRow
                fun pick(vararg names: String): String {
                    names.forEach { name ->
                        val p = index.indexOf(name)
                        if (p >= 0 && p < cells.size) return cells[p].trim()
                    }
                    return ""
                }
                rows.add(
                    RefRow(
                        pp = pick(config.ppColumn, "Номер по п/п на устройстве"),
                        serial = pick(config.serialColumn, "Серийный номер"),
                        type = pick(config.equipmentTypeColumn, "Тип оборудования"),
                        name = pick("Наименование в SAP"),
                        inv = pick("Инв.номер"),
                        cost = pick("Остаточная стоимость"),
                        date = excelDateText(pick("Дата ввода в эксплуатацию")),
                        place = pick("Местонахождение"),
                        os = pick("ОС (на балансе/Внесистемный учет)", "ОС (на балансе/внесистемный)"),
                        act = pick("акт УИ", "Акт УИ"),
                    )
                )
                if (rows.size % 500 == 0) onProgress(rows.size, 0)
            },
        )
        onProgress(rows.size, rows.size)
        return ParsedReference(headers, rows)
    }

    // ------------------------------------------------------------------ цены

    fun prices(text: String, manifest: ApkManifest, config: ConfigParser.Config): List<Store.PriceRow> {
        val table = Csv.parse(text, manifest.delimiter.firstOrNull())
        val index = ColumnIndex(table.headers, manifest.priceReference?.columns)
        val out = ArrayList<Store.PriceRow>()
        // цена ищется по паре вендор+модель+состояние, поэтому повтор той же тройки не нужен
        val seen = HashSet<String>()
        table.rows.forEach { row ->
            fun pick(vararg names: String): String {
                names.forEach { name ->
                    val p = index.indexOf(name)
                    if (p >= 0 && p < row.size) return row[p].trim()
                }
                return ""
            }
            val vendor = pick(config.price.vendorColumn, "Вендор")
            val model = pick(config.price.modelColumn, "Модель")
            if (vendor.isBlank() && model.isBlank()) return@forEach
            val condition = pick(config.price.conditionColumn, "Состояние ТМЦ")
            val key = listOf(vendor, model, condition).joinToString("|") { it.lowercase() }
            if (!seen.add(key)) return@forEach
            out.add(
                Store.PriceRow(
                    vendor = vendor,
                    model = model,
                    condition = condition,
                    price = pick(config.price.priceColumn, "Начальная цена реализации"),
                    name = pick(config.price.nameColumn, "Наименование"),
                )
            )
        }
        return out
    }

    // ------------------------------------------------------------------ реестр

    /**
     * Произвольный список: колонки сопоставляются по порядку из `registry.columns`,
     * при совпадении имён — по позиции, а не по первому имени.
     */
    fun registry(
        text: String,
        manifest: ApkManifest,
        config: ConfigParser.Config,
        cipher: Transport.Cipher?,
        headers: List<String> = emptyList(),
    ): List<Record> {
        val section = manifest.registry
        var index = ColumnIndex(headers, section?.columns)
        var masked: Set<Int> = emptySet()
        val records = ArrayList<Record>()
        var parsed = headers
        Csv.forEachRow(
            text = text,
            delimiter = manifest.delimiter.firstOrNull(),
            onHeader = { csvHeaders ->
                if (csvHeaders.isNotEmpty()) parsed = csvHeaders
                index = ColumnIndex(parsed, section?.columns)
                masked = maskedPositions(index, manifest.anonymizedFor(section))
            },
            onRow = { number, raw ->
                val cells = restoreRow(raw, masked, cipher, number)
                fun pick(vararg names: String): String {
                    names.forEach { name ->
                        val p = index.indexOf(name)
                        if (p >= 0 && p < cells.size) return cells[p].trim()
                    }
                    return ""
                }
                val serial = pick("Серийный номер")
                val pp = pick(config.ppColumn, "Номер по п/п на устройстве")
                if (serial.isBlank() && pp.isBlank()) return@forEachRow
                val type = pick(config.equipmentTypeColumn, "Тип оборудования")
                val checklist = HashMap<String, String>()
                config.checklistFor(type)?.fields?.forEach { field ->
                    val value = pick(field.label.ifBlank { field.id })
                    if (value.isNotEmpty()) checklist[field.id] = value
                }
                records.add(
                    Record(
                        id = java.util.UUID.randomUUID().toString(),
                        registry = "",
                        serial = serial,
                        pp = pp,
                        type = type,
                        name = pick("Наименование в SAP"),
                        inv = pick("Инв.номер"),
                        checklist = checklist,
                        condition = pick("Качество оборудования", "Состояние ТМЦ"),
                        price = pick("ЦЕНА реализации", "Начальная цена"),
                    )
                )
            },
        )
        return records
    }

    // ------------------------------------------------------------------ общее

    /** Позиции колонок, значения которых обезличены. */
    private fun maskedPositions(index: ColumnIndex, fields: List<String>): Set<Int> {
        if (fields.isEmpty()) return emptySet()
        val out = HashSet<Int>()
        fields.forEach { field ->
            val p = index.indexOf(field)
            if (p >= 0) out.add(p)
        }
        return out
    }

    private fun restoreRow(
        row: List<String>,
        masked: Set<Int>,
        cipher: Transport.Cipher?,
        number: Int,
    ): List<String> {
        if (masked.isEmpty() || cipher == null) return row
        return row.mapIndexed { position, value ->
            if (position in masked) cipher.restore(value, number) else value
        }
    }
}
