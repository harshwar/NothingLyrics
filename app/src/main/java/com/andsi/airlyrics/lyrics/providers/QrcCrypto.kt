package com.andsi.airlyrics.lyrics.providers

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

internal object QrcCrypto {
    private val QRC_KEY = "!@#)(*$%123ZXC!@!@#)(NHL".toByteArray(Charsets.US_ASCII)

    private val SBOX: Array<IntArray> = arrayOf(
        intArrayOf(
            14, 4, 13, 1, 2, 15, 11, 8, 3, 10, 6, 12, 5, 9, 0, 7, 0, 15, 7, 4, 14, 2, 13, 1, 10, 6, 12,
            11, 9, 5, 3, 8, 4, 1, 14, 8, 13, 6, 2, 11, 15, 12, 9, 7, 3, 10, 5, 0, 15, 12, 8, 2, 4, 9,
            1, 7, 5, 11, 3, 14, 10, 0, 6, 13
        ),
        intArrayOf(
            15, 1, 8, 14, 6, 11, 3, 4, 9, 7, 2, 13, 12, 0, 5, 10, 3, 13, 4, 7, 15, 2, 8, 15, 12, 0, 1,
            10, 6, 9, 11, 5, 0, 14, 7, 11, 10, 4, 13, 1, 5, 8, 12, 6, 9, 3, 2, 15, 13, 8, 10, 1, 3, 15,
            4, 2, 11, 6, 7, 12, 0, 5, 14, 9
        ),
        intArrayOf(
            10, 0, 9, 14, 6, 3, 15, 5, 1, 13, 12, 7, 11, 4, 2, 8, 13, 7, 0, 9, 3, 4, 6, 10, 2, 8, 5,
            14, 12, 11, 15, 1, 13, 6, 4, 9, 8, 15, 3, 0, 11, 1, 2, 12, 5, 10, 14, 7, 1, 10, 13, 0, 6,
            9, 8, 7, 4, 15, 14, 3, 11, 5, 2, 12
        ),
        intArrayOf(
            7, 13, 14, 3, 0, 6, 9, 10, 1, 2, 8, 5, 11, 12, 4, 15, 13, 8, 11, 5, 6, 15, 0, 3, 4, 7, 2,
            12, 1, 10, 14, 9, 10, 6, 9, 0, 12, 11, 7, 13, 15, 1, 3, 14, 5, 2, 8, 4, 3, 15, 0, 6, 10,
            10, 13, 8, 9, 4, 5, 11, 12, 7, 2, 14
        ),
        intArrayOf(
            2, 12, 4, 1, 7, 10, 11, 6, 8, 5, 3, 15, 13, 0, 14, 9, 14, 11, 2, 12, 4, 7, 13, 1, 5, 0, 15,
            10, 3, 9, 8, 6, 4, 2, 1, 11, 10, 13, 7, 8, 15, 9, 12, 5, 6, 3, 0, 14, 11, 8, 12, 7, 1, 14,
            2, 13, 6, 15, 0, 9, 10, 4, 5, 3
        ),
        intArrayOf(
            12, 1, 10, 15, 9, 2, 6, 8, 0, 13, 3, 4, 14, 7, 5, 11, 10, 15, 4, 2, 7, 12, 9, 5, 6, 1, 13,
            14, 0, 11, 3, 8, 9, 14, 15, 5, 2, 8, 12, 3, 7, 0, 4, 10, 1, 13, 11, 6, 4, 3, 2, 12, 9, 5,
            15, 10, 11, 14, 1, 7, 6, 0, 8, 13
        ),
        intArrayOf(
            4, 11, 2, 14, 15, 0, 8, 13, 3, 12, 9, 7, 5, 10, 6, 1, 13, 0, 11, 7, 4, 9, 1, 10, 14, 3, 5,
            12, 2, 15, 8, 6, 1, 4, 11, 13, 12, 3, 7, 14, 10, 15, 6, 8, 0, 5, 9, 2, 6, 11, 13, 8, 1, 4,
            10, 7, 9, 5, 0, 15, 14, 2, 3, 12
        ),
        intArrayOf(
            13, 2, 8, 4, 6, 15, 11, 1, 10, 9, 3, 14, 5, 0, 12, 7, 1, 15, 13, 8, 10, 3, 7, 4, 12, 5, 6,
            11, 0, 14, 9, 2, 7, 11, 4, 1, 9, 12, 14, 2, 0, 6, 10, 13, 15, 3, 5, 8, 2, 1, 14, 7, 4, 10,
            8, 13, 15, 12, 9, 0, 3, 5, 6, 11
        )
    )

    private val KEY_RND_SHIFT = intArrayOf(1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1)
    private val KEY_PERM_C = intArrayOf(
        56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17, 9, 1, 58, 50, 42, 34, 26, 18, 10, 2, 59,
        51, 43, 35
    )
    private val KEY_PERM_D = intArrayOf(
        62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5, 60, 52, 44, 36, 28, 20, 12, 4,
        27, 19, 11, 3
    )
    private val KEY_COMPRESSION = intArrayOf(
        13, 16, 10, 23, 0, 4, 2, 27, 14, 5, 20, 9, 22, 18, 11, 3, 25, 7, 15, 6, 26, 19, 12, 1, 40, 51,
        30, 36, 46, 54, 29, 39, 50, 44, 32, 47, 43, 48, 38, 55, 33, 52, 45, 41, 49, 35, 28, 31
    )

    private fun bitnum(a: ByteArray, offset: Int, b: Int, c: Int): UInt {
        val byteIdx = offset + (b / 32) * 4 + 3 - (b % 32) / 8
        val bit = ((a[byteIdx].toInt() and 0xFF) ushr (7 - (b % 8))) and 0x01
        return bit.toUInt() shl c
    }

    private fun bitnumIntr(a: UInt, b: Int, c: Int): Int =
        (((a shr (31 - b)) and 1u).toInt()) shl c

    private fun bitnumIntl(a: UInt, b: Int, c: Int): UInt =
        ((a shl b) and 0x80000000u) shr c

    private fun sboxBit(a: Int): Int =
        (a and 0x20) or ((a and 0x1f) ushr 1) or ((a and 0x01) shl 4)

    private fun initialPermutation(input: ByteArray, off: Int): Pair<UInt, UInt> {
        val s0 = bitnum(input, off, 57, 31) or bitnum(input, off, 49, 30) or bitnum(input, off, 41, 29) or
            bitnum(input, off, 33, 28) or bitnum(input, off, 25, 27) or bitnum(input, off, 17, 26) or
            bitnum(input, off, 9, 25) or bitnum(input, off, 1, 24) or bitnum(input, off, 59, 23) or
            bitnum(input, off, 51, 22) or bitnum(input, off, 43, 21) or bitnum(input, off, 35, 20) or
            bitnum(input, off, 27, 19) or bitnum(input, off, 19, 18) or bitnum(input, off, 11, 17) or
            bitnum(input, off, 3, 16) or bitnum(input, off, 61, 15) or bitnum(input, off, 53, 14) or
            bitnum(input, off, 45, 13) or bitnum(input, off, 37, 12) or bitnum(input, off, 29, 11) or
            bitnum(input, off, 21, 10) or bitnum(input, off, 13, 9) or bitnum(input, off, 5, 8) or
            bitnum(input, off, 63, 7) or bitnum(input, off, 55, 6) or bitnum(input, off, 47, 5) or
            bitnum(input, off, 39, 4) or bitnum(input, off, 31, 3) or bitnum(input, off, 23, 2) or
            bitnum(input, off, 15, 1) or bitnum(input, off, 7, 0)

        val s1 = bitnum(input, off, 56, 31) or bitnum(input, off, 48, 30) or bitnum(input, off, 40, 29) or
            bitnum(input, off, 32, 28) or bitnum(input, off, 24, 27) or bitnum(input, off, 16, 26) or
            bitnum(input, off, 8, 25) or bitnum(input, off, 0, 24) or bitnum(input, off, 58, 23) or
            bitnum(input, off, 50, 22) or bitnum(input, off, 42, 21) or bitnum(input, off, 34, 20) or
            bitnum(input, off, 26, 19) or bitnum(input, off, 18, 18) or bitnum(input, off, 10, 17) or
            bitnum(input, off, 2, 16) or bitnum(input, off, 60, 15) or bitnum(input, off, 52, 14) or
            bitnum(input, off, 44, 13) or bitnum(input, off, 36, 12) or bitnum(input, off, 28, 11) or
            bitnum(input, off, 20, 10) or bitnum(input, off, 12, 9) or bitnum(input, off, 4, 8) or
            bitnum(input, off, 62, 7) or bitnum(input, off, 54, 6) or bitnum(input, off, 46, 5) or
            bitnum(input, off, 38, 4) or bitnum(input, off, 30, 3) or bitnum(input, off, 22, 2) or
            bitnum(input, off, 14, 1) or bitnum(input, off, 6, 0)

        return s0 to s1
    }

    private fun inversePermutation(s0: UInt, s1: UInt): ByteArray {
        val data = ByteArray(8)
        data[3] = (bitnumIntr(s1, 7, 7) or bitnumIntr(s0, 7, 6) or bitnumIntr(s1, 15, 5) or bitnumIntr(s0, 15, 4) or
            bitnumIntr(s1, 23, 3) or bitnumIntr(s0, 23, 2) or bitnumIntr(s1, 31, 1) or bitnumIntr(s0, 31, 0)).toByte()
        data[2] = (bitnumIntr(s1, 6, 7) or bitnumIntr(s0, 6, 6) or bitnumIntr(s1, 14, 5) or bitnumIntr(s0, 14, 4) or
            bitnumIntr(s1, 22, 3) or bitnumIntr(s0, 22, 2) or bitnumIntr(s1, 30, 1) or bitnumIntr(s0, 30, 0)).toByte()
        data[1] = (bitnumIntr(s1, 5, 7) or bitnumIntr(s0, 5, 6) or bitnumIntr(s1, 13, 5) or bitnumIntr(s0, 13, 4) or
            bitnumIntr(s1, 21, 3) or bitnumIntr(s0, 21, 2) or bitnumIntr(s1, 29, 1) or bitnumIntr(s0, 29, 0)).toByte()
        data[0] = (bitnumIntr(s1, 4, 7) or bitnumIntr(s0, 4, 6) or bitnumIntr(s1, 12, 5) or bitnumIntr(s0, 12, 4) or
            bitnumIntr(s1, 20, 3) or bitnumIntr(s0, 20, 2) or bitnumIntr(s1, 28, 1) or bitnumIntr(s0, 28, 0)).toByte()
        data[7] = (bitnumIntr(s1, 3, 7) or bitnumIntr(s0, 3, 6) or bitnumIntr(s1, 11, 5) or bitnumIntr(s0, 11, 4) or
            bitnumIntr(s1, 19, 3) or bitnumIntr(s0, 19, 2) or bitnumIntr(s1, 27, 1) or bitnumIntr(s0, 27, 0)).toByte()
        data[6] = (bitnumIntr(s1, 2, 7) or bitnumIntr(s0, 2, 6) or bitnumIntr(s1, 10, 5) or bitnumIntr(s0, 10, 4) or
            bitnumIntr(s1, 18, 3) or bitnumIntr(s0, 18, 2) or bitnumIntr(s1, 26, 1) or bitnumIntr(s0, 26, 0)).toByte()
        data[5] = (bitnumIntr(s1, 1, 7) or bitnumIntr(s0, 1, 6) or bitnumIntr(s1, 9, 5) or bitnumIntr(s0, 9, 4) or
            bitnumIntr(s1, 17, 3) or bitnumIntr(s0, 17, 2) or bitnumIntr(s1, 25, 1) or bitnumIntr(s0, 25, 0)).toByte()
        data[4] = (bitnumIntr(s1, 0, 7) or bitnumIntr(s0, 0, 6) or bitnumIntr(s1, 8, 5) or bitnumIntr(s0, 8, 4) or
            bitnumIntr(s1, 16, 3) or bitnumIntr(s0, 16, 2) or bitnumIntr(s1, 24, 1) or bitnumIntr(s0, 24, 0)).toByte()
        return data
    }

    private fun desF(state: UInt, key: IntArray): UInt {
        val t1 = bitnumIntl(state, 31, 0) or ((state and 0xf0000000u) shr 1) or
            bitnumIntl(state, 4, 5) or bitnumIntl(state, 3, 6) or ((state and 0x0f000000u) shr 3) or
            bitnumIntl(state, 8, 11) or bitnumIntl(state, 7, 12) or ((state and 0x00f00000u) shr 5) or
            bitnumIntl(state, 12, 17) or bitnumIntl(state, 11, 18) or ((state and 0x000f0000u) shr 7) or
            bitnumIntl(state, 16, 23)

        val t2 = bitnumIntl(state, 15, 0) or ((state and 0x0000f000u) shl 15) or
            bitnumIntl(state, 20, 5) or bitnumIntl(state, 19, 6) or ((state and 0x00000f00u) shl 13) or
            bitnumIntl(state, 24, 11) or bitnumIntl(state, 23, 12) or ((state and 0x000000f0u) shl 11) or
            bitnumIntl(state, 28, 17) or bitnumIntl(state, 27, 18) or ((state and 0x0000000fu) shl 9) or
            bitnumIntl(state, 0, 23)

        val l0 = (((t1 shr 24) and 0xffu).toInt() xor key[0])
        val l1 = (((t1 shr 16) and 0xffu).toInt() xor key[1])
        val l2 = (((t1 shr 8) and 0xffu).toInt() xor key[2])
        val l3 = (((t2 shr 24) and 0xffu).toInt() xor key[3])
        val l4 = (((t2 shr 16) and 0xffu).toInt() xor key[4])
        val l5 = (((t2 shr 8) and 0xffu).toInt() xor key[5])

        val s = (SBOX[0][sboxBit(l0 ushr 2)].toUInt() shl 28) or
            (SBOX[1][sboxBit(((l0 and 0x03) shl 4) or (l1 ushr 4))].toUInt() shl 24) or
            (SBOX[2][sboxBit(((l1 and 0x0f) shl 2) or (l2 ushr 6))].toUInt() shl 20) or
            (SBOX[3][sboxBit(l2 and 0x3f)].toUInt() shl 16) or
            (SBOX[4][sboxBit(l3 ushr 2)].toUInt() shl 12) or
            (SBOX[5][sboxBit(((l3 and 0x03) shl 4) or (l4 ushr 4))].toUInt() shl 8) or
            (SBOX[6][sboxBit(((l4 and 0x0f) shl 2) or (l5 ushr 6))].toUInt() shl 4) or
            SBOX[7][sboxBit(l5 and 0x3f)].toUInt()

        return bitnumIntl(s, 15, 0) or bitnumIntl(s, 6, 1) or bitnumIntl(s, 19, 2) or
            bitnumIntl(s, 20, 3) or bitnumIntl(s, 28, 4) or bitnumIntl(s, 11, 5) or
            bitnumIntl(s, 27, 6) or bitnumIntl(s, 16, 7) or bitnumIntl(s, 0, 8) or
            bitnumIntl(s, 14, 9) or bitnumIntl(s, 22, 10) or bitnumIntl(s, 25, 11) or
            bitnumIntl(s, 4, 12) or bitnumIntl(s, 17, 13) or bitnumIntl(s, 30, 14) or
            bitnumIntl(s, 9, 15) or bitnumIntl(s, 1, 16) or bitnumIntl(s, 7, 17) or
            bitnumIntl(s, 23, 18) or bitnumIntl(s, 13, 19) or bitnumIntl(s, 31, 20) or
            bitnumIntl(s, 26, 21) or bitnumIntl(s, 2, 22) or bitnumIntl(s, 8, 23) or
            bitnumIntl(s, 18, 24) or bitnumIntl(s, 12, 25) or bitnumIntl(s, 29, 26) or
            bitnumIntl(s, 5, 27) or bitnumIntl(s, 21, 28) or bitnumIntl(s, 10, 29) or
            bitnumIntl(s, 3, 30) or bitnumIntl(s, 24, 31)
    }

    private fun desCrypt(input: ByteArray, off: Int, key: Array<IntArray>): ByteArray {
        var (s0, s1) = initialPermutation(input, off)
        for (i in 0 until 15) {
            val t = s1
            s1 = desF(s1, key[i]) xor s0
            s0 = t
        }
        s0 = s0 xor desF(s1, key[15])
        return inversePermutation(s0, s1)
    }

    private fun keySchedule(key: ByteArray, keyOff: Int, decrypt: Boolean): Array<IntArray> {
        var c = 0u
        var d = 0u
        KEY_PERM_C.forEachIndexed { i, perm -> c = c or bitnum(key, keyOff, perm, 31 - i) }
        KEY_PERM_D.forEachIndexed { i, perm -> d = d or bitnum(key, keyOff, perm, 31 - i) }

        val schedule = Array(16) { IntArray(6) }
        KEY_RND_SHIFT.forEachIndexed { i, shift ->
            c = ((c shl shift) or (c shr (28 - shift))) and 0xfffffff0u
            d = ((d shl shift) or (d shr (28 - shift))) and 0xfffffff0u
            val togen = if (decrypt) 15 - i else i
            for (j in 0 until 24) {
                schedule[togen][j / 8] = schedule[togen][j / 8] or bitnumIntr(c, KEY_COMPRESSION[j], 7 - (j % 8))
            }
            for (j in 24 until 48) {
                schedule[togen][j / 8] = schedule[togen][j / 8] or bitnumIntr(d, KEY_COMPRESSION[j] - 27, 7 - (j % 8))
            }
        }
        return schedule
    }

    private val DECRYPT_SCHEDULE: Array<Array<IntArray>> by lazy {
        arrayOf(
            keySchedule(QRC_KEY, 16, decrypt = true),
            keySchedule(QRC_KEY, 8, decrypt = false),
            keySchedule(QRC_KEY, 0, decrypt = true)
        )
    }

    fun decrypt(hexInput: String, maxBytes: Int = 2 * 1024 * 1024): String? {
        if (hexInput.length > maxBytes) return null
        val hex = hexInput.filter { !it.isWhitespace() }
        if (hex.isEmpty() || hex.length % 16 != 0) return null
        val encrypted = ByteArray(hex.length / 2) { i ->
            val hi = hex[i * 2].digitToIntOrNull(16) ?: return null
            val lo = hex[i * 2 + 1].digitToIntOrNull(16) ?: return null
            ((hi shl 4) or lo).toByte()
        }
        val compressed = ByteArray(encrypted.size)
        for (off in encrypted.indices step 8) {
            val b1 = desCrypt(encrypted, off, DECRYPT_SCHEDULE[0])
            val b2 = desCrypt(b1, 0, DECRYPT_SCHEDULE[1])
            val b3 = desCrypt(b2, 0, DECRYPT_SCHEDULE[2])
            System.arraycopy(b3, 0, compressed, off, 8)
        }
        val inflater = Inflater()
        return try {
            inflater.setInput(compressed)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!inflater.finished()) {
                if (inflater.needsDictionary()) return null
                val count = inflater.inflate(buf)
                if (count == 0 && inflater.needsInput()) break
                if (out.size() + count > maxBytes) return null
                if (count > 0) out.write(buf, 0, count)
            }
            out.toString(Charsets.UTF_8.name())
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }
}
