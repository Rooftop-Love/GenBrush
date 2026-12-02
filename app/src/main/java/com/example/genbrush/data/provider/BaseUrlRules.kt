package com.example.genbrush.data.provider

/**
 * 用户填写的基础地址（Base URL）的规范化与校验规则。纯 Kotlin，便于 JVM 单测。
 *
 * 约定：Base URL 指向 OpenAI 兼容接口的根路径（通常以 /v1 结尾），
 * 具体端点（/images/generations、/images/edits、/models）由各 provider 自行追加。
 */
object BaseUrlRules {

    /** 校验未通过的原因；null 表示可用。 */
    enum class Issue {
        /** 不是以 http:// 或 https:// 开头，或主机名为空 */
        INVALID,
        /** 明文 HTTP：network_security_config 默认禁止，需走 HTTPS */
        CLEARTEXT
    }

    /** 用户可能连端点路径一起粘贴，这些后缀在规范化时一并剥掉。 */
    private val ENDPOINT_SUFFIXES = listOf(
        "/images/generations",
        "/images/edits",
        "/images",
        "/models",
        "/responses",
        "/chat/completions"
    )

    private val SCHEME_REGEX = Regex("""^(https?)://(.+)$""", RegexOption.IGNORE_CASE)

    /**
     * 去掉首尾空白、末尾斜杠以及误粘贴的端点路径。
     * "https://host/v1/images/generations/" → "https://host/v1"
     */
    fun normalize(raw: String): String {
        var value = raw.trim()
        while (value.endsWith("/")) value = value.dropLast(1)
        var changed = true
        while (changed) {
            changed = false
            // 逐个字符往前找，允许端点后缀大小写不一致
            for (suffix in ENDPOINT_SUFFIXES) {
                if (value.endsWith(suffix, ignoreCase = true) && value.length > suffix.length) {
                    value = value.dropLast(suffix.length)
                    changed = true
                }
            }
            while (value.endsWith("/")) value = value.dropLast(1)
        }
        return value
    }

    /** 对原始输入先规范化再校验；通过时返回 null。 */
    fun validate(raw: String): Issue? {
        val value = normalize(raw)
        val match = SCHEME_REGEX.matchEntire(value) ?: return Issue.INVALID
        val hostAndPath = match.groupValues[2]
        val host = hostAndPath.substringBefore('/')
        if (host.isBlank()) return Issue.INVALID
        // 端口后不能再跟非法字符；最基本的主机校验交给 OkHttp，这里只拦截明显为空的情况
        if (host.endsWith(':')) return Issue.INVALID
        return if (match.groupValues[1].equals("https", ignoreCase = true)) null else Issue.CLEARTEXT
    }
}
