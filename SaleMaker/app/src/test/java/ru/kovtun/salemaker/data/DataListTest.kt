package ru.kovtun.salemaker.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Модель загруженного списка: JSON-обмен и CSV. */
class DataListTest {

    private fun sample(columns: Int = 4, rows: Int = 2): DataList {
        val cols = List(columns) { "Колонка ${it + 1}" }
        val data = List(rows) { r -> List(columns) { c -> "значение $r-$c" } }
        return DataList(id = "id-1", name = "Список тест", columns = cols, rows = data, sourceFile = "registry.csv")
    }

    @Test
    fun jsonRoundTripKeepsColumnsAndRows() {
        val original = sample()
        val restored = DataList.fromJson(JSONObject(original.toJson().toString()))
        assertEquals(original.name, restored.name)
        assertEquals(original.columns, restored.columns)
        assertEquals(original.rows, restored.rows)
        assertEquals("registry.csv", restored.sourceFile)
        assertEquals(DataTables.KIND_LIST, original.toJson().optString("kind"))
    }

    @Test
    fun wideListRoundTrip() {
        val wide = sample(columns = 84, rows = 3)
        val restored = DataList.fromJson(JSONObject(wide.toJson().toString()))
        assertEquals(84, restored.columns.size)
        assertEquals(3, restored.rows.size)
        assertEquals(84, restored.rows[2].size)
        assertEquals("значение 2-83", restored.rows[2][83])
    }

    @Test
    fun csvHasBomHeaderAndQuotedValues() {
        val list = DataList(
            id = "id",
            name = "Список",
            columns = listOf("Серийный номер", "Наименование"),
            rows = listOf(listOf("ABC", "Монитор 23\" Dell; чёрный")),
        )
        val csv = list.csvText()
        assertTrue(csv.startsWith("\uFEFF"))
        val lines = csv.removePrefix("\uFEFF").trimEnd('\r', '\n').split("\r\n")
        assertEquals(2, lines.size)
        assertEquals("\"Серийный номер\";\"Наименование\"", lines[0])
        assertEquals("\"ABC\";\"Монитор 23\"\" Dell; чёрный\"", lines[1])
    }

    @Test
    fun rowAtPadsMissingCells() {
        val list = DataList(
            id = "id",
            name = "x",
            columns = listOf("A", "B", "C"),
            rows = listOf(listOf("1")),
        )
        assertEquals(listOf("1", "", ""), list.rowAt(0))
        assertEquals(listOf("", "", ""), list.rowAt(5))
    }
}
