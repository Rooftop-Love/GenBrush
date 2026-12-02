package com.example.genbrush.data.provider.sub2api

import com.example.genbrush.data.provider.BaseUrlRules
import com.example.genbrush.data.provider.ProviderDefinition
import com.example.genbrush.data.provider.SizeOption

/**
 * Sub2API 及同类 OpenAI 兼容中转站的静态知识：元数据、预设模型、尺寸档位、端点拼接。
 *
 * 这类网关把 ChatGPT 订阅 / 上游 API 包装成标准 OpenAI Images API：
 * - POST {base}/images/generations（JSON）文生图
 * - POST {base}/images/edits（multipart/form-data）图生图
 * - GET  {base}/models 返回该 Key 所属分组可用的模型
 * Base URL 由用户填写（通常以 /v1 结尾），因此该提供商 requiresBaseUrl = true。
 */
object Sub2ApiDefinition {

    const val ID = "sub2api"

    /**
     * 预置模型。gpt-image-1 已于 2026-10-23 停用，不再列出；
     * 其余 id 均为 OpenAI 官方图像模型，中转站是否可用取决于 Key 所属分组。
     */
    val PRESET_GENERATION_MODELS = listOf(
        "gpt-image-2",
        "gpt-image-1.5",
        "gpt-image-2.5-flare",
        "gpt-image-2.5-sunburst"
    )

    /** GPT Image 系列全部同时支持文生图与图生图 */
    val PRESET_EDIT_MODELS = PRESET_GENERATION_MODELS

    val definition = ProviderDefinition(
        id = ID,
        nameZh = "Sub2API / OpenAI 兼容中转",
        nameEn = "Sub2API / OpenAI-compatible relay",
        defaultModel = "gpt-image-2",
        presetGenerationModels = PRESET_GENERATION_MODELS,
        presetEditModels = PRESET_EDIT_MODELS,
        supportsImageEdit = true,
        apiKeyHintZh = "请输入中转站后台创建的 API Key，并确认其分组已开启「允许生图」。",
        apiKeyHintEn = "Enter an API key created in the relay dashboard; make sure its group allows image generation.",
        supportsModelListing = true,
        requiresBaseUrl = true,
        baseUrlHintZh = "填写中转站的 OpenAI 兼容地址，通常以 /v1 结尾；出于安全限制仅支持 HTTPS。",
        baseUrlHintEn = "OpenAI-compatible endpoint of your relay, usually ending with /v1. HTTPS only."
    )

    /** 从 GET /models 的全量列表里筛出图像模型（网关同时返回文本、语音等模型）。 */
    fun isImageModelId(id: String): Boolean {
        val normalized = id.trim().lowercase()
        return normalized.startsWith("gpt-image") ||
            normalized.startsWith("chatgpt-image") ||
            normalized.startsWith("gpt-4o-image")
    }

    /** GPT Image 全系都支持的标准尺寸 */
    private val STANDARD_SIZES = listOf(
        SizeOption("1024*1024", "1024x1024 (1:1)"),
        SizeOption("1536*1024", "1536x1024 (3:2)"),
        SizeOption("1024*1536", "1024x1536 (2:3)")
    )

    /**
     * gpt-image-2 及之后的模型支持任意 16 的倍数尺寸（比例 1:3 ~ 3:1）。
     * 这里只额外提供几个常用的高分辨率档位，宽高均为 16 的倍数。
     */
    private val EXTENDED_SIZES = STANDARD_SIZES + listOf(
        SizeOption("2048*2048", "2048x2048 (1:1)"),
        SizeOption("2688*1536", "2688x1536 (16:9)"),
        SizeOption("1536*2688", "1536x2688 (9:16)"),
        SizeOption("2368*1728", "2368x1728 (4:3)"),
        SizeOption("1728*2368", "1728x2368 (3:4)")
    )

    /** 根据模型名返回尺寸档位；未知 / 自定义模型回退到标准三档，保证最广泛兼容。 */
    fun supportedSizes(model: String?): List<SizeOption> =
        if (model != null && supportsArbitrarySize(model)) EXTENDED_SIZES else STANDARD_SIZES

    fun supportsArbitrarySize(model: String): Boolean =
        model.startsWith("gpt-image-2") || model.startsWith("chatgpt-image")

    /** 把应用内部的 "宽*高" 转成 API 的 "宽x高"；无法解析时回退 1024x1024。 */
    fun apiSize(size: String?): String {
        val match = SIZE_REGEX.find(size.orEmpty()) ?: return DEFAULT_API_SIZE
        val width = match.groupValues[1].toIntOrNull() ?: return DEFAULT_API_SIZE
        val height = match.groupValues[2].toIntOrNull() ?: return DEFAULT_API_SIZE
        return "${width}x$height"
    }

    /** 在规范化后的 Base URL 后拼接端点路径。 */
    fun endpoint(baseUrl: String, path: String): String =
        BaseUrlRules.normalize(baseUrl).trimEnd('/') + path

    private val SIZE_REGEX = Regex("""(\d+)\s*[*xX×]\s*(\d+)""")
    const val DEFAULT_API_SIZE = "1024x1024"
}
