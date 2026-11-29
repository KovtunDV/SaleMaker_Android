package ru.kovtun.salemaker.data

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

/** Разбор config.yaml комплекта АПК. */
object ConfigParser {

    data class Semantic(
        val key: String,
        val label: String,
        val templateColumn: String?,
        val excelColumn: String?,
        val values: List<String>,
        val required: Boolean,
    )

    data class ColumnMap(
        val refName: String,
        val templateColumn: String?,
        val excelColumn: String?,
        val required: Boolean,
    )

    data class Field(
        val id: String,
        val label: String,
        val type: String,
        val required: Boolean,
        val values: List<String>,
        val default: String?,
    )

    data class Checklist(
        val name: String,
        val startColumn: Int,
        val aliases: List<String>,
        val fields: List<Field>,
        /** Слоты фото этого чек-листа — подсказки на пустых кнопках (могут отличаться по типам). */
        val photoSlots: List<PhotoSlot> = emptyList(),
    )

    data class PhotoSlot(
        val slot: Int,
        val excelColumn: String,
        val required: Boolean,
        val hint: String,
    )

    data class TemplateCfg(
        val headerRow: Int,
        val startRow: Int,
        val sheet: String,
        /** Путь к шаблону внутри пакета (например, `Spav/template.xlsx`). */
        val path: String = "",
    )

    data class ApkCfg(
        val maxRegistryRows: Int = 1000,
        val photoMaxSizeKb: Int = 200,
        val packageIncludeCsv: Boolean = true,
        val packageIncludeJson: Boolean = true,
        val packageIncludeMeta: Boolean = false,
        val photoCellMode: String = "filename",
        val allowManualWithoutReference: Boolean = true,
    )

    data class PackageCfg(val nameColumns: List<String>, val datetimeFormat: String)

    data class PriceCfg(
        val headerRow: Int = 3,
        val nameColumn: String = "Наименование",
        val vendorColumn: String = "Вендор",
        val modelColumn: String = "Модель",
        val conditionColumn: String = "Состояние ТМЦ",
        val priceColumn: String = "Начальная цена реализации",
        val templateConditionCol: String = "P",
        val templatePriceCol: String = "Q",
    )

    data class Config(
        val semantics: List<Semantic>,
        val columnMapping: List<ColumnMap>,
        val checklists: Map<String, Checklist>,
        val equipmentTypes: List<String>,
        val photoSlots: List<PhotoSlot>,
        val template: TemplateCfg,
        val apk: ApkCfg,
        val packageCfg: PackageCfg,
        val serialColumn: String,
        val ppColumn: String,
        val equipmentTypeColumn: String,
        val price: PriceCfg,
    ) {
        /** Чек-лист по типу оборудования с учётом aliases. */
        fun checklistFor(type: String?): Checklist? {
            if (type.isNullOrBlank()) return null
            val t = type.trim()
            checklists[t]?.let { return it }
            return checklists.values.firstOrNull { def ->
                def.aliases.any { it.equals(t, ignoreCase = true) }
            }
        }

        fun semantic(key: String): Semantic? = semantics.firstOrNull { it.key == key }

        /**
         * Слоты фото для типа оборудования: свои у найденного чек-листа,
         * иначе общие (первый чек-лист, где они заданы).
         *
         * Обязательность слота берётся строго из конфигурации этого чек-листа:
         * у «Монитор» фото 3 может быть необязательным, хотя у «ПК» — обязательное.
         */
        fun photoSlotsFor(type: String?): List<PhotoSlot> {
            val own = checklistFor(type)?.photoSlots.orEmpty()
            return own.ifEmpty { photoSlots }
        }
    }

    fun parse(text: String): Config {
        val options = LoaderOptions().apply { maxAliasesForCollections = 2000; codePointLimit = 64 * 1024 * 1024 }
        val yaml = Yaml(SafeConstructor(options))
        val root = yaml.load<Map<String, Any?>>(text) ?: emptyMap()

        val semantics = list(root["semantic"]).mapNotNull { item ->
            val m = map(item) ?: return@mapNotNull null
            val key = str(m["key"]) ?: return@mapNotNull null
            Semantic(
                key = key,
                label = str(m["label"]) ?: key,
                templateColumn = str(m["template_column"]),
                excelColumn = str(m["excel_column"]),
                values = strings(m["values"]),
                required = bool(m["required"]) ?: (key in setOf("city_ctx", "warehouse", "resp_launch")),
            )
        }

        val columnMapping = map(root["column_mapping"])?.mapNotNull { (k, v) ->
            when (v) {
                is Map<*, *> -> ColumnMap(
                    refName = str(v["ref"]) ?: k,
                    templateColumn = k,
                    excelColumn = str(v["excel_column"]),
                    required = bool(v["required"]) ?: false,
                )
                is String -> ColumnMap(refName = v, templateColumn = k, excelColumn = null, required = false)
                else -> null
            }
        } ?: emptyList()

        val checklists = LinkedHashMap<String, Checklist>()
        map(root["checklists"])?.forEach { (name, value) ->
            val m = map(value) ?: return@forEach
            val fields = list(m["fields"]).mapNotNull { f ->
                val fm = map(f) ?: return@mapNotNull null
                Field(
                    id = str(fm["id"]) ?: return@mapNotNull null,
                    label = str(fm["label"]) ?: "",
                    type = str(fm["type"]) ?: "text",
                    required = bool(fm["required"]) ?: false,
                    values = strings(fm["values"]),
                    default = str(fm["default"]),
                )
            }
            checklists[name] = Checklist(
                name = name,
                startColumn = startColumnOf(m["checklist_start_column"]),
                aliases = strings(m["aliases"]),
                fields = fields,
                photoSlots = list(m["photo_slots"]).mapNotNull { s ->
                    val sm = map(s) ?: return@mapNotNull null
                    PhotoSlot(
                        slot = int(sm["slot"]) ?: return@mapNotNull null,
                        excelColumn = str(sm["excel_column"]) ?: "",
                        required = bool(sm["required"]) ?: false,
                        hint = str(sm["hint"]) ?: "",
                    )
                },
            )
        }

        // фото-слоты берём из первого чек-листа, где они заданы (они общие)
        val firstWithSlots = map(root["checklists"])?.values?.firstOrNull {
            map(it)?.get("photo_slots") != null
        }
        val slots = list(map(firstWithSlots)?.get("photo_slots")).mapNotNull { s ->
            val sm = map(s) ?: return@mapNotNull null
            PhotoSlot(
                slot = int(sm["slot"]) ?: return@mapNotNull null,
                excelColumn = str(sm["excel_column"]) ?: "",
                required = bool(sm["required"]) ?: false,
                hint = str(sm["hint"]) ?: "",
            )
        }

        val template = map(root["template"]) ?: emptyMap()
        val reference = map(root["reference"]) ?: emptyMap()
        val apk = map(root["apk"]) ?: emptyMap()
        val pkg = map(root["package"]) ?: emptyMap()
        val priceMap = map(root["price_reference"]) ?: emptyMap()

        return Config(
            semantics = semantics,
            columnMapping = columnMapping,
            checklists = checklists,
            equipmentTypes = strings(root["equipment_types"]),
            photoSlots = slots,
            template = TemplateCfg(
                headerRow = int(template["header_row"]) ?: 1,
                startRow = int(template["start_row"]) ?: 3,
                sheet = str(template["sheet"]) ?: "0",
                path = str(template["path"]) ?: "",
            ),
            apk = ApkCfg(
                maxRegistryRows = int(apk["max_registry_rows"]) ?: 1000,
                photoMaxSizeKb = int(apk["photo_max_size_kb"]) ?: 200,
                packageIncludeCsv = bool(apk["package_include_csv"]) ?: true,
                packageIncludeJson = bool(apk["package_include_json"]) ?: true,
                packageIncludeMeta = bool(apk["package_include_meta"]) ?: false,
                photoCellMode = str(root["photo_cell_mode"]) ?: "filename",
                allowManualWithoutReference = bool(apk["allow_manual_without_reference"]) ?: true,
            ),
            packageCfg = PackageCfg(
                nameColumns = strings(pkg["name_columns"]),
                datetimeFormat = str(pkg["datetime_format"]) ?: "%Y-%m-%d_%H_%M",
            ),
            serialColumn = str(reference["serial_column"]) ?: "Серийный номер",
            ppColumn = "Номер по п/п на устройстве",
            equipmentTypeColumn = str(root["equipment_type_column"]) ?: "Тип оборудования",
            price = PriceCfg(
                headerRow = int(priceMap["header_row"]) ?: 3,
                nameColumn = str(priceMap["name_column"]) ?: "Наименование",
                vendorColumn = str(priceMap["vendor_column"]) ?: "Вендор",
                modelColumn = str(priceMap["model_column"]) ?: "Модель",
                conditionColumn = str(priceMap["condition_column"]) ?: "Состояние ТМЦ",
                priceColumn = str(priceMap["price_column"]) ?: "Начальная цена реализации",
                templateConditionCol = str(priceMap["template_condition_excel_column"]) ?: "P",
                templatePriceCol = str(priceMap["template_price_excel_column"]) ?: "Q",
            ),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun map(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>

    private fun list(v: Any?): List<Any?> = (v as? List<Any?>) ?: emptyList()

    private fun str(v: Any?): String? = when (v) {
        null -> null
        is String -> v
        // YAML-парсер превращает 2026-11-01 в java.util.Date — возвращаем исходный текст
        is java.util.Date -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(v)
        else -> v.toString()
    }

    private fun int(v: Any?): Int? = when (v) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull()
        else -> null
    }

    /**
     * `checklist_start_column` в комплекте может быть числом (57) или буквой колонки («CA»).
     * Раньше буквенное значение не разбиралось и все чек-листы падали в колонку 57 —
     * данные принтера попадали в блок «ПК/Ноутбуки».
     */
    private fun startColumnOf(v: Any?): Int {
        val n = int(v)
        if (n != null && n > 0) return n
        val letters = str(v)?.trim()?.uppercase()?.takeWhile { it in 'A'..'Z' }.orEmpty()
        if (letters.isNotEmpty()) {
            val index = XlsxReader.columnIndex(letters)      // 0-based
            if (index >= 0) return index + 1
        }
        return 57
    }

    private fun bool(v: Any?): Boolean? = when (v) {
        is Boolean -> v
        is String -> v.equals("true", true) || v == "да"
        else -> null
    }

    private fun strings(v: Any?): List<String> = list(v).mapNotNull { str(it) }
}
