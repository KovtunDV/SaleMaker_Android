package ru.kovtun.salemaker.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Автозаполнение: правило поиска, столбцы подстановки и совместимость с прежним форматом. */
class AutoFillJsonTest {

    @Test
    fun `правило сохраняется и читается целиком`() {
        val fill = AutoFill(
            title = "Прайс",
            prefix = "П: ",
            srcCol = 2,
            source = AutoFill.SOURCE_TABLE,
            uri = "content://doc/1",
            fileName = "прайс.xlsx",
            sheet = "Лист1",
            headerRow = 2,
            searchColumns = listOf("Инв. номер", "Серийный"),
            exact = true,
            fields = listOf(
                AutoField("Наименование", "П: Наименование", dupCheck = true),
                AutoField("Модель", "П: Модель"),
            ),
        )
        val restored = AutoFill.fromJson(fill.toJson())
        assertEquals("Прайс", restored.title)
        assertEquals("П: ", restored.prefix)
        assertEquals(2, restored.srcCol)
        assertEquals(AutoFill.SOURCE_TABLE, restored.source)
        assertEquals("прайс.xlsx", restored.fileName)
        assertEquals("Лист1", restored.sheet)
        assertEquals(2, restored.headerRow)
        assertEquals(listOf("Инв. номер", "Серийный"), restored.searchColumns)
        assertTrue(restored.exact)
        assertEquals(2, restored.fields.size)
        assertTrue(restored.fields[0].dupCheck)
        assertFalse(restored.fields[1].dupCheck)
    }

    @Test
    fun `заголовок столбца складывается с ведущим префиксом`() {
        AutoFill(prefix = "П: ").let { fill ->
            assertEquals("П: Модель", fill.titleFor("Модель"))
        }
    }

    @Test
    fun `описание источника зависит от выбранной таблицы`() {
        assertEquals("Справочник АПК", AutoFill().sourceLabel())
        val table = AutoFill(source = AutoFill.SOURCE_TABLE, fileName = "файл.xlsx", sheet = "Лист1")
        assertTrue(table.sourceLabel().contains("файл.xlsx"))
        assertTrue(table.sourceLabel().contains("Лист1"))
    }

    @Test
    fun `старый формат с несколькими автоподстановками мигрирует в одно правило`() {
        val autos = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("title", "Тип")
                    put("src", 1)
                    put("search", JSONArray(listOf("inv", "serial")))
                    put("exact", true)
                    put("field", "type")
                    put("dup", true)
                }
            )
            put(
                JSONObject().apply {
                    put("title", "Наименование")
                    put("src", 1)
                    put("search", JSONArray(listOf("inv", "serial")))
                    put("field", "name")
                }
            )
        }
        val migrated = AutoFill.fromLegacyAutos(autos)
        assertEquals(1, migrated.srcCol)
        assertEquals(listOf("inv", "serial"), migrated.searchColumns)
        assertTrue(migrated.exact)
        assertEquals(2, migrated.fields.size)
        assertEquals("type", migrated.fields[0].key)
        assertEquals("Тип", migrated.fields[0].title)
        assertTrue(migrated.fields[0].dupCheck)
        assertEquals("name", migrated.fields[1].key)
    }

    @Test
    fun `совсем старый формат с одним ключом поиска мигрирует`() {
        val autos = JSONArray().apply {
            put(JSONObject().apply { put("src", 0); put("keyField", "pp"); put("field", "name") })
        }
        assertEquals(listOf("pp"), AutoFill.fromLegacyAutos(autos).searchColumns)
    }

    @Test
    fun `без настройки правило пустое`() {
        assertTrue(AutoFill.fromLegacyAutos(JSONArray()).fields.isEmpty())
        assertFalse(AutoFill.fromLegacyAutos(JSONArray()).enabled)
    }

    @Test
    fun `порядок колонок поиска задаётся порядком включения`() {
        var cols = emptyList<String>()
        cols = AutoFill.toggleSearch(cols, "serial")
        cols = AutoFill.toggleSearch(cols, "pp")
        assertEquals(listOf("serial", "pp"), cols)
        // повторное включение того же столбца выключает его
        assertEquals(listOf("pp"), AutoFill.toggleSearch(cols, "serial"))
        // последний столбец выключить нельзя
        assertEquals(listOf("pp"), AutoFill.toggleSearch(listOf("pp"), "pp"))
        // больше пяти не набирается
        var many = emptyList<String>()
        listOf("a", "b", "c", "d", "e", "f").forEach { many = AutoFill.toggleSearch(many, it) }
        assertEquals(5, many.size)
    }
}
