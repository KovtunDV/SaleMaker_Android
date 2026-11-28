package ru.kovtun.salemaker.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Совпадение значения источника с карточкой справочника по правилу поиска. */
class AutoMatchTest {

    private val row = RefRow(
        pp = "2024N2",
        serial = "70179093095F2",
        type = "Принтер/МФУ/сканер",
        name = "МФУ Lexmark MX421",
        inv = "604550000240462",
        cost = "0",
        date = "2019-08-27",
        place = "На складе",
        os = "На балансе",
        act = "",
    )

    @Test
    fun `мягкий поиск принимает вхождение части значения`() {
        assertTrue(AutoMatch.accepts(row, listOf("serial"), "7017909", exact = false))
        assertTrue(AutoMatch.accepts(row, listOf("serial"), "095f2", exact = false))
        assertFalse(AutoMatch.accepts(row, listOf("serial"), "7017909", exact = true))
    }

    @Test
    fun `жёсткий поиск требует полного совпадения`() {
        assertTrue(AutoMatch.accepts(row, listOf("serial"), "70179093095F2", exact = true))
        assertTrue(AutoMatch.accepts(row, listOf("inv"), "604550000240462", exact = true))
    }

    @Test
    fun `любой из столбцов правила может совпасть`() {
        assertTrue(AutoMatch.accepts(row, listOf("pp", "serial"), "2024N2", exact = true))
        assertTrue(AutoMatch.accepts(row, listOf("type", "name"), "lexmark", exact = false))
    }

    @Test
    fun `пустое значение не принимается`() {
        assertFalse(AutoMatch.accepts(row, listOf("serial"), "   ", exact = false))
    }

    @Test
    fun `значение не из столбцов правила не принимается`() {
        assertFalse(AutoMatch.accepts(row, listOf("inv"), "70179093095F2", exact = true))
    }
}
