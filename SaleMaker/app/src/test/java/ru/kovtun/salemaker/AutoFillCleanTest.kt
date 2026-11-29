package ru.kovtun.salemaker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.kovtun.salemaker.data.AutoField
import ru.kovtun.salemaker.data.AutoFill

/**
 * Настройка автозаполнения «Сбора данных»: выбор столбца-источника сохраняется,
 * а смена источника/колонок убирает неактуальные столбцы из правила.
 */
class AutoFillCleanTest {

    private val referenceCols = listOf("serial", "pp", "name")
    private val tableCols = listOf("Номер по п/п", "План", "Серийный номер")

    @Test
    fun `смена источника убирает столбцы, которых нет в новом источнике`() {
        val fields = listOf(
            AutoField("План", "План"),
            AutoField("serial", "Серийный номер"),
        )
        val cleaned = AutoFill.clean(listOf("План"), fields, referenceCols)
        assertEquals(1, cleaned.dropped)
        assertEquals(listOf("serial"), cleaned.fields.map { it.key })
        // столбец поиска тоже переехал на существующий
        assertEquals(listOf("serial"), cleaned.searchColumns)
    }

    @Test
    fun `все столбцы неактуальны — правило очищается`() {
        val fields = listOf(AutoField("План", "План"), AutoField("Статус", "Статус"))
        val cleaned = AutoFill.clean(listOf("План", "Статус"), fields, referenceCols)
        assertEquals(2, cleaned.dropped)
        assertTrue(cleaned.fields.isEmpty())
        assertEquals(listOf("serial"), cleaned.searchColumns)
    }

    @Test
    fun `актуальные столбцы остаются`() {
        val fields = listOf(AutoField("serial", "Серийный номер"))
        val cleaned = AutoFill.clean(listOf("serial", "pp"), fields, referenceCols)
        assertEquals(0, cleaned.dropped)
        assertEquals(listOf("serial", "pp"), cleaned.searchColumns)
        assertEquals(1, cleaned.fields.size)
    }

    @Test
    fun `колонки источника неизвестны — правило не меняется`() {
        val fields = listOf(AutoField("План", "План"))
        val cleaned = AutoFill.clean(listOf("План"), fields, emptyList())
        assertEquals(0, cleaned.dropped)
        assertEquals(listOf("План"), cleaned.searchColumns)
        assertEquals(1, cleaned.fields.size)
    }

    @Test
    fun `выбранный столбец-источник не сбрасывается на первый`() {
        // так сохранялось в старом коде для таблицы из 2 столбцов, а затем ensure() откатывал на 0
        val fill = AutoFill(srcCol = 1, fields = listOf(AutoField("serial", "Серийный номер")))
        assertEquals(1, fill.srcCol)

        val json = fill.toJson()
        val back = AutoFill.fromJson(json)
        assertEquals(1, back.srcCol)
    }

    @Test
    fun `автозаполнение сохраняется с выбранным столбцом таблицы`() {
        val fill = AutoFill(
            srcCol = 2,
            source = AutoFill.SOURCE_TABLE,
            uri = "file:///tmp/x.csv",
            fileName = "x.csv",
            searchColumns = listOf("Номер по п/п"),
            fields = listOf(AutoField("План", "План")),
        )
        val restored = AutoFill.fromJson(fill.toJson())
        assertEquals(2, restored.srcCol)
        assertEquals(AutoFill.SOURCE_TABLE, restored.source)
        assertEquals("x.csv", restored.fileName)
        assertEquals(listOf("Номер по п/п"), restored.searchColumns)
        assertEquals(1, restored.fields.size)
    }

    @Test
    fun `плашка просмотра — всегда при нескольких совпадениях`() {
        val fill = AutoFill(review = false, fields = listOf(AutoField("P", "P")))
        assertTrue(fill.needsReview(2))
        assertTrue(fill.needsReview(5))
        // одно совпадение без настройки — подставляем сразу
        assertTrue(!fill.needsReview(1))
        assertTrue(!fill.needsReview(0))
    }

    @Test
    fun `плашка просмотра — по настройке при одном совпадении`() {
        val fill = AutoFill(review = true, fields = listOf(AutoField("P", "P")))
        assertTrue(fill.needsReview(1))
        assertTrue(fill.needsReview(3))
        assertTrue(!fill.needsReview(0))
    }

    @Test
    fun `флажки окна правки переопределяют режим поиска`() {
        val fill = AutoFill(
            exact = false,
            searchColumns = listOf("serial"),
            fields = listOf(AutoField("serial", "Серийный номер")),
        )
        // включили «Жёсткий» и сменили столбцы поиска — правило для поиска меняется
        val hard = fill.withSearch(true, listOf("pp", "serial"))
        assertTrue(hard.exact)
        assertEquals(listOf("pp", "serial"), hard.searchColumns)

        // пустой набор столбцов не ломает правило
        val soft = fill.withSearch(false, emptyList())
        assertTrue(!soft.exact)
        assertEquals(listOf("serial"), soft.searchColumns)
    }

    @Test
    fun `настройка просмотра сохраняется в json`() {
        assertTrue(AutoFill.fromJson(AutoFill(review = true).toJson()).review)
        assertTrue(!AutoFill.fromJson(AutoFill(review = false).toJson()).review)
    }
}
