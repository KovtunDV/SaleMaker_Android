package ru.kovtun.salemaker.data

/**
 * Чистая логика «столбцов поиска» по справочнику: разбор настроек, набор по умолчанию,
 * включение/выключение столбцов тапом по чипу. Вынесена из [Util], чтобы покрыть тестами.
 *
 * Правила: настраивается до трёх столбцов, их порядок = приоритет поиска; в окне поиска
 * столбцы можно выключить тапом, но хотя бы один всегда остаётся включённым.
 */
object SearchColumns {

    const val MAX = 3

    /** Все поля справочника, доступные для поиска. */
    val FIELDS = listOf("serial", "pp", "type", "name", "inv", "cost", "date", "place", "os", "act")

    /** Пока настройка не задана — как было раньше: серийный номер, затем номер п/п. */
    val DEFAULT = listOf("serial", "pp")

    /** Разбор строки настройки вида "serial,pp,inv": мусор и дубли отбрасываются. */
    fun parse(raw: String?): List<String> =
        raw.orEmpty().split(',').map { it.trim() }.filter { it in FIELDS }.distinct()

    /** Настроенный порядок столбцов (не больше трёх). */
    fun configured(raw: String?): List<String> = parse(raw).take(MAX).ifEmpty { DEFAULT }

    /** Приведение списка к допустимому виду — для записи в настройки. */
    fun clean(list: List<String>): List<String> =
        list.map { it.trim() }.filter { it in FIELDS }.distinct().take(MAX)

    /** Включённые столбцы: только из настроенных, в порядке настройки; по умолчанию — все. */
    fun active(configured: List<String>, rawActive: String?): List<String> {
        val active = parse(rawActive).filter { it in configured }
        return active.ifEmpty { configured }
    }

    /**
     * Тап по чипу: выключает столбец или включает его снова.
     * После включения порядок приводится к настроенному, последний включённый не выключается.
     */
    fun toggle(configured: List<String>, active: List<String>, key: String): List<String> {
        if (key !in configured) return active
        val next = active.toMutableList()
        if (key in next) next.remove(key) else next.add(key)
        val ordered = next.distinct().sortedBy { configured.indexOf(it) }
        return ordered.ifEmpty { listOf(key).filter { it in configured } }
    }

    /**
     * Включение/выключение столбца в правиле автоподстановки «Сбора данных»:
     * порядок включения = приоритет поиска, не больше [MAX], хотя бы один остаётся.
     */
    fun toggleField(selected: List<String>, key: String): List<String> {
        if (key !in FIELDS) return selected
        return when {
            key in selected -> if (selected.size == 1) selected else selected - key
            selected.size >= MAX -> selected
            else -> selected + key
        }
    }
}
