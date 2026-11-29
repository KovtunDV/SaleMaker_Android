package ru.kovtun.salemaker.data

/**
 * Правило формирования шапки реестра по шаблону (`config.yaml` → `template`).
 *
 * Шаблон:
 * ```yaml
 * template:
 *   path: Spav/template.xlsx
 *   sheet: 0
 *   header_row: 1
 *   start_row: 3
 * ```
 *
 * - в шапку копируются **все строки шаблона до `start_row`** (при `start_row: 3` — первые две);
 * - `header_row` указывает, в какой из этих строк находятся **названия столбцов** — по ней ищутся
 *   колонки для заполнения (остальные строки шапки копируются как есть, без разбора);
 * - данных начинаются со строки `start_row`.
 *
 * Если строк шаблона меньше, чем нужно, недостающие добиваются пустыми.
 */
object RegistryHeader {

    /** Сколько строк шапки должно быть перед данными. */
    fun headerRowCount(startRow: Int): Int = (startRow - 1).coerceAtLeast(1)

    /**
     * Готовый блок шапки: строки шаблона до `start_row`, обрезанные/добитые до [rowCount]
     * и выровненные по ширине [columnCount].
     */
    fun headerBlock(templateRows: List<List<String>>, startRow: Int, columnCount: Int): List<List<String>> {
        val count = headerRowCount(startRow)
        val width = (columnCount).coerceAtLeast(1)
        val out = ArrayList<List<String>>()
        templateRows.take(count).forEach { row ->
            out.add(row.take(width) + List((width - row.size).coerceAtLeast(0)) { "" })
        }
        while (out.size < count) out.add(List(width) { "" })
        return out
    }

    /**
     * Индекс столбца по началу названия: сначала ищется в строке `header_row`
     * (1-based; 0 или отрицательное — искать только в первой строке), затем в остальных.
     * @return индекс с 0 или -1, если столбец не найден
     */
    fun findColumn(templateRows: List<List<String>>, headerRow: Int, prefix: String): Int {
        val p = prefix.trim().lowercase()
        if (p.isEmpty()) return -1
        val primary = (headerRow - 1).coerceAtLeast(0)
        val order = buildList {
            templateRows.getOrNull(primary)?.let { add(it) }
            templateRows.forEachIndexed { index, row -> if (index != primary) add(row) }
        }
        order.forEach { row ->
            row.forEachIndexed { index, name ->
                if (name.trim().lowercase().startsWith(p)) return index
            }
        }
        return -1
    }
}
