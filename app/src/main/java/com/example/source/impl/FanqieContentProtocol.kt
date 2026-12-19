package com.example.source.impl

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Fanqie Android-client request signing and DH content envelope.
 *
 * Ported from the public MIT-licensed protocol notes in FQWeb (appchannel.py) and the
 * Fanqie web reader userscript. All routines are pure JVM so they can be exercised by
 * plain unit tests without Android dependencies.
 */
internal object FanqieContentProtocol {
    private const val DH_P_HEX =
        "2410312426921032588552076022197566074856950548502459942654116941958108831682612228890093858261341614673227141477904012196503648957050582631942730706805009223062734745341073406696246014589361659774041027169249453200378729434170325843778659198143763193776859869524088940195577346119843545301547043747207749969763750084308926339295559968882457872412993810129130294592999947926365264059284647209730384947211681434464714438488520940127459844288859336526896320919633919"
    private val DH_P = BigInteger(DH_P_HEX)
    private val DH_Q = DH_P.subtract(BigInteger.ONE).shiftRight(1)
    private val DH_REQ_KEY = base64Decode("rCXGfd2POMGzeiNIgo4iLg==")
    internal const val LC_ID = 1611921764L
    internal const val AID_NEWS = 13L
    private val ARGUS_SIGN_KEY = hex("fc78e0a9657a0c748ce51559903ccf03510e51d3cff232d71343e88a321c5304")
    private val ARGUS_AES_KEY = hex("d31e3718288a1027baab59f146a09a9c")
    private val ARGUS_AES_IV = hex("ea180a0336ed352fcd24e4d50018ae54")
    private val ARGUS_MAGIC8 = hex("f2f7fcfff2f7fcff")
    private val ARGUS_TAIL9 = hex("eafb2cfe8568519154")
    private val ARGUS_AES_KEY_WORDS = LongArray(4) { i -> readU64LE(ARGUS_SIGN_KEY, i * 8) }
    private const val SIMON_Z = 0x3DC94C3A046D678BL
    private val random = SecureRandom()

    // ------------------------------------------------------------------ encoding

    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    internal fun base64Encode(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var i = 0
        while (i + 2 < bytes.size) {
            val n = ((bytes[i].toInt() and 0xFF) shl 16) or ((bytes[i + 1].toInt() and 0xFF) shl 8) or
                (bytes[i + 2].toInt() and 0xFF)
            out.append(B64_ALPHABET[(n ushr 18) and 63]).append(B64_ALPHABET[(n ushr 12) and 63])
                .append(B64_ALPHABET[(n ushr 6) and 63]).append(B64_ALPHABET[n and 63])
            i += 3
        }
        val rest = bytes.size - i
        if (rest == 1) {
            val n = (bytes[i].toInt() and 0xFF) shl 16
            out.append(B64_ALPHABET[(n ushr 18) and 63]).append(B64_ALPHABET[(n ushr 12) and 63]).append("==")
        } else if (rest == 2) {
            val n = ((bytes[i].toInt() and 0xFF) shl 16) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
            out.append(B64_ALPHABET[(n ushr 18) and 63]).append(B64_ALPHABET[(n ushr 12) and 63])
                .append(B64_ALPHABET[(n ushr 6) and 63]).append('=')
        }
        return out.toString()
    }

    internal fun base64Decode(text: String): ByteArray {
        val clean = StringBuilder(text.length)
        for (ch in text) if ((ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '+' || ch == '/') clean.append(ch)
        val out = ByteArrayOutputStream(clean.length * 3 / 4)
        var acc = 0
        var bits = 0
        for (ch in clean) {
            acc = (acc shl 6) or B64_ALPHABET.indexOf(ch)
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((acc ushr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    internal fun hex(text: String): ByteArray {
        require(text.length % 2 == 0) { "Invalid hex length" }
        val out = ByteArray(text.length / 2)
        for (i in out.indices) out[i] = text.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        return out
    }

    internal fun bytesToHex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 15])
        }
        return out.toString()
    }

    private fun md5Hex(bytes: ByteArray): String =
        bytesToHex(MessageDigest.getInstance("MD5").digest(bytes))

    private fun sha512(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").digest(bytes)

    // ------------------------------------------------------------------ AES

    private fun aesCipher(mode: Int, key: ByteArray, iv: ByteArray): Cipher =
        Cipher.getInstance("AES/CBC/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }

    internal fun aesCbcEncrypt(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        aesCipher(Cipher.ENCRYPT_MODE, key, iv).doFinal(data)

    internal fun aesCbcDecrypt(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        aesCipher(Cipher.DECRYPT_MODE, key, iv).doFinal(data)

    internal fun pkcs7Align(data: ByteArray, block: Int = 16): ByteArray {
        val pad = block - (data.size % block)
        val out = ByteArray(data.size + pad)
        System.arraycopy(data, 0, out, 0, data.size)
        for (i in data.size until out.size) out[i] = pad.toByte()
        return out
    }

    internal fun pkcs7Unpad(data: ByteArray, block: Int = 16): ByteArray {
        if (data.isEmpty()) return data
        val pad = data[data.size - 1].toInt() and 0xFF
        require(pad in 1..block && pad <= data.size) { "Invalid PKCS7 padding" }
        for (i in data.size - pad until data.size) {
            require((data[i].toInt() and 0xFF) == pad) { "Inconsistent PKCS7 padding" }
        }
        return data.copyOfRange(0, data.size - pad)
    }

    // ------------------------------------------------------------------ SM3

    private val SM3_IV = intArrayOf(
        0x7380166f, 0x4914b2b9, 0x172442d7, 0xda8a0600.toInt(),
        0xa96f30bc.toInt(), 0x163138aa, 0xe38dee4d.toInt(), 0xb0fb0e4e.toInt(),
    )

    private fun rotl32(v: Int, s: Int): Int {
        val n = s and 31
        return if (n == 0) v else (v shl n) or (v ushr (32 - n))
    }

    private fun sm3P0(x: Int): Int = x xor rotl32(x, 9) xor rotl32(x, 17)
    private fun sm3P1(x: Int): Int = x xor rotl32(x, 15) xor rotl32(x, 23)

    internal fun sm3(message: ByteArray): ByteArray {
        val padLen = ((message.size + 8) / 64 + 1) * 64
        val padded = ByteArray(padLen)
        System.arraycopy(message, 0, padded, 0, message.size)
        padded[message.size] = 0x80.toByte()
        val bitLen = message.size.toLong() * 8
        for (i in 0 until 8) padded[padLen - 8 + i] = (bitLen ushr ((7 - i) * 8)).toByte()
        val v = SM3_IV.copyOf()
        val w = IntArray(68)
        val w1 = IntArray(64)
        var offset = 0
        while (offset < padLen) {
            for (i in 0 until 16) {
                val p = offset + i * 4
                w[i] = ((padded[p].toInt() and 0xFF) shl 24) or ((padded[p + 1].toInt() and 0xFF) shl 16) or
                    ((padded[p + 2].toInt() and 0xFF) shl 8) or (padded[p + 3].toInt() and 0xFF)
            }
            for (j in 16 until 68) {
                w[j] = sm3P1(w[j - 16] xor w[j - 9] xor rotl32(w[j - 3], 15)) xor rotl32(w[j - 13], 7) xor w[j - 6]
            }
            for (j in 0 until 64) w1[j] = w[j] xor w[j + 4]
            var a = v[0]
            var b = v[1]
            var c = v[2]
            var d = v[3]
            var e = v[4]
            var f = v[5]
            var g = v[6]
            var h = v[7]
            for (j in 0 until 64) {
                val tj = if (j < 16) 0x79cc4519 else 0x7a879d8a
                val ss1 = rotl32(rotl32(a, 12) + e + rotl32(tj, j), 7)
                val ss2 = ss1 xor rotl32(a, 12)
                val ff = if (j < 16) a xor b xor c else (a and b) or (a and c) or (b and c)
                val gg = if (j < 16) e xor f xor g else (e and f) or (e.inv() and g)
                val tt1 = ff + d + ss2 + w1[j]
                val tt2 = gg + h + ss1 + w[j]
                d = c
                c = rotl32(b, 9)
                b = a
                a = tt1
                h = g
                g = rotl32(f, 19)
                f = e
                e = sm3P0(tt2)
            }
            v[0] = v[0] xor a
            v[1] = v[1] xor b
            v[2] = v[2] xor c
            v[3] = v[3] xor d
            v[4] = v[4] xor e
            v[5] = v[5] xor f
            v[6] = v[6] xor g
            v[7] = v[7] xor h
            offset += 64
        }
        val out = ByteArray(32)
        for (i in 0 until 8) {
            out[i * 4] = (v[i] ushr 24).toByte()
            out[i * 4 + 1] = (v[i] ushr 16).toByte()
            out[i * 4 + 2] = (v[i] ushr 8).toByte()
            out[i * 4 + 3] = v[i].toByte()
        }
        return out
    }

    private fun sm3Prefix6(message: ByteArray): ByteArray = sm3(message).copyOfRange(0, 6)

    // ------------------------------------------------------------------ Simon

    private fun readU64LE(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) value = value or ((bytes[offset + i].toLong() and 0xFF) shl (i * 8))
        return value
    }

    private fun writeU64LE(bytes: ByteArray, offset: Int, value: Long) {
        for (i in 0 until 8) bytes[offset + i] = (value ushr (i * 8)).toByte()
    }

    private fun simonEncrypt(pt0: Long, pt1: Long, keyWords: LongArray): LongArray {
        val key = LongArray(72)
        System.arraycopy(keyWords, 0, key, 0, 4)
        for (i in 4 until 72) {
            var tmp = java.lang.Long.rotateRight(key[i - 1], 3)
            tmp = tmp xor key[i - 3]
            tmp = tmp xor java.lang.Long.rotateRight(tmp, 1)
            val notVal = key[i - 4].inv()
            val bitVal = (SIMON_Z ushr ((i - 4) % 62)) and 1L
            key[i] = notVal xor tmp xor bitVal xor 3L
        }
        var xi = pt0
        var xi1 = pt1
        for (i in 0 until 72) {
            val tmp = xi1
            val f = java.lang.Long.rotateLeft(xi1, 1) and java.lang.Long.rotateLeft(xi1, 8)
            xi1 = xi xor f xor java.lang.Long.rotateLeft(xi1, 2) xor key[i]
            xi = tmp
        }
        return longArrayOf(xi, xi1)
    }

    // ------------------------------------------------------------------ protobuf

    private class Proto {
        private sealed class Field {
            data class Varint(val index: Int, val value: Long) : Field()
            data class Blob(val index: Int, val data: ByteArray) : Field()
        }

        private val fields = mutableListOf<Field>()

        fun varint(index: Int, value: Long): Proto {
            fields += Field.Varint(index, value and 0xFFFFFFFFL)
            return this
        }

        fun blob(index: Int, data: ByteArray): Proto {
            fields += Field.Blob(index, data)
            return this
        }

        fun utf8(index: Int, text: String): Proto = blob(index, text.toByteArray(Charsets.UTF_8))

        fun msg(index: Int, nested: Proto): Proto = blob(index, nested.buf())

        fun buf(): ByteArray {
            val out = ByteArrayOutputStream()
            for (field in fields) when (field) {
                is Field.Varint -> {
                    writeVarint(out, ((field.index shl 3) or 0).toLong())
                    writeVarint(out, field.value)
                }
                is Field.Blob -> {
                    writeVarint(out, ((field.index shl 3) or 2).toLong())
                    writeVarint(out, field.data.size.toLong())
                    out.write(field.data)
                }
            }
            return out.toByteArray()
        }

        private fun writeVarint(out: ByteArrayOutputStream, raw: Long) {
            var v = raw and 0xFFFFFFFFL
            while (v >= 128L) {
                out.write(((v and 127L) or 128L).toInt())
                v = v ushr 7
            }
            out.write((v and 127L).toInt())
        }
    }

    // ------------------------------------------------------------------ x-argus

    internal fun argusSign(
        query: String,
        timestamp: Long,
        aid: Long,
        licenseId: Long,
        deviceId: String,
        installId: String,
        randField: Int = random.nextInt(),
    ): String {
        val bean = Proto()
        bean.varint(1, 1077940818L)
        bean.varint(2, 2)
        bean.varint(3, randField.toLong())
        bean.utf8(4, aid.toString())
        bean.utf8(5, deviceId)
        bean.utf8(6, licenseId.toString())
        bean.utf8(7, queryParam(query, "version_name").orEmpty())
        bean.utf8(8, "v04.04.05-ov-android")
        bean.varint(9, 134744640L)
        bean.blob(10, ByteArray(8))
        bean.varint(11, 0)
        bean.varint(12, timestamp shl 1)
        bean.blob(13, sm3Prefix6(ByteArray(16)))
        bean.blob(14, if (query.isNotEmpty()) sm3Prefix6(query.toByteArray(Charsets.UTF_8)) else sm3Prefix6(ByteArray(16)))
        val sub15 = Proto().varint(1, 1).varint(2, 1).varint(3, 1).varint(7, 0xC792ECCCL)
        bean.msg(15, sub15)
        bean.utf8(16, installId)
        bean.utf8(20, "none")
        bean.varint(21, 738)
        val sub23 = Proto().utf8(1, "NX551J").varint(2, 8196).varint(4, 0x80E0D800L)
        bean.msg(23, sub23)
        bean.varint(25, 2)
        return argusEncrypt551(bean.buf())
    }

    private fun argusEncrypt551(protobuf: ByteArray): String {
        val padded = pkcs7Align(protobuf)
        val enc = ByteArray(padded.size)
        for (i in 0 until padded.size / 16) {
            val off = i * 16
            val ct = simonEncrypt(readU64LE(padded, off), readU64LE(padded, off + 8), ARGUS_AES_KEY_WORDS)
            writeU64LE(enc, off, ct[0])
            writeU64LE(enc, off + 8, ct[1])
        }
        val un = ARGUS_MAGIC8 + enc + ARGUS_TAIL9
        val buf = ByteArray(un.size)
        System.arraycopy(ARGUS_MAGIC8, 0, buf, 0, 8)
        for (i in 8 until un.size) buf[i] = (un[i].toInt() xor ARGUS_MAGIC8[i % 8].toInt()).toByte()
        buf.reverse()
        val aligned = pkcs7Align(buf + byteArrayOf(0x61, 0x6F))
        val cipher = aesCbcEncrypt(aligned, ARGUS_AES_KEY, ARGUS_AES_IV)
        return base64Encode(byteArrayOf(0xF2.toByte(), 0x81.toByte()) + cipher)
    }

    private fun queryParam(query: String, name: String): String? {
        if (query.isEmpty()) return null
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq < 0) continue
            val key = java.net.URLDecoder.decode(part.substring(0, eq).replace("+", " "), "UTF-8")
            if (key != name) continue
            return java.net.URLDecoder.decode(part.substring(eq + 1).replace("+", " "), "UTF-8")
        }
        return null
    }

    // ------------------------------------------------------------------ x-ladon

    private fun ladonExpandTable(md5Hex: String): ByteArray {
        val ht = ByteArray(288)
        val raw = md5Hex.toByteArray(Charsets.US_ASCII)
        System.arraycopy(raw, 0, ht, 0, minOf(32, raw.size))
        var b0 = readU64LE(ht, 0)
        var b8 = readU64LE(ht, 8)
        val temp = mutableListOf(readU64LE(ht, 16), readU64LE(ht, 24))
        for (i in 0 until 34) {
            val x9 = b0
            var x8 = java.lang.Long.rotateRight(b8, 8)
            x8 += x9
            x8 = x8 xor i.toLong()
            temp += x8
            x8 = x8 xor java.lang.Long.rotateLeft(x9, 3)
            writeU64LE(ht, (i + 1) * 8, x8)
            b0 = x8
            b8 = temp.removeAt(0)
        }
        return ht
    }

    private fun ladonEncryptBlock(ht: ByteArray, block: ByteArray): ByteArray {
        var d0 = readU64LE(block, 0)
        var d1 = readU64LE(block, 8)
        for (i in 0 until 34) {
            val h = readU64LE(ht, i * 8)
            d1 = h xor (d0 + java.lang.Long.rotateRight(d1, 8))
            d0 = d1 xor java.lang.Long.rotateLeft(d0, 3)
        }
        val out = ByteArray(16)
        writeU64LE(out, 0, d0)
        writeU64LE(out, 8, d1)
        return out
    }

    internal fun ladonEncrypt(timestamp: Long, lcId: Long, aid: Long, random4: ByteArray = randomBytes(4)): String {
        val data = "$timestamp-$lcId-$aid".toByteArray(Charsets.UTF_8)
        val keygen = random4 + aid.toString().toByteArray(Charsets.UTF_8)
        val ht = ladonExpandTable(md5Hex(keygen))
        val pad = 16 - (data.size % 16)
        val buf = ByteArray(data.size + pad)
        System.arraycopy(data, 0, buf, 0, data.size)
        for (i in data.size until buf.size) buf[i] = pad.toByte()
        val out = ByteArray(buf.size)
        for (i in 0 until buf.size / 16) {
            val block = ladonEncryptBlock(ht, buf.copyOfRange(i * 16, i * 16 + 16))
            System.arraycopy(block, 0, out, i * 16, 16)
        }
        return base64Encode(random4 + out)
    }

    // ------------------------------------------------------------------ DH envelope

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also { random.nextBytes(it) }

    private fun unsignedBigEndian(value: BigInteger): ByteArray {
        require(value.signum() >= 0) { "Negative BigInteger" }
        if (value.signum() == 0) return ByteArray(0)
        val bytes = value.toByteArray()
        var start = 0
        while (start < bytes.size - 1 && bytes[start].toInt() == 0) start++
        return if (start == 0) bytes else bytes.copyOfRange(start, bytes.size)
    }

    internal class GeneratedY(val header: String, val privateKey: ByteArray)

    internal fun generateY(privateKey: ByteArray = randomBytes(32), iv: ByteArray = randomBytes(16)): GeneratedY {
        val pub = BigInteger.ONE.shiftLeft(1).modPow(BigInteger(1, privateKey), DH_P)
        val ct = aesCbcEncrypt(pkcs7Align(pub.toByteArray()), DH_REQ_KEY, iv)
        return GeneratedY(base64Encode(iv + ct), privateKey)
    }

    internal fun decryptDh(serverYBase64: String, contentBase64: String, privateKey: ByteArray): ByteArray {
        val serverY = base64Decode(serverYBase64)
        if (serverY.isEmpty()) throw IllegalStateException("番茄正文缺少 DH 公钥")
        val b = BigInteger(1, serverY)
        if (b < BigInteger.valueOf(2) || b > DH_P.subtract(BigInteger.valueOf(2)) || b.modPow(DH_Q, DH_P) != BigInteger.ONE) {
            throw IllegalStateException("番茄正文 DH 公钥无效")
        }
        val shared = b.modPow(BigInteger(1, privateKey), DH_P)
        if (shared.signum() == 0) throw IllegalStateException("番茄正文 DH 共享密钥为空")
        val sharedBytes = unsignedBigEndian(shared)
        if (sharedBytes.size < 32) throw IllegalStateException("番茄正文 DH 共享密钥过短")
        val key = sharedBytes.copyOfRange(0, 32)
        val raw = base64Decode(contentBase64)
        if (raw.size < 32) throw IllegalStateException("番茄正文密文过短")
        val iv = raw.copyOfRange(0, 16)
        val ct = raw.copyOfRange(16, raw.size)
        if (ct.size % 16 != 0) throw IllegalStateException("番茄正文密文未按块对齐")
        val plain = pkcs7Unpad(aesCbcDecrypt(ct, key, iv))
        return if (plain.size >= 2 && plain[0] == 0x1f.toByte() && plain[1] == 0x8b.toByte()) gunzip(plain) else plain
    }

    private fun gunzip(data: ByteArray): ByteArray =
        GZIPInputStream(ByteArrayInputStream(data)).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
}
