package com.example.source

data class LoginCredential(
    val username: String = "",
    val password: String = "",
    val cookie: String? = null,
    val extraData: Map<String, String> = emptyMap()
) {
    companion object {
        const val EXTRA_CAPTCHA_ID = "captcha_id"
        const val EXTRA_CAPTCHA_ANSWER = "captcha_answer"
    }
}

data class LoginCaptchaChallenge(
    val id: String,
    val imageBytes: ByteArray,
    val hint: String = "看不清？点图片换一张",
    val maxLength: Int = 6,
    val uppercase: Boolean = true,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LoginCaptchaChallenge) return false
        return id == other.id && imageBytes.contentEquals(other.imageBytes) &&
            hint == other.hint && maxLength == other.maxLength && uppercase == other.uppercase
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + imageBytes.contentHashCode()
        result = 31 * result + hint.hashCode()
        result = 31 * result + maxLength
        result = 31 * result + uppercase.hashCode()
        return result
    }
}
