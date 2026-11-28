package ru.kovtun.salemaker.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** Столбцы поиска по справочнику: настройка порядка и включение тапом по чипу. */
class SearchColumnsTest {

    @Test
    fun `без настройки поиск идёт по серийному номеру и п п`() {
        assertEquals(listOf("serial", "pp"), SearchColumns.configured(null))
        assertEquals(listOf("serial", "pp"), SearchColumns.configured(""))
    }

    @Test
    fun `разбор строки настроек отбрасывает мусор и дубли`() {
        assertEquals(
            listOf("inv", "serial", "pp"),
            SearchColumns.parse("inv, serial, serial, bogus, , pp")
        )
    }

    @Test
    fun `настраивается не больше трёх столбцов`() {
        assertEquals(
            listOf("serial", "pp", "inv"),
            SearchColumns.configured("serial,pp,inv,name,type")
        )
    }

    @Test
    fun `по умолчанию включены все настроенные столбцы`() {
        assertEquals(listOf("inv", "serial"), SearchColumns.active(listOf("inv", "serial"), null))
    }

    @Test
    fun `включённые столбцы не выходят за пределы настроенных`() {
        assertEquals(
            listOf("pp", "serial"),
            SearchColumns.active(listOf("serial", "pp"), "pp,serial,inv")
        )
    }

    @Test
    fun `выключение и повторное включение сохраняют порядок настройки`() {
        val configured = listOf("serial", "pp", "inv")
        val off = SearchColumns.toggle(configured, configured, "serial")
        assertEquals(listOf("pp", "inv"), off)
        assertEquals(configured, SearchColumns.toggle(configured, off, "serial"))
    }

    @Test
    fun `последний включённый столбец выключить нельзя`() {
        val configured = listOf("serial", "pp")
        assertEquals(listOf("pp"), SearchColumns.toggle(configured, listOf("pp"), "pp"))
    }

    @Test
    fun `чужой столбец не меняет набор`() {
        val configured = listOf("serial")
        assertEquals(listOf("serial"), SearchColumns.toggle(configured, listOf("serial"), "inv"))
    }

    @Test
    fun `очистка настройки приводит список к допустимому виду`() {
        assertEquals(
            listOf("pp", "cost"),
            SearchColumns.clean(listOf(" pp ", "cost", "pp", "bogus"))
        )
    }

    @Test
    fun `в правиле автоподстановки не больше трёх столбцов`() {
        var fields = emptyList<String>()
        fields = SearchColumns.toggleField(fields, "serial")
        fields = SearchColumns.toggleField(fields, "pp")
        fields = SearchColumns.toggleField(fields, "inv")
        assertEquals(listOf("serial", "pp", "inv"), fields)
        // четвёртый не добавляется
        assertEquals(listOf("serial", "pp", "inv"), SearchColumns.toggleField(fields, "type"))
    }

    @Test
    fun `последний столбец правила выключить нельзя`() {
        assertEquals(listOf("serial"), SearchColumns.toggleField(listOf("serial"), "serial"))
    }

    @Test
    fun `выключение столбца убирает его из правила`() {
        assertEquals(
            listOf("serial", "inv"),
            SearchColumns.toggleField(listOf("serial", "pp", "inv"), "pp")
        )
    }
}
