package ru.kovtun.salemaker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Проверка логики таблицы «Сбор данных» без Android (JVM unit test). */
class DataDraftTest {

    @Before
    fun setUp() {
        DataDraft.newTable()
        DataDraft.cols = 2
        DataDraft.ensure()
    }

    private fun fill(vararg values: String) {
        values.forEachIndexed { i, v -> DataDraft.setCell(0, i, v) }
    }

    @Test
    fun `неполная строка не переносится автоматически`() {
        fill("A")
        assertFalse(DataDraft.commitDraft(false))
        assertEquals("A", DataDraft.draft[0])
        assertEquals(0, DataDraft.rows.size)
    }

    @Test
    fun `полная строка переносится, строка ввода очищается`() {
        fill("A", "B")
        assertTrue(DataDraft.commitDraft(false))
        assertEquals(1, DataDraft.rows.size)
        assertEquals(listOf("A", "B"), DataDraft.rows[0])
        assertEquals("", DataDraft.draft[0])
        assertEquals("", DataDraft.draft[1])
    }

    @Test
    fun `новые строки сверху`() {
        fill("A", "B"); DataDraft.commitDraft(false)
        fill("C", "D"); DataDraft.commitDraft(false)
        assertEquals(listOf("C", "D"), DataDraft.rows[0])
        assertEquals(listOf("A", "B"), DataDraft.rows[1])
    }

    @Test
    fun `нумерация пересчитывается при удалении`() {
        fill("A", "B"); DataDraft.commitDraft(false)
        fill("C", "D"); DataDraft.commitDraft(false)
        assertEquals(3, DataDraft.rowCount())   // строка ввода + 2
        DataDraft.deleteRow(2)                  // удаляем старую (нижнюю)
        assertEquals(2, DataDraft.rowCount())
        assertEquals(listOf("C", "D"), DataDraft.rows[0])
    }

    @Test
    fun `смена столбцов переносит данные последовательно`() {
        fill("A", "B"); DataDraft.commitDraft(false)
        fill("C", "D"); DataDraft.commitDraft(false)
        DataDraft.changeCols(1)
        assertEquals(1, DataDraft.cols)
        // хронология A,B,C,D -> по 1 в строке, новые сверху
        assertEquals(listOf("D"), DataDraft.rows[0])
        assertEquals(listOf("C"), DataDraft.rows[1])
        assertEquals(listOf("B"), DataDraft.rows[2])
        assertEquals(listOf("A"), DataDraft.rows[3])
    }

    @Test
    fun `смена столбцов не теряет значения`() {
        fill("A", "B"); DataDraft.commitDraft(false)
        fill("C", "D"); DataDraft.commitDraft(false)
        fill("E", "F"); DataDraft.commitDraft(false)
        DataDraft.changeCols(3)
        val all = ArrayList<String>()
        for (r in DataDraft.rows.indices.reversed()) all.addAll(DataDraft.rows[r])
        all.addAll(DataDraft.draft)
        assertEquals(listOf("A", "B", "C", "D", "E", "F"), all.filter { it.isNotBlank() })
    }

    @Test
    fun `поиск дублей по столбцу`() {
        fill("X", "1"); DataDraft.commitDraft(false)
        fill("Y", "2"); DataDraft.commitDraft(false)
        fill("x", "3"); DataDraft.commitDraft(false)
        val dups = DataDraft.duplicates(0)
        assertTrue(dups.contains("X"))
        assertFalse(dups.contains("Y"))
        // подсветка включается только при взведённом флажке «Проверка дублей»
        DataDraft.inputDup[0] = true
        assertTrue(DataDraft.isDuplicate(0, " x "))
    }

    @Test
    fun `следующая ячейка строки ввода`() {
        assertEquals(0, DataDraft.firstDraftCell())
        DataDraft.setCell(0, 0, "A")
        assertEquals(1, DataDraft.firstDraftCell())
        DataDraft.setCell(0, 1, "B")
        assertEquals(0, DataDraft.firstDraftCell())
    }

    @Test
    fun `перенос строки ввода по кнопке даже частично заполненной`() {
        fill("A")
        assertTrue(DataDraft.commitDraft(true))
        assertEquals(listOf("A", ""), DataDraft.rows[0])
    }

    @Test
    fun `очистка сохраняет настройки столбцов`() {
        DataDraft.inputDup[0] = true
        DataDraft.autofill = ru.kovtun.salemaker.data.AutoFill(
            srcCol = 0,
            fields = listOf(ru.kovtun.salemaker.data.AutoField("type", "Тип")),
        )
        fill("A", "B"); DataDraft.commitDraft(false)
        DataDraft.clearAll()
        assertEquals(0, DataDraft.rows.size)
        assertEquals(2, DataDraft.cols)
        assertTrue(DataDraft.inputDup[0])
        assertEquals(1, DataDraft.autofill.fields.size)
    }

    @Test
    fun `удаляется именно выбранная строка, соседние не задеваются`() {
        fill("A", "B"); DataDraft.commitDraft(false)
        fill("C", "D"); DataDraft.commitDraft(false)
        fill("E", "F"); DataDraft.commitDraft(false)
        // rows: [E,F], [C,D], [A,B]
        DataDraft.deleteRow(1)                     // верхняя (самая новая)
        assertEquals(listOf(listOf("C", "D"), listOf("A", "B")), DataDraft.rows)
        DataDraft.deleteRow(2)                     // нижняя (самая старая)
        assertEquals(listOf(listOf("C", "D")), DataDraft.rows)
    }

    @Test
    fun `правка ячейки меняет только выбранную строку`() {
        fill("A", "B"); DataDraft.commitDraft(false)
        fill("C", "D"); DataDraft.commitDraft(false)
        fill("E", "F"); DataDraft.commitDraft(false)
        DataDraft.setCell(2, 0, "Z")               // вторая сверху
        assertEquals(listOf("Z", "D"), DataDraft.rows[1])
        assertEquals(listOf("E", "F"), DataDraft.rows[0])
        assertEquals(listOf("A", "B"), DataDraft.rows[2])
    }

    @Test
    fun `вставка пустой строки выше и ниже выбранной`() {
        fill("A", "B"); DataDraft.commitDraft(false)
        fill("C", "D"); DataDraft.commitDraft(false)
        // rows: [C,D], [A,B]
        DataDraft.insertRow(1)                     // выше самой новой
        assertEquals(3, DataDraft.rows.size)
        assertEquals(listOf("", ""), DataDraft.rows[0])
        assertEquals(listOf("C", "D"), DataDraft.rows[1])
        DataDraft.insertRow(4)                     // ниже самой старой
        assertEquals(4, DataDraft.rows.size)
        assertEquals(listOf("A", "B"), DataDraft.rows[2])
        assertEquals(listOf("", ""), DataDraft.rows[3])
    }

    @Test
    fun `имена столбцов по умолчанию и пользовательские`() {
        assertEquals("Столбец 1", DataDraft.colTitle(0))
        DataDraft.colTitles[0] = "Серийный номер"
        assertEquals("Серийный номер", DataDraft.colTitle(0))
        assertTrue(DataDraft.csvText { emptyList() }.contains("\"Серийный номер\""))
    }

    @Test
    fun `редактирование строки возвращает её в строку ввода`() {
        fill("A", "B"); DataDraft.commitDraft(false)
        fill("C", "D"); DataDraft.commitDraft(false)
        DataDraft.editRow(2)
        assertEquals(listOf("A", "B"), DataDraft.draft)
        assertEquals(1, DataDraft.rows.size)
    }

    @Test
    fun `csv содержит заголовки и строки в хронологическом порядке`() {
        fill("A", "B"); DataDraft.commitDraft(false)
        fill("C", "D"); DataDraft.commitDraft(false)
        DataDraft.autofill = ru.kovtun.salemaker.data.AutoFill(
            srcCol = 0,
            fields = listOf(ru.kovtun.salemaker.data.AutoField("name", "Поле")),
        )
        val csv = DataDraft.csvText { listOf("auto") }
        val lines = csv.removePrefix("\ufeff").trim().split("\r\n")
        assertEquals("\"Столбец 1\";\"Столбец 2\";\"Поле\"", lines[0])
        assertEquals("\"A\";\"B\";\"auto\"", lines[1])
        assertEquals("\"C\";\"D\";\"auto\"", lines[2])
    }
}
