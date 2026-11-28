package ru.kovtun.salemaker.data

import ru.kovtun.salemaker.AutoColumn

/** Поля справочника, доступные для автоподстановки в таблицу «Сбор данных». */
object RefFields {
    val list = listOf(
        "serial" to "Серийный номер",
        "pp" to "Номер п/п",
        "type" to "Тип оборудования",
        "name" to "Наименование",
        "inv" to "Инвентарный номер",
        "cost" to "Остаточная стоимость",
        "date" to "Дата",
        "place" to "Местонахождение",
        "os" to "На балансе",
        "act" to "Акт",
    )

    fun label(key: String): String = list.firstOrNull { it.first == key }?.second ?: key

    fun value(row: RefRow, key: String): String = when (key) {
        "serial" -> row.serial
        "pp" -> row.pp
        "type" -> row.type
        "name" -> row.name
        "inv" -> row.inv
        "cost" -> row.cost
        "date" -> row.date
        "place" -> row.place
        "os" -> row.os
        "act" -> row.act
        else -> ""
    }
}

/**
 * Совпадение значения источника с карточкой справочника по правилу поиска.
 * Вынесено отдельно, чтобы правила «жёстко/мягко» проверялись одинаково и были покрыты тестами.
 */
object AutoMatch {

    /** Совпадает ли значение [src] с одним из столбцов поиска карточки [row]. */
    fun accepts(row: RefRow, searchFields: List<String>, src: String, exact: Boolean): Boolean {
        val value = src.trim()
        if (value.isEmpty()) return false
        return searchFields.any { field ->
            val cell = RefFields.value(row, field).trim()
            if (cell.isEmpty()) false
            else if (exact) cell.equals(value, ignoreCase = true)
            else cell.contains(value, ignoreCase = true)
        }
    }
}

/**
 * Автоподстановка значений из справочника активного комплекта по правилу столбца
 * ([AutoColumn]): ищем значение входного столбца в справочнике по настроенным столбцам
 * в заданном порядке, жёстко или мягко.
 *
 * Если подстановка неоднозначна (найдено несколько карточек), ручной поиск возвращает
 * все карточки — пользователь выбирает нужную ([pick]); выбранная карточка действует
 * для всех столбцов с тем же столбцом-источником, пока значение в источнике не изменится.
 *
 * Результаты кешируются: на каждый уникальный набор «столбец + правило + текст» — один запрос.
 */
class RefAutofill(private val store: Store, private val kitId: String?) {

    private val cache = HashMap<String, String>()

    /** Ручной выбор карточки: ключ — индекс входного столбца. */
    private val picked = HashMap<Int, RefRow>()

    fun clear() {
        cache.clear()
        picked.clear()
    }

    /** Все карточки, найденные по правилу столбца для значения [source]. */
    fun matches(auto: AutoColumn, source: String): List<RefRow> {
        val src = source.trim()
        val kit = kitId ?: return emptyList()
        if (src.isEmpty() || kit.isBlank()) return emptyList()
        return runCatching {
            store.findReferenceMulti(kit, src, auto.searchFields, exactOnly = auto.exact)
        }.getOrDefault(emptyList())
    }

    /** Ручной выбор карточки из найденных — применяется ко всем столбцам этого источника. */
    fun pick(auto: AutoColumn, row: RefRow) {
        picked[auto.srcCol] = row
        cache.clear()
    }

    fun pickedRow(srcCol: Int): RefRow? = picked[srcCol]

    fun value(auto: AutoColumn, source: String): String {
        val src = source.trim()
        val kit = kitId ?: return ""
        if (src.isEmpty() || kit.isBlank()) return ""
        val key = "${auto.id}|${auto.srcCol}|${auto.searchFields}|${auto.exact}|${auto.field}|${src.uppercase()}"
        cache[key]?.let { return it }
        val result = runCatching {
            val row = rowFor(auto, src) ?: return@runCatching ""
            RefFields.value(row, auto.field)
        }.getOrDefault("")
        cache[key] = result
        return result
    }

    /** Совместимость: список найденных карточек по правилу столбца. */
    fun valuesFor(auto: AutoColumn, source: String): List<RefRow> = matches(auto, source)

    /**
     * Карточка, по которой берём значения: ручной выбор (если значение источника всё ещё
     * совпадает с правилом поиска) либо первый результат поиска.
     */
    private fun rowFor(auto: AutoColumn, src: String): RefRow? {
        val manual = picked[auto.srcCol]
        if (manual != null) {
            if (AutoMatch.accepts(manual, auto.searchFields, src, auto.exact)) return manual
            picked.remove(auto.srcCol)
            cache.clear()
        }
        return matches(auto, src).firstOrNull()
    }
}
