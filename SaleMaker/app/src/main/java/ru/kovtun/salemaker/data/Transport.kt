package ru.kovtun.salemaker.data

import java.security.MessageDigest

/**
 * Транспортное обезличивание пакета АПК: `substitution-v3`
 * (`docs/APK_PACKAGE_PARSING.md`, раздел 6).
 *
 * Пароль в пакете не передаётся — только `SHA-256(UTF-8(prefix + пароль))`.
 * Из этого же хеша строится таблица замены, поэтому восстановление детерминировано.
 */
object Transport {

    const val PASSWORD_PREFIX = "salemaker.apk.transport.v1:"
    const val PASSWORD_INPUT = "salemaker.apk.transport.v1:<password>"

    fun hash(password: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest((PASSWORD_PREFIX + password).toByteArray(Charsets.UTF_8))

    fun passwordHash(password: String): String = hex(hash(password))

    fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        bytes.forEach { append("%02x".format(it)) }
    }

    /** Таблица прямой/обратной замены для конкретного пароля и алфавита. */
    class Cipher(password: String, alphabet: String = ApkManifest.DEFAULT_ALPHABET) {

        val alphabet: String = alphabet.ifEmpty { ApkManifest.DEFAULT_ALPHABET }
        private val hash: ByteArray = hash(password)
        private val index: Map<Char, Int> = this.alphabet.withIndex().associate { it.value to it.index }
        private val table: Map<Char, Char>
        private val reverse: Map<Char, Char>

        init {
            val shuffled = shuffledAlphabet(hash, this.alphabet)
            table = this.alphabet.withIndex().associate { it.value to shuffled[it.index] }
            reverse = shuffled.withIndex().associate { it.value to this.alphabet[it.index] }
        }

        val passwordHash: String get() = hex(hash)

        fun matches(expected: String): Boolean = expected.isBlank() || passwordHash.equals(expected, true)

        /** Смещение по алфавиту для строки [row] (с 1) и позиции символа [position] (с 0). */
        fun shift(row: Int, position: Int): Int {
            val r = if (row < 1) 1 else row
            val n = alphabet.length
            if (n < 2) return 0
            val byte = hash[(r - 1) % hash.size].toInt() and 0xFF
            val cycle = (r - 1) / hash.size
            return 1 + ((byte + (r - 1) + position + cycle * 13) % (n - 1))
        }

        /**
         * Прямое обезличивание: левая половина без изменений, каждый символ правой
         * заменяется по таблице и сдвигается по алфавиту.
         */
        fun anonymize(value: String, row: Int): String {
            val v = value.trim()
            if (v.length < 4) return v
            val cut = v.length / 2
            val out = StringBuilder(v.length)
            for (p in v.indices) {
                val ch = v[p]
                if (p < cut || !index.containsKey(ch)) { out.append(ch); continue }
                val base = table[ch] ?: ch
                val pos = index[base] ?: 0
                out.append(alphabet[(pos + shift(row, p)) % alphabet.length])
            }
            return out.toString()
        }

        /** Обратное преобразование (раздел 6.5): сдвиг назад по алфавиту, затем обратная таблица. */
        fun restore(value: String, row: Int): String {
            val v = value.trim()
            if (v.length < 4) return v
            val cut = v.length / 2
            val n = alphabet.length
            val out = StringBuilder(v.length)
            for (p in v.indices) {
                val ch = v[p]
                if (p < cut || !index.containsKey(ch)) { out.append(ch); continue }
                val pos = index.getValue(ch)
                val base = alphabet[((pos - shift(row, p)) % n + n) % n]
                out.append(reverse[base] ?: base)
            }
            return out.toString()
        }

        private companion object {
            /** Перестановка алфавита по xorshift32 от первых 4 байт хеша. */
            fun shuffledAlphabet(hash: ByteArray, alphabet: String): List<Char> {
                val n = alphabet.length
                val out = alphabet.toMutableList()
                if (n < 2) return out
                var x = ((hash[0].toInt() and 0xFF).toLong() shl 24) or
                    ((hash[1].toInt() and 0xFF).toLong() shl 16) or
                    ((hash[2].toInt() and 0xFF).toLong() shl 8) or
                    (hash[3].toInt() and 0xFF).toLong()
                if (x == 0L) x = 0x9E3779B9L
                fun next(): Double {
                    x = (x xor (x shl 13)) and MASK
                    x = (x xor (x ushr 17)) and MASK
                    x = (x xor (x shl 5)) and MASK
                    return x.toDouble() / 4294967296.0
                }
                for (i in n - 1 downTo 1) {
                    val j = (next() * (i + 1)).toInt().coerceIn(0, i)
                    val t = out[i]
                    out[i] = out[j]
                    out[j] = t
                }
                return out
            }

            const val MASK = 0xFFFFFFFFL
        }
    }


}
