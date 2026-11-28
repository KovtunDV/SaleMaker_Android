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
 * Автоподстановка значений из справочника активного комплекта.
 * Ключом поиска может быть любое поле справочника (см. [RefFields]).
 * Результаты кешируются: на каждый уникальный набор «столбец + ключ + текст» — один запрос в БД.
 */
class RefAutofill(private val store: Store, private val kitId: String?) {

    private val cache = HashMap<String, String>()

    fun clear() = cache.clear()

    fun value(auto: AutoColumn, source: String): String {
        val src = source.trim()
        val kit = kitId ?: return ""
        if (src.isEmpty() || kit.isBlank()) return ""
        val key = "${auto.id}|${auto.keyField}|${auto.field}|${src.uppercase()}"
        cache[key]?.let { return it }
        val result = runCatching { resolve(auto, src) }.getOrDefault("")
        cache[key] = result
        return result
    }

    fun valuesFor(auto: AutoColumn, source: String): List<RefRow> {
        val src = source.trim()
        val kit = kitId ?: return emptyList()
        if (src.isEmpty() || kit.isBlank()) return emptyList()
        return runCatching { store.findReferenceBy(kit, auto.keyField, src) }.getOrDefault(emptyList())
    }

    private fun resolve(auto: AutoColumn, source: String): String {
        val kit = kitId ?: return ""
        val found = store.findReferenceBy(kit, auto.keyField, source)
        val row = found.firstOrNull() ?: return ""
        return RefFields.value(row, auto.field)
    }
}
