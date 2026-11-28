package ru.kovtun.salemaker.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Тип пакета АПК. Значения — по правилам разбора `docs/APK_PACKAGE_PARSING.md`, раздел 2.
 * Старое значение `registry` — синоним `custom_list`.
 */
enum class KitType(val raw: String, val label: String) {
    SERVICE_UPDATE("service_update", "Служебное обновление"),
    REFERENCE_ONLY("reference_only", "Только справочник оборудования"),
    CUSTOM_LIST("custom_list", "Произвольный список"),
    FULL("full", "Полный пакет");

    /** Меняется ли справочник (для `service_update` — только при его отсутствии). */
    val replacesReference: Boolean get() = this == REFERENCE_ONLY || this == FULL

    companion object {
        fun of(raw: String?): KitType? = when (raw?.trim()?.lowercase()) {
            "service_update" -> SERVICE_UPDATE
            "reference_only" -> REFERENCE_ONLY
            "custom_list", "registry" -> CUSTOM_LIST      // registry — старое имя
            "full" -> FULL
            else -> null
        }
    }
}

/** Ошибка формата пакета: сообщение показывается оператору как есть. */
class KitFormatException(message: String) : Exception(message)

/** Что происходит со справочником оборудования при приёме пакета. */
enum class ReferenceAction(val label: String, val short: String) {
    REPLACE("Справочник будет заменён", "заменён"),
    KEEP("Справочник сохраняется (service_update)", "сохранён"),
    CREATE_EMPTY("Справочник пуст — будет создана схема", "создан пустым"),
    NONE("Справочник не меняется", "не менялся"),
}

/** Сценарии приёма по типу пакета (`docs/APK_PACKAGE_PARSING.md`, раздел 5). */
object KitScenario {
    fun referenceAction(type: KitType, existingRows: Int): ReferenceAction = when (type) {
        KitType.CUSTOM_LIST -> ReferenceAction.NONE
        KitType.SERVICE_UPDATE -> if (existingRows > 0) ReferenceAction.KEEP else ReferenceAction.CREATE_EMPTY
        KitType.REFERENCE_ONLY, KitType.FULL -> ReferenceAction.REPLACE
    }
}

/** Раздел пакета: файл, режим (schema/data), строки, колонки, обезличенные поля. */
data class KitSection(
    val file: String,
    val mode: String = "data",
    val rows: Int = 0,
    val columns: List<String> = emptyList(),
    val anonymizedFields: List<String> = emptyList(),
    val headerRow: Int = 1,
    val startRow: Int = 0,
) {
    val isSchema: Boolean get() = mode == "schema"
}

/** Запись `files[]` манифеста: имя, вид, размер, SHA-256. */
data class KitFileSpec(
    val name: String,
    val kind: String,
    val size: Long,
    val sha256: String,
    val rows: Int = 0,
    val mode: String = "",
)

/** Параметры обезличивания (раздел 6 правил). */
data class KitAnonymization(
    val enabled: Boolean,
    val algorithm: String,
    val alphabet: String,
    val includeCyrillic: Boolean,
    val fields: List<String>,
    val passwordHashInput: String,
)

/**
 * Манифест пакета АПК `salemaker.apk-kit/1`, format_version 2.
 * Схема: `docs/apk-package-manifest.schema.json`.
 */
data class ApkManifest(
    val formatVersion: Int,
    val type: KitType,
    val typeLabel: String,
    val kitId: String,
    val createdAt: String,
    val createdBy: String,
    val city: String,
    val dictionaryVersion: String,
    val minAppVersion: String,
    val delimiter: String,
    val hasBom: Boolean,
    val files: List<KitFileSpec>,
    val reference: KitSection?,
    val priceReference: KitSection?,
    val registryTemplate: KitSection?,
    val registry: KitSection?,
    val templates: KitSection?,
    val anonymization: KitAnonymization?,
    val passwordHash: String,
    val notes: List<String>,
) {
    /** Пакет обезличен: без транспортного пароля справочник не восстановить. */
    val needsPassword: Boolean get() = anonymization?.enabled == true && passwordHash.isNotBlank()

    fun file(name: String): KitFileSpec? = files.firstOrNull { it.name == name }

    /** Есть ли файл в пакете (по списку `files[]`). */
    fun has(name: String): Boolean = files.any { it.name == name }

    /** Обезличенные поля конкретного раздела с откатом на общий список. */
    fun anonymizedFor(section: KitSection?): List<String> =
        section?.anonymizedFields?.takeIf { it.isNotEmpty() } ?: anonymization?.fields.orEmpty()

    companion object {
        const val SCHEMA = "salemaker.apk-kit/1"
        const val SUPPORTED_FORMAT = 2

        /** Алфавит обезличивания по умолчанию: A-Z, a-z, 0-9. */
        const val DEFAULT_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

        fun parse(text: String): ApkManifest = parse(JSONObject(text))

        fun parse(json: JSONObject): ApkManifest {
            val schema = json.optString("schema").trim()
            if (schema != SCHEMA) {
                throw KitFormatException("Неподдерживаемая схема пакета: «$schema» (нужна $SCHEMA)")
            }
            if (!json.has("format_version") || json.isNull("format_version")) {
                throw KitFormatException(
                    "Пакет устаревшего формата (нет format_version) — XLSX-комплекты не принимаются, " +
                        "соберите пакет заново в SaleMaker"
                )
            }
            val version = json.optInt("format_version", 0)
            if (version < SUPPORTED_FORMAT) {
                throw KitFormatException("Формат пакета $version устарел, поддерживается $SUPPORTED_FORMAT")
            }
            if (version > SUPPORTED_FORMAT) {
                throw KitFormatException(
                    "Формат пакета $version новее поддерживаемого ($SUPPORTED_FORMAT) — обновите приложение"
                )
            }

            val rawType = json.optString("package_type")
            val type = KitType.of(rawType) ?: throw KitFormatException("Неизвестный тип пакета: «$rawType»")

            val kitId = json.optString("kit_id").trim()
            if (kitId.isEmpty()) throw KitFormatException("В manifest.json нет kit_id")

            val filesJson = json.optJSONArray("files")
                ?: throw KitFormatException("В manifest.json нет списка файлов")
            val files = ArrayList<KitFileSpec>()
            for (i in 0 until filesJson.length()) {
                val f = filesJson.optJSONObject(i) ?: continue
                val name = f.optString("name").trim()
                if (name.isEmpty()) continue
                val sha = f.optString("sha256").trim().lowercase()
                if (sha.length != 64) {
                    throw KitFormatException("У файла $name некорректная контрольная сумма SHA-256")
                }
                files.add(
                    KitFileSpec(
                        name = name,
                        kind = f.optString("kind"),
                        size = f.optLong("size", -1),
                        sha256 = sha,
                        rows = f.optInt("rows", 0),
                        mode = f.optString("mode"),
                    )
                )
            }
            if (files.isEmpty()) throw KitFormatException("В manifest.json пустой список файлов")

            val csv = json.optJSONObject("csv")
                ?: throw KitFormatException("В manifest.json нет блока csv")
            val encoding = csv.optString("encoding", "UTF-8")
            if (!encoding.equals("UTF-8", true) && !encoding.equals("utf8", true)) {
                throw KitFormatException("Неподдерживаемая кодировка CSV: $encoding")
            }
            val delimiter = csv.optString("delimiter", ";").ifBlank { ";" }

            val contents = json.optJSONObject("contents")
            val refSection = sectionOf(json.optJSONObject("reference"), contents?.optString("reference"))
            val anonymization = anonymizationOf(json.optJSONObject("anonymization"))
            val passwordHash = json.optString("transport_password_sha256").trim().lowercase()
            if (anonymization?.enabled == true && passwordHash.isNotEmpty() && passwordHash.length != 64) {
                throw KitFormatException("В manifest.json некорректный transport_password_sha256")
            }

            return ApkManifest(
                formatVersion = version,
                type = type,
                typeLabel = json.optString("package_type_label").ifBlank { type.label },
                kitId = kitId,
                createdAt = json.optString("created_at"),
                createdBy = json.optString("created_by"),
                city = json.optString("city"),
                dictionaryVersion = json.optString("dictionary_version"),
                minAppVersion = json.optString("min_app_version"),
                delimiter = delimiter,
                hasBom = csv.optBoolean("bom", true),
                files = files,
                reference = refSection,
                priceReference = sectionOf(json.optJSONObject("price_reference")),
                registryTemplate = sectionOf(json.optJSONObject("registry_template")),
                registry = sectionOf(json.optJSONObject("registry")),
                templates = sectionOf(json.optJSONObject("templates")),
                anonymization = anonymization,
                passwordHash = passwordHash,
                notes = json.optJSONArray("notes")?.let { arr ->
                    (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                }.orEmpty(),
            )
        }

        private fun sectionOf(o: JSONObject?, modeHint: String? = null): KitSection? {
            if (o == null) return null
            return KitSection(
                file = o.optString("file"),
                mode = o.optString("mode").ifBlank { modeHint ?: "data" }.ifBlank { "data" },
                rows = o.optInt("rows", 0),
                columns = strings(o.optJSONArray("columns")),
                anonymizedFields = strings(o.optJSONArray("anonymized_fields")),
                headerRow = o.optInt("header_row", 1).coerceAtLeast(1),
                startRow = o.optInt("start_row", 0),
            )
        }

        private fun anonymizationOf(o: JSONObject?): KitAnonymization? {
            if (o == null) return null
            val algorithm = o.optString("algorithm", "substitution-v3")
            val alphabet = o.optString("alphabet")
            return KitAnonymization(
                enabled = o.optBoolean("enabled", false),
                algorithm = algorithm.ifBlank { "substitution-v3" },
                alphabet = alphabet.ifBlank {
                    if (o.optBoolean("include_cyrillic", false)) CYRILLIC_ALPHABET else DEFAULT_ALPHABET
                },
                includeCyrillic = o.optBoolean("include_cyrillic", false),
                fields = strings(o.optJSONArray("fields")),
                passwordHashInput = o.optString("password_hash_input", Transport.PASSWORD_INPUT),
            )
        }

        private fun strings(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        }

        /** Алфавит с кириллицей: A-Z, a-z, 0-9, А-Я, а-я (126 символов). */
        val CYRILLIC_ALPHABET: String =
            DEFAULT_ALPHABET + ('А'..'Я').filter { it != 'Ё' }.joinToString("") +
                ('а'..'я').filter { it != 'ё' }.joinToString("")
    }
}
