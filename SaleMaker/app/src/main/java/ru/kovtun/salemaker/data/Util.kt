package ru.kovtun.salemaker.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream

/** Мелкие утилиты: настройки, имена файлов, сжатие фото. */
object Util {

    private const val PREFS = "salemaker"

    /** Режим поиска по справочнику: «мягкий» — по вхождению, «жёсткий» — точное совпадение. */
    const val SEARCH_SOFT = "soft"
    const val SEARCH_HARD = "hard"

    fun searchMode(context: Context): String =
        if ((settings(context)["search_mode"] ?: SEARCH_SOFT) == SEARCH_HARD) SEARCH_HARD else SEARCH_SOFT

    fun setSearchMode(context: Context, mode: String) =
        saveSetting(context, "search_mode", if (mode == SEARCH_HARD) SEARCH_HARD else SEARCH_SOFT)

    fun isHardSearch(context: Context): Boolean = searchMode(context) == SEARCH_HARD

    // ---- столбцы поиска по справочнику: до 3, порядок = приоритет -----------------

    /** Настроенный порядок поиска, например `serial,pp,inv`. */
    const val SEARCH_COLS = "search_columns"

    /** Какие из настроенных столбцов включены сейчас (тап по чипу в окне поиска). */
    const val SEARCH_COLS_ACTIVE = "search_columns_active"

    /** Ключи столбцов справочника, доступных для поиска. */
    val SEARCH_FIELD_KEYS = SearchColumns.FIELDS

    /** Поиск по умолчанию — как было до настройки: серийный номер, затем номер п/п. */
    val DEFAULT_SEARCH_COLUMNS = SearchColumns.DEFAULT

    /** Короткие подписи для чипов: длинные названия не помещаются в строку. */
    private val SEARCH_SHORT = mapOf(
        "serial" to "Серийный",
        "pp" to "п/п",
        "type" to "Тип",
        "name" to "Наимен.",
        "inv" to "Инв. №",
        "cost" to "Стоим.",
        "date" to "Дата",
        "place" to "Место",
        "os" to "Баланс",
        "act" to "Акт",
    )

    fun searchColumnLabel(key: String): String = SEARCH_SHORT[key] ?: key

    private fun parseColumns(raw: String?): List<String> = SearchColumns.parse(raw)

    /** Настроенные столбцы поиска (не больше трёх, порядок сохраняется). */
    fun searchColumns(context: Context): List<String> =
        SearchColumns.configured(settings(context)[SEARCH_COLS])

    fun setSearchColumns(context: Context, cols: List<String>) {
        val clean = SearchColumns.clean(cols)
        saveSetting(context, SEARCH_COLS, clean.joinToString(","))
        // активные столбцы не могут выйти за пределы настроенных
        val active = activeSearchColumns(context).filter { it in clean }
        saveSetting(context, SEARCH_COLS_ACTIVE, (active.ifEmpty { clean }).joinToString(","))
    }

    /** Включённые сейчас столбцы в порядке настройки (по умолчанию — все настроенные). */
    fun activeSearchColumns(context: Context): List<String> =
        SearchColumns.active(searchColumns(context), settings(context)[SEARCH_COLS_ACTIVE])

    fun setActiveSearchColumns(context: Context, active: List<String>) {
        val cols = searchColumns(context)
        val clean = active.filter { it in cols }.distinct()
        saveSetting(context, SEARCH_COLS_ACTIVE, (clean.ifEmpty { cols }).joinToString(","))
    }

    /** Тап по чипу столбца: выключает или включает его. Хотя бы один столбец остаётся. */
    fun toggleSearchColumn(context: Context, key: String): List<String> {
        val next = SearchColumns.toggle(searchColumns(context), activeSearchColumns(context), key)
        setActiveSearchColumns(context, next)
        return activeSearchColumns(context)
    }

    fun settings(context: Context): MutableMap<String, String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val out = HashMap<String, String>()
        prefs.all.forEach { (k, v) -> if (v is String) out[k] = fixDateString(v) }
        return out
    }

    /** Чинит значения, сохранённые ранее как Date.toString() (Mon Nov 01 00:00:00 MSK 2026). */
    private fun fixDateString(value: String): String {
        val pattern = Regex("^[A-Z][a-z]{2} [A-Z][a-z]{2} \\d{2} \\d{2}:\\d{2}:\\d{2} .* \\d{4}$")
        if (!pattern.matches(value)) return value
        return runCatching {
            val parser = java.text.SimpleDateFormat("EEE MMM dd HH:mm:ss zzz yyyy", java.util.Locale.US)
            val date = parser.parse(value) ?: return@runCatching value
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
            fmt.format(date)
        }.getOrDefault(value)
    }

    fun saveSetting(context: Context, key: String, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, value).apply()
    }

    fun saveSettings(context: Context, values: Map<String, String>) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        values.forEach { (k, v) -> editor.putString(k, v) }
        editor.apply()
    }

    /** {серийный номер}-{слот}.jpg с заменой недопустимых символов. */
    fun photoName(serial: String, slot: Int): String {
        val clean = serial.trim()
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim(' ', '.')
            .ifBlank { "без_номера" }
        return "$clean-$slot.jpg"
    }

    /** Сжимает JPEG до лимита кБ, уменьшая разрешение и качество. */
    fun compressToLimit(src: File, dst: File, maxKb: Int, maxSide: Int = 2000): Long {
        var bitmap = BitmapFactory.decodeFile(src.absolutePath) ?: return 0
        bitmap = applyExif(src, bitmap)
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height))
        if (scale < 1f) {
            bitmap = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        }
        var quality = 88
        var size = writeJpeg(bitmap, dst, quality)
        while (size > maxKb * 1024L && quality > 40) {
            quality -= 8
            size = writeJpeg(bitmap, dst, quality)
        }
        var current = bitmap
        while (size > maxKb * 1024L && current.width > 480) {
            current = Bitmap.createScaledBitmap(current, current.width * 4 / 5, current.height * 4 / 5, true)
            size = writeJpeg(current, dst, quality)
        }
        return size
    }

    private fun writeJpeg(bitmap: Bitmap, file: File, quality: Int): Long {
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out) }
        return file.length()
    }

    private fun applyExif(file: File, bitmap: Bitmap): Bitmap {
        return try {
            val exif = ExifInterface(file.absolutePath)
            val rotation = when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (rotation == 0f) bitmap else Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height,
                Matrix().apply { postRotate(rotation) }, true
            )
        } catch (e: Exception) {
            bitmap
        }
    }

    fun humanBytes(bytes: Long): String = when {
        bytes > 1024 * 1024 -> "%.1f МБ".format(bytes / 1024.0 / 1024.0)
        bytes > 1024 -> "%.0f КБ".format(bytes / 1024.0)
        else -> "$bytes Б"
    }

    /** «1 строка», «2 строки», «20411 строк» — числительные для строк/записей. */
    fun pluralRows(count: Int, one: String = "строка", few: String = "строки", many: String = "строк"): String {
        val word = when {
            count % 100 in 11..14 -> many
            count % 10 == 1 -> one
            count % 10 in 2..4 -> few
            else -> many
        }
        return "$count $word"
    }

    // ---------------------------------------------------------------- звуки чекования

    /** Настройка звуков при чековании списка (по умолчанию включены). */
    const val KEY_CHECK_SOUND = "check_sound"

    /**
     * Настройка «показывать найденную запись на подтверждение ввода»:
     * `"1"` — спрашивать перед записью, `"0"` — применять сразу со звуком.
     */
    const val KEY_CHECK_CONFIRM = "check_confirm"

    fun checkSoundEnabled(context: Context): Boolean =
        (settings(context)[KEY_CHECK_SOUND] ?: "1") != "0"

    /** По умолчанию результат показывается на подтверждение. */
    fun checkConfirm(context: Context): Boolean =
        (settings(context)[KEY_CHECK_CONFIRM] ?: "1") != "0"

    /** Вид сигнала: успешная запись, нет совпадений, дублирование. */
    enum class CheckSound { SUCCESS, FAIL, DUPLICATE }

    /**
     * Короткие сигналы чекования (в фоне, чтобы не задерживать поиск):
     * успех — два пика, не найдено — низкий сигнал, дублирование — три пика.
     */
    fun playCheckSound(context: Context, sound: CheckSound) {
        if (!checkSoundEnabled(context)) return
        val volume = 90
        Thread {
            val tone = runCatching {
                android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, volume)
            }.getOrNull() ?: return@Thread
            try {
                when (sound) {
                    CheckSound.SUCCESS -> {
                        tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 70)
                        Thread.sleep(110)
                        tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 90)
                        Thread.sleep(150)
                    }
                    CheckSound.FAIL -> {
                        tone.startTone(android.media.ToneGenerator.TONE_PROP_NACK, 300)
                        Thread.sleep(340)
                    }
                    CheckSound.DUPLICATE -> {
                        repeat(3) {
                            tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 60)
                            Thread.sleep(100)
                        }
                    }
                }
            } catch (_: InterruptedException) {
                // поток прерывается при закрытии приложения — ничего не делаем
            } finally {
                runCatching { tone.release() }
            }
        }.apply { isDaemon = true }.start()
    }
}
