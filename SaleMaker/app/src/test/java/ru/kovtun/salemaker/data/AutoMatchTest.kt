package ru.kovtun.salemaker.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Совпадение значения источника с записью по правилу поиска (жёстко/мягко). */
class AutoMatchTest {

    private val row = mapOf(
        "serial" to "70179093095F2",
        "pp" to "2024N2",
        "type" to "Принтер/МФУ/сканер",
        "name" to "МФУ Lexmark MX421",
        "inv" to "604550000240462",
        "cost" to "0",
        "date" to "2019-08-27",
        "place" to "На складе",
        "os" to "На балансе",
        "act" to "",
    )

    private val table = mapOf(
        "Инв. номер" to "604550000240462",
        "Наименование" to "МФУ Lexmark MX421",
    )

    @Test
    fun `мягкий поиск принимает вхождение части значения`() {
        assertTrue(AutoMatch.accepts(listOf("serial"), row, "7017909", exact = false))
        assertTrue(AutoMatch.accepts(listOf("serial"), row, "095f2", exact = false))
        assertFalse(AutoMatch.accepts(listOf("serial"), row, "7017909", exact = true))
    }

    @Test
    fun `жёсткий поиск требует полного совпадения`() {
        assertTrue(AutoMatch.accepts(listOf("serial"), row, "70179093095F2", exact = true))
        assertTrue(AutoMatch.accepts(listOf("inv"), row, "604550000240462", exact = true))
    }

    @Test
    fun `любая из колонок правила может совпасть`() {
        assertTrue(AutoMatch.accepts(listOf("pp", "serial"), row, "2024N2", exact = true))
        assertTrue(AutoMatch.accepts(listOf("type", "name"), row, "lexmark", exact = false))
    }

    @Test
    fun `в загруженной таблице колонки ищутся по названиям`() {
        assertTrue(AutoMatch.accepts(listOf("Инв. номер"), table, "604550000240462", exact = true))
        assertTrue(AutoMatch.accepts(listOf("Наименование"), table, "lexmark", exact = false))
        assertFalse(AutoMatch.accepts(listOf("Инв. номер"), table, "7017909", exact = false))
    }

    @Test
    fun `пустое значение не принимается`() {
        assertFalse(AutoMatch.accepts(listOf("serial"), row, "   ", exact = false))
    }

    @Test
    fun `значение не из колонок правила не принимается`() {
        assertFalse(AutoMatch.accepts(listOf("inv"), row, "70179093095F2", exact = true))
    }
}
