package ru.kovtun.salemaker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Полнота карточки: обязательная связка, поля чек-листа и обязательные фото. */
class CompletenessTest {

    private val config: ConfigParser.Config = ConfigParser.parse(
        """
        checklists:
          Принтер/МФУ/сканер:
            checklist_start_column: 57
            photo_slots:
            - slot: 1
              excel_column: R
              required: true
            - slot: 2
              excel_column: S
              required: false
            fields:
            - id: manufacturer
              label: Производитель
              required: true
            - id: model
              label: Модель
              required: true
            - id: counter
              label: Счётчик
              required: true
        """.trimIndent()
    )

    private fun record(
        serial: String = "A123456",
        vendor: String = "HP",
        model: String = "M404",
        condition: String = "Рабочее",
        counter: String = "1000",
        photo1: Boolean = true,
    ) = Record(
        id = "r1",
        registry = "reg",
        serial = serial,
        pp = "",
        type = "Принтер/МФУ/сканер",
        name = "",
        inv = "",
        checklist = mutableMapOf(
            "manufacturer" to vendor,
            "model" to model,
            "counter" to counter,
        ),
        condition = condition,
        price = "1000",
        photos = if (photo1) mutableMapOf(1 to PhotoFile(1, "a.jpg", 10)) else mutableMapOf(),
    )

    @Test
    fun `полная карточка не имеет проблем`() {
        assertEquals(emptyList<String>(), Completeness.problems(record(), config))
        assertTrue(Completeness.isComplete(record(), config))
    }

    @Test
    fun `связка вендор-модель-состояние обязательна`() {
        val problems = Completeness.problems(record(vendor = "", model = "", condition = ""), config)
        assertTrue(problems.any { it.contains("вендор") })
        assertTrue(problems.any { it.contains("модель") })
        assertTrue(problems.any { it.contains("состояние") })
    }

    @Test
    fun `обязательное поле чек-листа попадает в список`() {
        val problems = Completeness.problems(record(counter = ""), config)
        assertTrue(problems.any { it.contains("Счётчик") })
    }

    @Test
    fun `обязательное фото проверяется, необязательное нет`() {
        val withoutPhoto = Completeness.problems(record(photo1 = false), config)
        assertTrue(withoutPhoto.any { it.contains("фото 1") })
        // фото 2 необязательное — его отсутствие проблемой не является
        assertFalse(Completeness.problems(record(), config).any { it.contains("фото 2") })
    }

    @Test
    fun `реестр фильтрует только неполные карточки`() {
        val good = record()
        val bad = record(serial = "B000001", model = "")
        val incomplete = Completeness.incomplete(listOf(good, bad), config)
        assertEquals(1, incomplete.size)
        assertEquals("B000001", incomplete.first().first.serial)
        assertTrue(incomplete.first().second.isNotEmpty())
    }

    @Test
    fun `без номера и типа карточка тоже неполная`() {
        val problems = Completeness.problems(
            record(serial = "").copy(type = ""), config
        )
        assertTrue(problems.any { it.contains("серийного номера") })
        assertTrue(problems.any { it.contains("тип") })
    }
}
