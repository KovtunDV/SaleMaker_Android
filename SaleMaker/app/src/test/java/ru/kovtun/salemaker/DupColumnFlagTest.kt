package ru.kovtun.salemaker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Подсветка дублей учитывает флажок «Проверка дублей» у столбца. */
class DupColumnFlagTest {

    @Before
    fun reset() {
        DataDraft.newTable()
        DataDraft.cols = 2
        DataDraft.ensure()
        DataDraft.rows.add(arrayListOf("A1", "X"))
        DataDraft.rows.add(arrayListOf("A1", "Y"))
    }

    @Test
    fun `флажок снят — дубли не подсвечиваются`() {
        DataDraft.inputDup[0] = false
        assertTrue(DataDraft.duplicates(0).contains("A1"))          // значения повторяются
        assertTrue(DataDraft.duplicatesChecked(0).isEmpty())        // но подсветки нет
        assertFalse(DataDraft.isDuplicate(0, "A1"))
    }

    @Test
    fun `флажок включён — дубли находятся`() {
        DataDraft.inputDup[0] = true
        assertEquals(setOf("A1"), DataDraft.duplicatesChecked(0))
        assertTrue(DataDraft.isDuplicate(0, "A1"))
        assertFalse(DataDraft.isDuplicate(0, "A2"))
    }

    @Test
    fun `флаги столбцов независимы`() {
        DataDraft.inputDup[0] = true
        DataDraft.inputDup[1] = false
        assertTrue(DataDraft.duplicatesChecked(0).isNotEmpty())
        assertTrue(DataDraft.duplicatesChecked(1).isEmpty())
    }
}
