package ru.kovtun.salemaker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Разбор разделов пакета: справочник (обезличивание) и произвольный список. */
class KitSectionsTest {

    private val sha = "a".repeat(64)

    private fun manifest(
        type: String = "reference_only",
        password: String = "",
        anonymizedFields: String = "[]",
    ): ApkManifest {
        val hash = if (password.isBlank()) "null" else "\"${Transport.passwordHash(password)}\""
        val json = """
            {
              "schema": "salemaker.apk-kit/1",
              "format_version": 2,
              "package_type": "$type",
              "kit_id": "test",
              "csv": {"encoding": "UTF-8", "bom": true, "delimiter": ";"},
              "files": [
                {"name": "reference.csv", "kind": "reference", "size": 0, "sha256": "$sha"},
                {"name": "registry.csv", "kind": "registry", "size": 0, "sha256": "$sha"}
              ],
              "reference": {"file": "reference.csv", "mode": "data", "rows": 0,
                "columns": ["Серийный номер", "Тип оборудования", "Инв.номер", "Наименование в SAP"],
                "anonymized_fields": $anonymizedFields},
              "registry": {"file": "registry.csv", "rows": 0,
                "columns": ["Серийный номер", "Тип оборудования", "Инв.номер", "Наименование в SAP",
                            "Качество оборудования", "ЦЕНА реализации", "Производитель", "Диагональ"],
                "anonymized_fields": $anonymizedFields},
              "anonymization": {"enabled": ${password.isNotBlank()}, "algorithm": "substitution-v3",
                "alphabet": "${ApkManifest.DEFAULT_ALPHABET}", "fields": $anonymizedFields},
              "transport_password_sha256": $hash
            }
        """.trimIndent()
        return ApkManifest.parse(json)
    }

    private fun config(): ConfigParser.Config = ConfigParser.parse(
        """
        checklists:
          Монитор:
            fields:
            - id: manufacturer
              label: Производитель
            - id: diagonal
              label: Диагональ
        """.trimIndent()
    )

    @Test
    fun referenceRestoresAnonymizedColumnsByRowNumber() {
        val m = manifest(password = "secret", anonymizedFields = "[\"Серийный номер\"]")
        val cipher = Transport.Cipher("secret", m.anonymization!!.alphabet)
        val masked1 = cipher.anonymize("SERIAL-0001", 1)
        val masked2 = cipher.anonymize("SERIAL-0001", 2)
        val csv = "Серийный номер;Тип оборудования;Инв.номер;Наименование в SAP\r\n" +
            "$masked1;Монитор;100;Монитор Dell\r\n" +
            "$masked2;Монитор;200;Монитор LG\r\n"

        val parsed = KitSections.reference(csv, m, config(), cipher)

        assertEquals(2, parsed.rows.size)
        assertEquals("SERIAL-0001", parsed.rows[0].serial)
        assertEquals("SERIAL-0001", parsed.rows[1].serial)
        assertEquals("100", parsed.rows[0].inv)      // не обезличен — как есть
        assertEquals("Монитор LG", parsed.rows[1].name)
        assertTrue(masked1 != masked2)               // одинаковое значение в разных строках
    }

    @Test
    fun referenceKeepsRowsWithoutSerialButDropsEmptyOnes() {
        val m = manifest()
        val csv = "Серийный номер;Тип оборудования;Инв.номер;Наименование в SAP\r\n" +
            ";Монитор;100;Монитор Dell\r\n" +
            ";;;\r\n" +
            "ABC;Принтер;200;Принтер HP\r\n"

        val parsed = KitSections.reference(csv, m, config(), null)

        assertEquals(2, parsed.rows.size)
        assertEquals("", parsed.rows[0].serial)
        assertEquals("Монитор", parsed.rows[0].type)
        assertEquals("ABC", parsed.rows[1].serial)
    }

    @Test
    fun referenceColumnsComeFromCsvHeader() {
        val m = manifest()
        val csv = "\uFEFFСерийный номер;Тип оборудования;Инв.номер;Наименование в SAP\r\nABC;Принтер;200;Принтер HP\r\n"
        val parsed = KitSections.reference(csv, m, config(), null)
        assertEquals(4, parsed.columns.size)
        assertEquals("ABC", parsed.rows[0].serial)
        assertEquals("Принтер HP", parsed.rows[0].name)
    }

    @Test
    fun registryMapsCoreFieldsAndChecklistByLabel() {
        val m = manifest(type = "custom_list")
        val csv = "Серийный номер;Тип оборудования;Инв.номер;Наименование в SAP;" +
            "Качество оборудования;ЦЕНА реализации;Производитель;Диагональ\r\n" +
            "701790930950R;Монитор;604000083687;\"Монитор Dell 23\"\" E2316H\";" +
            "Рабочее;4000;DELL;23\r\n"

        val records = KitSections.registry(csv, m, config(), null)

        assertEquals(1, records.size)
        val rec = records[0]
        assertEquals("701790930950R", rec.serial)
        assertEquals("Монитор", rec.type)
        assertEquals("604000083687", rec.inv)
        assertEquals("Монитор Dell 23\" E2316H", rec.name)
        assertEquals("Рабочее", rec.condition)
        assertEquals("4000", rec.price)
        assertEquals("DELL", rec.checklist["manufacturer"])
        assertEquals("23", rec.checklist["diagonal"])
    }

    @Test
    fun registrySkipsRowsWithoutSerial() {
        val m = manifest(type = "custom_list")
        val csv = "Серийный номер;Тип оборудования;Инв.номер;Наименование в SAP;" +
            "Качество оборудования;ЦЕНА реализации;Производитель;Диагональ\r\n" +
            ";Монитор;;;;;;\r\n" +
            "ABC;Принтер;;;;;;\r\n"
        val records = KitSections.registry(csv, m, config(), null)
        assertEquals(1, records.size)
        assertEquals("ABC", records[0].serial)
    }

    @Test
    fun registryRestoresAnonymizedSerial() {
        val m = manifest(type = "custom_list", password = "secret", anonymizedFields = "[\"Серийный номер\"]")
        val cipher = Transport.Cipher("secret", m.anonymization!!.alphabet)
        val masked = cipher.anonymize("701790930950R", 1)
        val csv = "Серийный номер;Тип оборудования;Инв.номер;Наименование в SAP;" +
            "Качество оборудования;ЦЕНА реализации;Производитель;Диагональ\r\n" +
            "$masked;Монитор;;;;;;;;\r\n"

        val records = KitSections.registry(csv, m, config(), cipher)
        assertEquals(1, records.size)
        assertEquals("701790930950R", records[0].serial)
    }

    @Test
    fun pricesMapColumnsByNameIncludingDuplicates() {
        val m = manifest(type = "full")
        val csv = "Наименование;Вендор;Модель;Состояние ТМЦ;Начальная цена реализации;" +
            "ФОТО аналогов на авито;ФОТО аналогов на авито\r\n" +
            "Докстанция;LENOVO;ThinkPad Ultra Dock 90 W;Рабочее;1500;a.jpg;b.jpg\r\n" +
            ";;;;;;\r\n" +
            "Принтер;LEXMARK;MX410de;Рабочее;5000;c.jpg;\r\n"

        val rows = KitSections.prices(csv, m, config())
        assertEquals(2, rows.size)
        assertEquals("LENOVO", rows[0].vendor)
        assertEquals("ThinkPad Ultra Dock 90 W", rows[0].model)
        assertEquals("Рабочее", rows[0].condition)
        assertEquals("1500", rows[0].price)
        assertEquals("Докстанция", rows[0].name)
        assertEquals("LEXMARK", rows[1].vendor)
    }

    /** Цена ищется по вендор+модель+состояние: повтор той же тройки не сохраняется. */
    @Test
    fun pricesDropDuplicateVendorModelCondition() {
        val m = manifest(type = "full")
        val csv = "Наименование;Вендор;Модель;Состояние ТМЦ;Начальная цена реализации\r\n" +
            "Монитор;DELL;E2316H;Рабочее;4000\r\n" +
            "Монитор (повтор);DELL;E2316H;Рабочее;4500\r\n" +
            "Монитор;DELL;E2316H;Дефектное;2000\r\n"

        val rows = KitSections.prices(csv, m, config())
        assertEquals(2, rows.size)
        assertEquals("4000", rows[0].price)
        assertEquals("Дефектное", rows[1].condition)
    }
}
