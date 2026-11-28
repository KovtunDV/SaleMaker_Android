package ru.kovtun.salemaker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Транспортное обезличивание пакета АПК (`substitution-v3`).
 * Значения взяты из реального пакета `APK_full_Мурманск_2026-11-28.zip` (пароль Kovtun1972).
 */
class TransportTest {

    private fun manifest(): ApkManifest {
        val text = javaClass.getResourceAsStream("/manifest_full.json")!!.bufferedReader().readText()
        return ApkManifest.parse(text)
    }

    @Test
    fun passwordHashMatchesManifest() {
        val m = manifest()
        assertEquals(
            "3d7b3cf1b2831fbca74c3a5b978fad9717af0ba7bdfb4034af35c2693e38da69",
            Transport.passwordHash("Kovtun1972"),
        )
        assertEquals("3d7b3cf1b2831fbca74c3a5b978fad9717af0ba7bdfb4034af35c2693e38da69", m.passwordHash)
        assertTrue(m.needsPassword)
    }

    @Test
    fun wrongPasswordDoesNotMatch() {
        val cipher = Transport.Cipher("Ковтун1972", manifest().anonymization!!.alphabet)
        assertFalse(cipher.matches(manifest().passwordHash))
    }

    /** Справочник из реального пакета: строки восстановлены в исходные номера. */
    @Test
    fun restoresRealReferenceValues() {
        val m = manifest()
        val cipher = Transport.Cipher("Kovtun1972", m.anonymization!!.alphabet)
        assertTrue(cipher.matches(m.passwordHash))

        assertEquals("005480", cipher.restore("005Itw", 1))
        assertEquals("005571", cipher.restore("005mO4", 2))
        assertEquals("604000083687", cipher.restore("604000xwIvzT", 1))
        assertEquals("CN02FDG172872596A7AS", cipher.restore("CN02FDG1720U5vR2MaOb", 3))
        assertEquals("604550000599033", cipher.restore("6045500z0rNO4OP", 3))
    }

    @Test
    fun sameValueDiffersByRow() {
        val cipher = Transport.Cipher("Kovtun1972", manifest().anonymization!!.alphabet)
        assertNotEquals(cipher.anonymize("SERIAL-0001", 1), cipher.anonymize("SERIAL-0001", 2))
        // повтор возможен только через большой период, а не в соседних строках
        assertNotEquals(cipher.anonymize("SERIAL-0001", 1), cipher.anonymize("SERIAL-0001", 33))
    }

    @Test
    fun anonymizeAndRestoreAreSymmetric() {
        val cipher = Transport.Cipher("Kovtun1972", manifest().anonymization!!.alphabet)
        listOf("ABCDEF", "AB-12345", "AAAAAA", "CN02FDG1720U5vR2MaOb", "604550000599033").forEach { value ->
            (1..3).forEach { row ->
                val masked = cipher.anonymize(value, row)
                assertEquals("$value (строка $row): $masked", value, cipher.restore(masked, row))
            }
        }
    }

    @Test
    fun shortValuesAndUnknownCharsStayUnchanged() {
        val cipher = Transport.Cipher("Kovtun1972", manifest().anonymization!!.alphabet)
        assertEquals("ABC", cipher.restore("ABC", 1))       // короче 4 символов не обезличивается
        assertEquals("", cipher.restore("", 1))
        assertEquals("----", cipher.restore("----", 1))     // символов нет в алфавите
        assertEquals("ABC", cipher.restore("  ABC  ", 1))   // пробелы отсекаются
    }

    @Test
    fun cyrillicAlphabetHas126Chars() {
        assertEquals(126, ApkManifest.CYRILLIC_ALPHABET.length)
        assertEquals("АБВ", Transport.Cipher("secret", ApkManifest.CYRILLIC_ALPHABET)
            .restore("АБВ", 1))  // короче 4 — без изменений
    }

    @Test
    fun shiftDependsOnRowAndPosition() {
        val cipher = Transport.Cipher("Kovtun1972", manifest().anonymization!!.alphabet)
        assertEquals(cipher.shift(1, 0), cipher.shift(1, 0))
        assertNotEquals(cipher.shift(1, 0), cipher.shift(2, 0))
        assertNotEquals(cipher.shift(1, 0), cipher.shift(1, 1))
    }

    @Test
    fun hexIsLowerCaseAndComplete() {
        val hex = Transport.passwordHash("x")
        assertEquals(64, hex.length)
        assertEquals(hex.lowercase(), hex)
    }
}
