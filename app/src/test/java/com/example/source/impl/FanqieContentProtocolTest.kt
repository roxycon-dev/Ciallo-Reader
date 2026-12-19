package com.example.source.impl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FanqieContentProtocolTest {
    @Test fun sm3MatchesStandardVector() {
        assertEquals(
            "66c7f0f462eeedd9d1f2d46bdc10e4e24167c4875cf2f7a2297da02b8f4ba8e0",
            FanqieContentProtocol.bytesToHex(FanqieContentProtocol.sm3("abc".toByteArray())),
        )
    }

    @Test fun argusSignatureMatchesReferenceVector() {
        val signature = FanqieContentProtocol.argusSign(
            query = "aid=1967&device_id=123",
            timestamp = 1700000000L,
            aid = 1967L,
            licenseId = 1611921764L,
            deviceId = "123",
            installId = "456",
            randField = 12345,
        )
        assertEquals(
            "8oFxg2B71a3Qh2hOVgCoyBC32Nm4F49puensWPYAMP9wJXhhHcrF0qC5MXSienP+dEgpNpyG3fI/Q+t59azP6Jn/" +
                "K3BHL4JfvrdYrHJxFKjedReNCs++WsCaBLFSFpfuAyup7Bdr7AMxT3QpRJSU2GXtBenMw2FyTLs+pvhYwGFnllYr9klhp457t2amoSHnfDkqaGsG43BN9YjIrVsbPXek0HOojHcJxlANXQbY31bQotGhWA3MjyXar1TcFUa7/bQ=",
            signature,
        )
    }

    @Test fun ladonMatchesReferenceVector() {
        val value = FanqieContentProtocol.ladonEncrypt(1700000000L, 1611921764L, 1967L, byteArrayOf(9, 9, 9, 9))
        assertEquals("CQkJCVmbFrO5KfDo+MBlIvnm2EfO9W4K9aNyOEfCdcX06r81", value)
    }

    @Test fun decryptsPlainAndGzippedDhEnvelopes() {
        val serverY = "ixKCBJX1js4+YawcanvWiNhnDHYFl/cnrtn+8UbONParVyXfma21Bj/4l7n3cnHcJ3WxmTO2YHR5u5fG+KqXGIejbOIEy8REV2p1kYXhMJcjBTnCF1gEI+5SRdEiIGifCbtwnwnaTlOPeewWEkWRzmxQT5T7gzbp3iNIfM6gg+UaBt3ON4GuqpY/q9GhKFnbtSm03YjYFtNshVMGp0NGKqwAH6Ltww/8C2R14Mm4zOuK4riPPdj3SwOiy7UudCsP"
        val content = "ZGVmZ2hpamtsbW5vcHFyc3uIhLNtn/4MH8MVaaLwOt4m5HGHkgK08UF8jAUPcQSJAaezI2P9zNpbx9Z40hM4sJj8pYw7iitEpIscZIzme2u9EYgR6ox10mK0yrMuwZdMGm1IcGbuYCHHrlDP5MqRZ+HcxFuwI+jnso4/hB6jyZS0X+TcxesElu3CMoxPPT/SVAF+331dQejiFMW1NU0lycNfy6DcDp3Q3v3ChJsIeCMAzeGSueuTouR3uXCy4eFclFLUKUGhLUbCLkEA9dmlGuozGBSF9XQndqEmyVlErdBbP4bK1TcOGagoN1Yal9ciOOqC8BKyExPH3u6r1NpPaw1EyU2yEvQFyRAkpCgNvGU="
        val html = "<header><div class=\"tt-title\">第一章 测试</div></header><article><p idx=\"0\">齐夏看着众人，缓缓开口：“这不是一场普通的游戏。”</p><p idx=\"1\">第二段正文，包含标点与「引号」。</p></article><footer></footer>"
        val plain = FanqieContentProtocol.decryptDh(serverY, content, FanqieContentProtocol.hex("0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20"))
        assertEquals(html, String(plain, Charsets.UTF_8))
    }

    @Test fun generatedYEncryptsClientPublicKey() {
        val generated = FanqieContentProtocol.generateY(ByteArray(32) { (it + 1).toByte() }, ByteArray(16) { 5 })
        val raw = FanqieContentProtocol.base64Decode(generated.header)
        assertTrue(raw.size > 32)
        val iv = raw.copyOfRange(0, 16)
        val ct = raw.copyOfRange(16, raw.size)
        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/NoPadding")
        val key = FanqieContentProtocol.base64Decode("rCXGfd2POMGzeiNIgo4iLg==")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.IvParameterSpec(iv))
        val decrypted = FanqieContentProtocol.pkcs7Unpad(cipher.doFinal(ct))
        assertTrue(decrypted.isNotEmpty())
        val pub = java.math.BigInteger(1, decrypted)
        assertTrue(pub.bitLength() > 1500)
    }
}
