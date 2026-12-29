package com.example.comments

enum class LoginUa { MOBILE, DESKTOP }

data class LoginEntry(val url: String, val ua: LoginUa)

data class CommentLoginSpec(
    val providerId: String,
    val title: String,
    val entries: List<LoginEntry>,
    val cookieUrls: List<String>,
    val cookieDomain: String,
    val settleHosts: Set<String>,
    val isLoggedIn: (Map<String, String>) -> Boolean,
) {
    fun canSettle(host: String?): Boolean = host != null && !host.startsWith("passport.", ignoreCase = true) &&
        settleHosts.any { domain ->
            host.equals(domain, ignoreCase = true) || host.endsWith(".$domain", ignoreCase = true)
        }

    fun loginCookies(cookieForUrl: (String) -> String?): String? = buildMap {
        for (url in cookieUrls) {
            for ((name, value) in parseCookieMap(cookieForUrl(url))) putIfAbsent(name, value)
        }
    }.takeIf(isLoggedIn)?.toCookieHeader()

    companion object {
        val QIDIAN = CommentLoginSpec(
            "qidian", "起点",
            listOf(
                LoginEntry(
                    "https://passport.yuewen.com/yuewen.html?appid=13&areaid=31&autotime=30&source=m&version=1.0&ticket=1&needRegister=1&unionshow=0&returnurl=https%3A%2F%2Fm.qidian.com",
                    LoginUa.MOBILE,
                ),
                LoginEntry("https://m.qidian.com/user", LoginUa.MOBILE),
                LoginEntry("https://passport.qidian.com/?appid=10&areaid=1&returnurl=https%3A%2F%2Fwww.qidian.com%2F",
                    LoginUa.DESKTOP),
            ),
            listOf("https://m.qidian.com/", "https://www.qidian.com/", "https://qidian.com/",
                "https://passport.yuewen.com/", "https://passport.qidian.com/", "https://yuewen.com/"),
            "qidian.com", setOf("qidian.com"),
        ) { cookies ->
            val guid = cookies["ywguid"]
            !guid.isNullOrBlank() && guid != "0" && guid.all { it in '0'..'9' } &&
                listOf("ywkey", "qidian_token", "e1").any { !cookies[it].isNullOrBlank() }
        }

        val WEREAD = CommentLoginSpec(
            "weread", "微信读书", listOf(LoginEntry("https://weread.qq.com/#login", LoginUa.DESKTOP)),
            listOf("https://weread.qq.com/", "https://i.weread.qq.com/"),
            "weread.qq.com", setOf("weread.qq.com"),
        ) { cookies ->
            !cookies["wr_skey"].isNullOrBlank() && !cookies["wr_vid"].isNullOrBlank() && cookies["wr_vid"] != "0"
        }

        val DOUBAN = CommentLoginSpec(
            "douban", "豆瓣读书",
            listOf(LoginEntry("https://accounts.douban.com/passport/login?redir=https%3A%2F%2Fm.douban.com%2Fmine%2F",
                LoginUa.MOBILE)),
            listOf("https://m.douban.com/", "https://book.douban.com/", "https://www.douban.com/"),
            "douban.com", setOf("douban.com"),
        ) { !it["dbcl2"].isNullOrBlank() }
    }
}

internal enum class CommentLoginTarget(val spec: CommentLoginSpec) {
    WEREAD(CommentLoginSpec.WEREAD), QIDIAN(CommentLoginSpec.QIDIAN), DOUBAN(CommentLoginSpec.DOUBAN);

    val providerId get() = spec.providerId
    val title get() = spec.title

    companion object {
        fun forProvider(providerId: String) = entries.firstOrNull { it.providerId == providerId }
    }
}
