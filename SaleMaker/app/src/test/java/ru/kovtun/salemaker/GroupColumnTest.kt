package ru.kovtun.salemaker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Столбцы-«группы» в таблице «Сбор данных»: перенос значения и пропуск при вводе. */
class GroupColumnTest {

    @Before
    fun reset() {
        DataDraft.newTable()
        DataDraft.cols = 3
        DataDraft.ensure()
        DataDraft.colTitles[0] = "Серийный номер"
        DataDraft.colTitles[1] = "Место"
        DataDraft.colTitles[2] = "Ответственный"
        DataDraft.groupFlags[1] = true
    }

    @Test
    fun `групповой столбец заполняется значением предыдущей строки`() {
        DataDraft.draft[0] = "A1"
        DataDraft.draft[2] = "Иванов"
        assertTrue(DataDraft.commitDraft(false))
        assertEquals(listOf("A1", "", "Иванов"), DataDraft.rows[0])

        // вторая строка: место не заполняем — подставится из предыдущей после переноса
        DataDraft.draft[0] = "A2"
        DataDraft.draft[2] = "Иванов"
        assertTrue(DataDraft.commitDraft(false))
        assertEquals(listOf("A2", "", "Иванов"), DataDraft.rows[0])
    }

    @Test
    fun `значение группы берётся из последней заполненной строки`() {
        DataDraft.draft[0] = "A1"
        DataDraft.draft[1] = "Склад 1"
        DataDraft.commitDraft(true)
        DataDraft.draft[0] = "A2"
        DataDraft.draft[1] = "Склад 2"
        DataDraft.commitDraft(true)
        assertEquals("Склад 2", DataDraft.lastGroupValue(1))

        // теперь перенос строки без места: значение из самой свежей строки
        DataDraft.draft[0] = "A3"
        DataDraft.commitDraft(false)
        assertEquals("Склад 2", DataDraft.rows[0][1])
    }

    @Test
    fun `своё значение группы не перезаписывается`() {
        DataDraft.draft[0] = "A1"
        DataDraft.draft[1] = "Склад 1"
        DataDraft.commitDraft(true)

        DataDraft.draft[0] = "A2"
        DataDraft.draft[1] = "Склад 9"
        DataDraft.draft[2] = "Петров"
        DataDraft.commitDraft(false)
        assertEquals("Склад 9", DataDraft.rows[0][1])
    }

    @Test
    fun `строку можно перенести, не заполняя групповой столбец`() {
        DataDraft.draft[0] = "A1"
        DataDraft.draft[2] = "Петров"
        assertTrue(DataDraft.draftFilled())
        DataDraft.groupFlags[2] = true      // теперь обязателен только столбец 0
        DataDraft.draft.clear()
        for (i in 0 until DataDraft.cols) DataDraft.draft.add("")
        DataDraft.draft[0] = "A2"
        assertTrue(DataDraft.draftFilled())
        assertTrue(DataDraft.commitDraft(false))
    }

    @Test
    fun `сканирование пропускает групповой столбец`() {
        DataDraft.draft[0] = "A1"
        // следующая ячейка после 0 — столбец 1 групповой, поэтому сразу 2
        assertEquals(2, DataDraft.nextDraftCell(0))
        // после заполнения обоих обычных столбцов возвращается незаполненный (2), а не групповой
        assertEquals(2, DataDraft.nextDraftCell(2))
        assertFalse(DataDraft.nextDraftCell(0) == 1)
    }

    @Test
    fun `признак группы сохраняется в json`() {
        DataDraft.groupFlags[2] = true
        val json = DataDraft.toJson()
        DataDraft.newTable()
        DataDraft.groupFlags.clear()
        DataDraft.fromJson(json)
        assertEquals(3, DataDraft.cols)
        assertTrue(DataDraft.isGroup(1))
        assertTrue(DataDraft.isGroup(2))
        assertFalse(DataDraft.isGroup(0))
    }
}
