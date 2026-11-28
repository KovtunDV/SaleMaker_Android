package ru.kovtun.salemaker.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Чекование списка: сборка таблицы из файла, поиск значения, приоритет свободных строк, порядок. */
class CheckRulesTest {

    private fun rows(vararg serials: String): List<CheckRow> =
        serials.mapIndexed { i, serial ->
            CheckRow(number = i + 1, cells = listOf(serial, "Монитор ${i + 1}", "100$i"))
        }

    // ------------------------------------------------------------ сборка таблицы

    @Test
    fun `таблица собирается из строки заголовков и диапазона колонок`() {
        val raw = listOf(
            listOf("Пропуск", "", ""),
            listOf("Серийный номер", "Наименование", "Инв.номер", "Лишняя колонка"),
            listOf("ABC123", "Монитор Dell", "6040001", "x"),
            listOf("", "", "", ""),
            listOf("DEF456", "Принтер HP", "6040002", "y"),
        )
        val table = CheckRules.buildTable(raw, headerRow = 2, colFrom = 0, colTo = 2)!!
        assertEquals(listOf("Серийный номер", "Наименование", "Инв.номер"), table.columns)
        assertEquals(2, table.rows.size)                       // пустая строка пропущена
        assertEquals(listOf("ABC123", "Монитор Dell", "6040001"), table.rows[0])
        assertEquals(listOf("DEF456", "Принтер HP", "6040002"), table.rows[1])
    }

    @Test
    fun `колонки без диапазона берутся до последней заполненной`() {
        val raw = listOf(
            listOf("A", "B", "C"),
            listOf("1", "2", "3"),
        )
        val all = CheckRules.buildTable(raw, 1, 0, -1)!!
        assertEquals(3, all.columns.size)
        val tail = CheckRules.buildTable(raw, 1, 1, -1)!!
        assertEquals(listOf("B", "C"), tail.columns)
        assertEquals(listOf("2", "3"), tail.rows[0])
    }

    @Test
    fun `пустые заголовки заменяются названием колонки`() {
        val raw = listOf(listOf("Номер", ""), listOf("1", "2"))
        val table = CheckRules.buildTable(raw, 1, 0, -1)!!
        assertEquals(listOf("Номер", "Колонка 2"), table.columns)
    }

    // ------------------------------------------------------------ поиск

    @Test
    fun `жёсткий поиск находит только полное совпадение`() {
        val data = rows("ABC123", "ABC1234")
        val hard = CheckRules.find(data, "ABC123", listOf(0), hard = true)
        assertEquals(1, hard.size)
        assertEquals(1, hard[0].number)

        val soft = CheckRules.find(data, "ABC12", listOf(0), hard = false)
        assertEquals(2, soft.size)                              // часть значения — оба
    }

    @Test
    fun `мягкий поиск возвращает точные совпадения, если они есть`() {
        val data = rows("ABC123", "ABC1234")
        val found = CheckRules.find(data, "abc123", listOf(0), hard = false)
        assertEquals(1, found.size)                             // точное важнее вхождения
        assertEquals(1, found[0].number)
    }

    @Test
    fun `поиск идёт по выбранным столбцам в любом порядке`() {
        val data = listOf(CheckRow(1, listOf("ABC", "Монитор", "6040001")))
        assertEquals(1, CheckRules.find(data, "6040001", listOf(2), true).size)
        assertEquals(0, CheckRules.find(data, "6040001", listOf(0), true).size)
        assertTrue(CheckRules.find(data, "монитор", listOf(0, 1), false).isNotEmpty())
    }

    @Test
    fun `без значения или без столбцов поиск ничего не находит`() {
        val data = rows("ABC")
        assertTrue(CheckRules.find(data, "   ", listOf(0), false).isEmpty())
        assertTrue(CheckRules.find(data, "ABC", emptyList(), false).isEmpty())
    }

    // ------------------------------------------------------------ результат поиска

    @Test
    fun `одна свободная строка — сразу писать`() {
        val data = rows("ABC123")
        val result = CheckRules.resolve(data, "ABC123", listOf(0), hard = true)
        assertTrue(result is CheckResult.Write)
        assertEquals(1, (result as CheckResult.Write).row.number)
    }

    @Test
    fun `несколько свободных строк — выбор`() {
        val data = rows("ABC", "ABC")
        val result = CheckRules.resolve(data, "ABC", listOf(0), hard = true)
        assertTrue(result is CheckResult.Choose)
        assertEquals(2, (result as CheckResult.Choose).candidates.size)
    }

    @Test
    fun `заполненная строка предпочитается свободной не будет — пишем в свободную`() {
        val data = listOf(
            CheckRow(1, listOf("ABC"), mark = "раньше"),
            CheckRow(2, listOf("ABC")),
        )
        val result = CheckRules.resolve(data, "ABC", listOf(0), hard = true)
        assertTrue(result is CheckResult.Write)
        assertEquals(2, (result as CheckResult.Write).row.number)
    }

    @Test
    fun `все найденные заполнены — запрос переписать`() {
        val data = listOf(
            CheckRow(1, listOf("ABC"), mark = "раньше"),
            CheckRow(2, listOf("ABC"), mark = "тоже"),
        )
        val result = CheckRules.resolve(data, "ABC", listOf(0), hard = true)
        assertTrue(result is CheckResult.Choose)
        // одна заполненная строка → диалог дублирования
        val single = CheckRules.resolve(listOf(CheckRow(7, listOf("ABC"), mark = "x")), "ABC", listOf(0), true)
        assertTrue(single is CheckResult.Duplicate)
        assertEquals(7, (single as CheckResult.Duplicate).row.number)
    }

    @Test
    fun `нет совпадений`() {
        assertTrue(CheckRules.resolve(rows("ABC"), "ZZZ", listOf(0), true) is CheckResult.NotFound)
    }

    // ------------------------------------------------------------ порядок строк

    @Test
    fun `порядок строк`() {
        val data = listOf(
            CheckRow(1, listOf("A"), mark = "x"),
            CheckRow(2, listOf("B")),
            CheckRow(3, listOf("C"), mark = "y"),
        )
        assertEquals(listOf(2, 1, 3), CheckRules.sorted(data, CheckSort.UNMARKED_FIRST).map { it.number })
        assertEquals(listOf(1, 2, 3), CheckRules.sorted(data, CheckSort.SOURCE).map { it.number })
        assertEquals(listOf(1, 2, 3), CheckRules.sorted(data, CheckSort.ASC).map { it.number })
        assertEquals(listOf(3, 2, 1), CheckRules.sorted(data, CheckSort.DESC).map { it.number })
    }

    @Test
    fun `подпись строки для выбора`() {
        val row = CheckRow(5, listOf("ABC123", "Монитор Dell", ""))
        val caption = CheckRules.rowCaption(row, listOf("Серийный", "Наименование", "Инв."))
        assertTrue(caption.startsWith("№ 5"))
        assertTrue(caption.contains("Серийный: ABC123"))
        assertTrue(caption.contains("Наименование: Монитор Dell"))
        assertFalse(caption.contains("Инв."))
    }

    // ------------------------------------------------------------ сессия

    @Test
    fun `сессия присваивает порядковые номера и сохраняет отметки`() {
        val table = CheckRules.Table(
            columns = listOf("Серийный номер", "Наименование"),
            rows = listOf(listOf("A1", "Монитор"), listOf("A2", "Принтер")),
        )
        CheckList.start("Тест", "список АПК", table)
        assertEquals(2, CheckList.total)
        assertEquals(listOf(1, 2), CheckList.rows.map { it.number })
        assertEquals(0, CheckList.markedCount)

        CheckList.mark(2, "A2")
        assertEquals(1, CheckList.markedCount)
        assertEquals("A2", CheckList.rows[1].mark)

        CheckList.clearMark(2)
        assertEquals(0, CheckList.markedCount)
        assertEquals(emptyList<Int>(), CheckList.rows.filter { it.marked }.map { it.number })
    }

    @Test
    fun `сессия переживает сохранение в JSON`() {
        val table = CheckRules.Table(
            columns = listOf("Серийный номер", "Наименование"),
            rows = listOf(listOf("A1", "Монитор"), listOf("A2", "Принтер")),
        )
        CheckList.start("Список тест", "файл.xlsx", table)
        CheckList.mark(1, "A1")
        CheckList.hard = true
        CheckList.sort = CheckSort.DESC
        CheckList.searchCols = listOf(1, 0)
        val restored = JSONObject(CheckList.toJson().toString())

        CheckList.clearAll()
        CheckList.fromJson(restored)

        assertEquals("Список тест", CheckList.title)
        assertEquals(listOf("Серийный номер", "Наименование"), CheckList.columns)
        assertEquals(2, CheckList.total)
        assertEquals("A1", CheckList.rows[0].mark)
        assertEquals(listOf(1, 0), CheckList.searchCols)
        assertTrue(CheckList.hard)
        assertEquals(CheckSort.DESC, CheckList.sort)

        CheckList.clearAll()
    }

    @Test
    fun `столбцы поиска по умолчанию — серийные и номерные`() {
        val columns = listOf("План", "Статус", "Серийный номер", "Наименование", "Инв.номер")
        val picked = CheckRules.defaultSearchColumns(columns)
        assertEquals(3, picked.size)
        assertEquals(listOf(2, 4, 3), picked)     // серийный, инв, наименование
        assertTrue(CheckRules.defaultSearchColumns(emptyList()).isEmpty())
        assertEquals(listOf(0, 1), CheckRules.defaultSearchColumns(listOf("A", "B")))
    }

    @Test
    fun `буквы колонок в обе стороны`() {
        assertEquals(0, CheckLoader.columnOf("A"))
        assertEquals(2, CheckLoader.columnOf("c"))
        assertEquals(33, CheckLoader.columnOf("AH"))
        assertEquals(-1, CheckLoader.columnOf(""))
        assertEquals("A", CheckLoader.columnName(0))
        assertEquals("AH", CheckLoader.columnName(33))
    }
}
