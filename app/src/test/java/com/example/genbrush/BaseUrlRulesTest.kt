package com.example.genbrush

import com.example.genbrush.data.provider.BaseUrlRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 覆盖 Base URL 的规范化（剥掉误粘贴的端点路径）与校验（仅 HTTPS）。 */
class BaseUrlRulesTest {

    @Test
    fun `去掉首尾空白与末尾斜杠`() {
        assertEquals("https://host.example.com/v1", BaseUrlRules.normalize("  https://host.example.com/v1/  "))
        assertEquals("https://host.example.com/v1", BaseUrlRules.normalize("https://host.example.com/v1///"))
        assertEquals("", BaseUrlRules.normalize("   "))
    }

    @Test
    fun `剥掉用户误粘贴的端点路径`() {
        assertEquals("https://h.com/v1", BaseUrlRules.normalize("https://h.com/v1/images/generations"))
        assertEquals("https://h.com/v1", BaseUrlRules.normalize("https://h.com/v1/images/edits/"))
        assertEquals("https://h.com/v1", BaseUrlRules.normalize("https://h.com/v1/models"))
        assertEquals("https://h.com/V1", BaseUrlRules.normalize("https://h.com/V1/Images/Generations"))
        // 不带 /v1 的根地址保持原样，由用户自己决定是否追加
        assertEquals("https://h.com", BaseUrlRules.normalize("https://h.com/"))
    }

    @Test
    fun `仅 HTTPS 地址通过校验`() {
        assertNull(BaseUrlRules.validate("https://h.com/v1"))
        assertNull(BaseUrlRules.validate("https://10.0.0.1:8443/v1/"))
        assertEquals(BaseUrlRules.Issue.CLEARTEXT, BaseUrlRules.validate("http://10.0.0.1:8080/v1"))
        assertEquals(BaseUrlRules.Issue.CLEARTEXT, BaseUrlRules.validate("HTTP://h.com/v1"))
    }

    @Test
    fun `格式不正确的地址被拒绝`() {
        assertEquals(BaseUrlRules.Issue.INVALID, BaseUrlRules.validate(""))
        assertEquals(BaseUrlRules.Issue.INVALID, BaseUrlRules.validate("h.com/v1"))
        assertEquals(BaseUrlRules.Issue.INVALID, BaseUrlRules.validate("ftp://h.com/v1"))
        assertEquals(BaseUrlRules.Issue.INVALID, BaseUrlRules.validate("https://"))
        assertEquals(BaseUrlRules.Issue.INVALID, BaseUrlRules.validate("https://host:/v1"))
    }
}
