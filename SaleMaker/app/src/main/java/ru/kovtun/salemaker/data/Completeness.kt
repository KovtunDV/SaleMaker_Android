package ru.kovtun.salemaker.data

import android.content.Context

/**
 * Полнота карточки записи — единая проверка для всей программы.
 *
 * Считается неполной, если не заполнены обязательные для работы поля: серийный номер,
 * тип оборудования, связка «вендор → модель → состояние» (она обязательна с 1.28.0),
 * обязательные поля чек-листа выбранного типа и обязательные фото.
 *
 * Цена сюда не входит: она вычисляется по связке из прайса, и «исправить» её вручную нельзя.
 */
object Completeness {

    /** Настройка: запрещать формирование реестра при неполных карточках. */
    const val KEY_STRICT = "data_quality_control"

    fun problems(rec: Record, config: ConfigParser.Config?): List<String> {
        val out = ArrayList<String>()
        if (rec.serial.isBlank()) out.add("нет серийного номера")
        if (rec.type.isBlank()) out.add("не выбран тип оборудования")
        if (rec.checklist["manufacturer"].orEmpty().isBlank()) out.add("не выбран вендор")
        if (rec.checklist["model"].orEmpty().isBlank()) out.add("не выбрана модель")
        if (rec.condition.isBlank()) out.add("не выбрано состояние")
        config?.checklistFor(rec.type)?.fields?.forEach { field ->
            if (field.required && rec.checklist[field.id].isNullOrBlank()) {
                out.add("не заполнено: ${field.label}")
            }
        }
        config?.photoSlots?.filter { it.required }?.forEach { slot ->
            if (rec.photos[slot.slot] == null) out.add("нет обязательного фото ${slot.slot}")
        }
        return out
    }

    fun isComplete(rec: Record, config: ConfigParser.Config?): Boolean =
        problems(rec, config).isEmpty()

    /** Проблемные карточки реестра: пусто — реестр можно формировать без оговорок. */
    fun incomplete(
        records: List<Record>,
        config: ConfigParser.Config?,
    ): List<Pair<Record, List<String>>> =
        records.map { it to problems(it, config) }.filter { it.second.isNotEmpty() }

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
