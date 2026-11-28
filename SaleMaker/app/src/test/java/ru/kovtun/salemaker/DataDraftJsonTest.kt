package ru.kovtun.salemaker

import org.json.JSONArray
import org.json.JSONObject
import ru.kovtun.salemaker.data.AutoField
import ru.kovtun.salemaker.data.AutoFill
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Сохранение/восстановление таблицы «Сбор данных» (JSON-модель). */
class DataDraftJsonTest {

    @Before
    fun setUp() {
        DataDraft.newTable()
        DataDraft.cols = 2
        DataDraft.ensure()
    }

    @After
    fun tearDown() {
        DataDraft.newTable()
    }

    private fun fill(vararg values: String) {
        values.forEachIndexed { i, v -> DataDraft.setCell(0, i, v) }
    }

    @Test
    fun `модель сохраняется и восстанавливается без потерь`() {
        DataDraft.name = "Перепись"
        DataDraft.block = 7
        DataDraft.sequential = false
        DataDraft.inputDup[0] = true
        DataDraft.autofill = AutoFill(
            srcCol = 0,
            fields = listOf(AutoField("type", "Тип", dupCheck = true)),
        )
        fill("A", "B"); DataDraft.commitDraft(false)
        fill("C", "D"); DataDraft.commitDraft(false)

        val json = DataDraft.toJson()
        DataDraft.newTable()
        DataDraft.fromJson(json)

        assertEquals("Перепись", DataDraft.name)
        assertEquals(2, DataDraft.cols)
        assertEquals(7, DataDraft.block)
        assertEquals(false, DataDraft.sequential)
        assertTrue(DataDraft.inputDup[0])
        assertEquals(1, DataDraft.autofill.fields.size)
        assertEquals("type", DataDraft.autofill.fields[0].key)
        assertTrue(DataDraft.autofill.fields[0].dupCheck)
        assertEquals(2, DataDraft.rows.size)
        assertEquals(listOf("C", "D"), DataDraft.rows[0])
        assertEquals(listOf("A", "B"), DataDraft.rows[1])
    }

    @Test
    fun `ключ поиска и имена столбцов сохраняются, старый формат мигрирует`() {
        DataDraft.colTitles[0] = "Серийный номер"
        DataDraft.autofill = AutoFill(
            srcCol = 0, searchColumns = listOf("name"),
            fields = listOf(AutoField("type", "Тип")),
        )
        val json = DataDraft.toJson()
        DataDraft.newTable()
        DataDraft.fromJson(json)
        assertEquals("Серийный номер", DataDraft.colTitle(0))
        assertEquals(listOf("name"), DataDraft.autofill.searchColumns)

        // старый формат: флаг bySerial вместо keyField
        val legacy = JSONObject().apply {
            put("cols", 2)
            put(
                "autos", JSONArray().apply {
                    put(
                        JSONObject().apply {
                            put("id", "x")
                            put("title", "T")
                            put("src", 0)
                            put("bySerial", false)
                            put("field", "name")
                        }
                    )
                }
            )
        }
        DataDraft.newTable()
        DataDraft.fromJson(legacy)
        assertEquals(listOf("pp"), DataDraft.autofill.searchColumns)
    }

    @Test
    fun `старый формат cells переносится в строки`() {
        val legacy = JSONObject().apply {
            put("cols", 2)
            put("rows", 3)
            put("seq", true)
            put("cells", JSONArray(listOf("A", "B", "C", "D", "", "")))
        }
        DataDraft.newTable()
        DataDraft.fromJson(legacy)
        assertEquals(2, DataDraft.cols)
        // хвостовые пустые ячейки отброшены, данные стали строками
        assertEquals(2, DataDraft.rows.size)
        assertEquals(listOf("A", "B"), DataDraft.rows[0])
        assertEquals(listOf("C", "D"), DataDraft.rows[1])
        assertTrue(DataDraft.draft.all { it.isBlank() })
    }

    @Test
    fun `незаполненный хвост старого формата уходит в строку ввода`() {
        val legacy = JSONObject().apply {
            put("cols", 2)
            put("cells", JSONArray(listOf("A", "B", "C", "")))
        }
        DataDraft.newTable()
        DataDraft.fromJson(legacy)
        assertEquals(1, DataDraft.rows.size)
        assertEquals(listOf("A", "B"), DataDraft.rows[0])
        assertEquals("C", DataDraft.draft[0])
    }
}
