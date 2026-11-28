package ru.kovtun.salemaker.data

import android.content.Context

/**
 * Полнота карточки записи — единая проверка для всей программы.
 *
 * Считается неполной, если не заполнены обязательные поля: серийный номер, тип оборудования,
 * связка «вендор → модель → состояние» (по настройке приложения, см. [chainRequired]),
 * обязательные поля чек-листа выбранного типа и **обязательные фото этого чек-листа**.
 *
 * Обязательность полей и фото берётся строго из `config.yaml` того чек-листа, который
 * соответствует типу оборудования: у «Монитор» фото 3 может быть необязательным, хотя
 * у «ПК» — обязательное.
 *
 * Цена сюда не входит: она вычисляется по связке из прайса, и «исправить» её вручную нельзя.
 */
object Completeness {

    /** Настройка: запрещать формирование реестра при неполных карточках. */
    const val KEY_STRICT = "data_quality_control"

    /**
     * Настройка обязательности связки «вендор → модель → состояние»:
     * `""` — по конфигурации чек-листа, `"1"` — требовать всегда, `"0"` — не требовать.
     */
    const val KEY_CHAIN = "chain_required"

    const val CHAIN_CONFIG = ""
    const val CHAIN_ON = "1"
    const val CHAIN_OFF = "0"

    fun chainMode(context: Context): String = Util.settings(context)[KEY_CHAIN] ?: CHAIN_CONFIG

    fun setChainMode(context: Context, mode: String) =
        Util.saveSetting(context, KEY_CHAIN, if (mode in listOf(CHAIN_ON, CHAIN_OFF)) mode else CHAIN_CONFIG)

    /**
     * Требуется ли связка для этого типа оборудования.
     *
     * Приоритет у настройки приложения: «требовать» / «не требовать». Если настройка не задана,
     * решает конфигурация — связка нужна, когда чек-лист помечает «Производитель» и «Модель»
     * обязательными (`required: true`).
     */
    fun chainRequired(mode: String, config: ConfigParser.Config?, type: String?): Boolean {
        when (mode) {
            CHAIN_ON -> return true
            CHAIN_OFF -> return false
        }
        val checklist = config?.checklistFor(type) ?: return false
        fun required(id: String): Boolean = checklist.fields.firstOrNull { it.id == id }?.required == true
        return required("manufacturer") && required("model")
    }

    /** Поля связки: их обязательность задаёт настройка приложения, а не `required` чек-листа. */
    val CHAIN_FIELDS = setOf("manufacturer", "model")

    /** Проблемы карточки для конкретной настройки связки. */
    fun problems(
        rec: Record,
        config: ConfigParser.Config?,
        chainRequired: Boolean = true,
    ): List<String> {
        val out = ArrayList<String>()
        if (rec.serial.isBlank()) out.add("нет серийного номера")
        if (rec.type.isBlank()) out.add("не выбран тип оборудования")
        if (chainRequired) {
            if (rec.checklist["manufacturer"].orEmpty().isBlank()) out.add("не выбран вендор")
            if (rec.checklist["model"].orEmpty().isBlank()) out.add("не выбрана модель")
            if (rec.condition.isBlank()) out.add("не выбрано состояние")
        }
        config?.checklistFor(rec.type)?.fields?.forEach { field ->
            // связка проверяется выше по настройке приложения — поле чек-листа её не дублирует
            if (field.id in CHAIN_FIELDS) return@forEach
            if (field.required && rec.checklist[field.id].isNullOrBlank()) {
                out.add("не заполнено: ${field.label}")
            }
        }
        // обязательность фото — строго по чек-листу этого типа
        config?.photoSlotsFor(rec.type)?.filter { it.required }?.forEach { slot ->
            if (rec.photos[slot.slot] == null) out.add("нет обязательного фото ${slot.slot}")
        }
        return out
    }

    fun isComplete(
        rec: Record,
        config: ConfigParser.Config?,
        chainRequired: Boolean = true,
    ): Boolean = problems(rec, config, chainRequired).isEmpty()

    /** Проблемные карточки реестра: пусто — реестр можно формировать без оговорок. */
    fun incomplete(
        records: List<Record>,
        config: ConfigParser.Config?,
        chainRequired: (Record) -> Boolean = { true },
    ): List<Pair<Record, List<String>>> =
        records.map { it to problems(it, config, chainRequired(it)) }.filter { it.second.isNotEmpty() }

    /**
     * Контроль полноты данных: включён — формирование реестра запрещено до исправления,
     * выключен — реестр формируется с предупреждением и списком проблемных карточек.
     */
    fun strict(context: Context): Boolean = Util.settings(context)[KEY_STRICT] == "1"

    fun setStrict(context: Context, on: Boolean) =
        Util.saveSetting(context, KEY_STRICT, if (on) "1" else "0")

    /** Короткая строка для списка проблем: «701790930950R — не выбрана модель; …». */
    fun summary(rec: Record, problems: List<String>): String =
        rec.serial.ifBlank { "без номера" } + " — " + problems.joinToString("; ")
}
