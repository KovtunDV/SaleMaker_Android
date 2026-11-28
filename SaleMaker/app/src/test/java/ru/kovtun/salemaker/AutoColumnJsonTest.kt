package ru.kovtun.salemaker

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Правило автоподстановки столбца «Сбора данных»: разбор и совместимость с прежним форматом. */
class AutoColumnJsonTest {

    @Test
    fun `старый формат с одним ключом поиска читается`() {
        val json = JSONObject().apply {
            put("id", "a1")
            put("title", "Модель")
            put("src", 1)
            put("keyField", "pp")
            put("field", "name")
            put("dup", true)
        }
        val col = AutoColumn.fromJson(json)
        assertEquals(listOf("pp"), col.searchFields)
        assertFalse(col.exact)
        assertEquals("name", col.field)
        assertEquals(1, col.srcCol)
        assertTrue(col.dupCheck)
    }

    @Test
    fun `совсем старый флаг bySerial превращается в столбец поиска`() {
        val json = JSONObject().apply { put("src", 0); put("bySerial", false); put("field", "name") }
        val col = AutoColumn.fromJson(json)
        assertEquals(listOf("pp"), col.searchFields)
    }

    @Test
    fun `новый формат сохраняет порядок столбцов и режим поиска`() {
        val source = AutoColumn(
            id = "x",
            title = "Тип",
            srcCol = 2,
            searchFields = listOf("inv", "serial", "pp"),
            exact = true,
            field = "type",
            dupCheck = false,
        )
        val restored = AutoColumn.fromJson(source.toJson())
        assertEquals(listOf("inv", "serial", "pp"), restored.searchFields)
        assertTrue(restored.exact)
        assertEquals("type", restored.field)
        assertEquals(2, restored.srcCol)
        assertEquals("x", restored.id)
    }

    @Test
    fun `описание правила содержит столбцы и режим`() {
        val soft = AutoColumn(searchFields = listOf("serial", "pp"))
        val hard = AutoColumn(searchFields = listOf("inv"), exact = true)
        assertTrue(soft.searchSummary().contains("мягкий"))
        assertTrue(hard.searchSummary().contains("жёсткий"))
        assertTrue(soft.searchSummary().contains("Серийный номер"))
    }

    @Test
    fun `столбцов поиска в правиле не больше трёх`() {
        val json = JSONObject().apply {
            put("search", org.json.JSONArray(listOf("serial", "pp", "inv", "type")))
        }
        assertEquals(3, AutoColumn.fromJson(json).searchFields.size)
    }
}
