package ru.kovtun.salemaker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Манифест пакета АПК и сценарии приёма по типу пакета. */
class ApkManifestTest {

    private val sha = "a".repeat(64)

    private fun json(
        type: String = "full",
        formatVersion: String = "2",
        anonymized: Boolean = false,
        passwordHash: String = "b".repeat(64),
    ): String = """
        {
          "schema": "salemaker.apk-kit/1",
          "format_version": $formatVersion,
          "package_type": "$type",
          "package_type_label": "Полный пакет",
          "kit_id": "2026-11-28_16-53-48_73eba5",
          "created_at": "2026-11-28T16:53:47+03:00",
          "city": "Мурманск",
          "dictionary_version": "2026-11-28",
          "min_app_version": "1.0.0",
          "csv": {"encoding": "UTF-8", "bom": true, "delimiter": ";", "line_ending": "CRLF"},
          "files": [
            {"name": "config.yaml", "kind": "config", "size": 10, "sha256": "$sha"},
            {"name": "reference.csv", "kind": "reference", "size": 10, "sha256": "$sha", "rows": 2, "mode": "data"}
          ],
          "reference": {"file": "reference.csv", "mode": "data", "rows": 2,
            "columns": ["Серийный номер", "Инв.номер"],
            "anonymized_fields": ["Серийный номер", "Инв.номер"]},
          "anonymization": {"enabled": $anonymized, "algorithm": "substitution-v3",
            "alphabet": "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789",
            "fields": ["Серийный номер", "Инв.номер"]},
          "transport_password_sha256": "$passwordHash",
          "notes": ["Из шаблонов исключены изображения: 12."]
        }
    """.trimIndent()

    @Test
    fun parsesFullManifest() {
        val m = ApkManifest.parse(json())
        assertEquals(KitType.FULL, m.type)
        assertEquals("Полный пакет", m.typeLabel)
        assertEquals("Мурманск", m.city)
        assertEquals(2, m.files.size)
        assertEquals("reference.csv", m.reference?.file)
        assertEquals(listOf("Серийный номер", "Инв.номер"), m.reference?.anonymizedFields)
        assertEquals(";", m.delimiter)
        assertTrue(m.has("config.yaml"))
        assertEquals(1, m.notes.size)
        assertTrue(m.needsPassword.not())   // обезличивание выключено
    }

    @Test
    fun anonymizedPackageNeedsPassword() {
        val m = ApkManifest.parse(json(anonymized = true))
        assertTrue(m.needsPassword)
    }

    /** Старое имя `registry` — синоним `custom_list`. */
    @Test
    fun registryTypeIsCustomList() {
        assertEquals(KitType.CUSTOM_LIST, ApkManifest.parse(json(type = "registry")).type)
        assertEquals(KitType.CUSTOM_LIST, ApkManifest.parse(json(type = "custom_list")).type)
    }

    @Test
    fun unknownTypeIsRejected() {
        val e = assertThrows(KitFormatException::class.java) { ApkManifest.parse(json(type = "mystery")) }
        assertTrue(e.message!!.contains("Неизвестный тип пакета"))
    }

    @Test
    fun missingFormatVersionIsLegacyXlsx() {
        val text = json().replace("\"format_version\": 2,", "")
        val e = assertThrows(KitFormatException::class.java) { ApkManifest.parse(text) }
        assertTrue(e.message!!.contains("устаревшего формата"))
    }

    @Test
    fun newerFormatIsRejected() {
        val e = assertThrows(KitFormatException::class.java) { ApkManifest.parse(json(formatVersion = "3")) }
        assertTrue(e.message!!.contains("новее поддерживаемого"))
    }

    @Test
    fun unknownSchemaIsRejected() {
        val text = json().replace("salemaker.apk-kit/1", "salemaker.apk-kit/2")
        val e = assertThrows(KitFormatException::class.java) { ApkManifest.parse(text) }
        assertTrue(e.message!!.contains("схема"))
    }

    @Test
    fun badChecksumIsRejected() {
        val text = json().replace("\"sha256\": \"$sha\", \"rows\"", "\"sha256\": \"коротко\", \"rows\"")
        val e = assertThrows(KitFormatException::class.java) { ApkManifest.parse(text) }
        assertTrue(e.message!!.contains("SHA-256"))
    }

    @Test
    fun realPackageManifestParses() {
        val text = javaClass.getResourceAsStream("/manifest_full.json")!!.bufferedReader().readText()
        val m = ApkManifest.parse(text)
        assertEquals(KitType.FULL, m.type)
        assertEquals("2026-11-28_16-53-48_73eba5", m.kitId)
        assertEquals("Мурманск", m.city)
        assertEquals("2026-11-28", m.dictionaryVersion)
        assertEquals(5, m.files.size)
        assertEquals(20411, m.reference?.rows)
        assertEquals(1056, m.priceReference?.rows)
        assertEquals(10, m.reference?.columns?.size)
        assertEquals(62, m.anonymization?.alphabet?.length)
        assertTrue(m.needsPassword)
        assertTrue(m.has("registry_template.csv"))
        assertNull(m.registry)
        assertEquals("checklist_templates.yaml", m.templates?.file)
    }

    // ---------------------------------------------------------------- сценарии

    @Test
    fun serviceUpdateKeepsExistingReference() {
        assertEquals(ReferenceAction.KEEP, KitScenario.referenceAction(KitType.SERVICE_UPDATE, 20411))
        assertEquals(ReferenceAction.CREATE_EMPTY, KitScenario.referenceAction(KitType.SERVICE_UPDATE, 0))
    }

    @Test
    fun referenceTypesReplaceDictionary() {
        assertEquals(ReferenceAction.REPLACE, KitScenario.referenceAction(KitType.REFERENCE_ONLY, 0))
        assertEquals(ReferenceAction.REPLACE, KitScenario.referenceAction(KitType.FULL, 20411))
    }

    @Test
    fun customListDoesNotTouchDictionary() {
        assertEquals(ReferenceAction.NONE, KitScenario.referenceAction(KitType.CUSTOM_LIST, 20411))
    }

    @Test
    fun packageTypeRequirements() {
        assertTrue(KitType.FULL.replacesReference)
        assertTrue(KitType.REFERENCE_ONLY.replacesReference)
        assertTrue(!KitType.SERVICE_UPDATE.replacesReference)
        assertTrue(!KitType.CUSTOM_LIST.replacesReference)
    }
}
