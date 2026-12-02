package com.example.genbrush.data.provider

/**
 * 提供商无关的生成请求/结果类型。provider 实现负责把它们翻译成自家 API 的形状；
 * 图片落盘与入库由 GenerationRepository 统一处理。
 */
data class TextToImageRequest(
    val prompt: String,
    val negativePrompt: String,
    val model: String,
    val size: String
)

data class ImageEditRequest(
    val prompt: String,
    val negativePrompt: String,
    val model: String,
    val size: String,
    /** 输入图片，data URI 形式（data:image/jpeg;base64,...） */
    val imageDataUri: String
)

/** provider 返回的生成结果：远端 URL 或原始图片字节 */
sealed interface ProviderImage {
    data class Remote(val url: String) : ProviderImage
    data class Raw(val bytes: ByteArray) : ProviderImage {
        override fun equals(other: Any?) = other is Raw && bytes.contentEquals(other.bytes)
        override fun hashCode() = bytes.contentHashCode()
    }
}

/**
 * 图像生成提供商抽象。
 *
 * 新增一个提供商的步骤：
 * 1. 实现本接口（放在 data/provider/<id>/ 下）；
 * 2. 提供对应的 [ProviderDefinition]（预设模型、显示名等元数据）；
 * 3. 在 GenBrushApp 中构造并注册进 [ProviderRegistry]。
 */
interface ImageProvider {
    val definition: ProviderDefinition

    suspend fun generateTextToImage(credentials: ProviderCredentials, request: TextToImageRequest): Result<ProviderImage>

    suspend fun generateImageEdit(credentials: ProviderCredentials, request: ImageEditRequest): Result<ProviderImage>

    /**
     * 该模型系列下可用的尺寸档位（供尺寸选择器渲染）。
     * 未知/自定义模型由各 provider 自行回退到默认档位。
     */
    fun supportedSizes(model: String?): List<SizeOption>

    /**
     * 在线拉取上游模型列表，仅由设置页手动触发。
     * 返回已筛掉非图像模型的 id；不支持该能力的提供商返回空列表。
     * 上层负责把结果合并进持久化清单，不会直接覆盖用户的启用/禁用配置。
     */
    suspend fun fetchModels(credentials: ProviderCredentials): Result<List<String>> =
        Result.success(emptyList())
}

/**
 * 调用提供商 API 所需的凭据与端点信息。
 * [baseUrl] 仅对 [ProviderDefinition.requiresBaseUrl] 为 true 的提供商有意义（自部署网关 / 中转站），
 * 固定端点的提供商忽略该字段。
 */
data class ProviderCredentials(
    val apiKey: String,
    val baseUrl: String = ""
)

/**
 * 提供商 API 返回的结构化异常基类。
 * 上层错误映射（ErrorMapper）仅面向此抽象，不直接耦合具体提供商实现类。
 */
open class ProviderException(
    val code: String,
    override val message: String,
    val isContentSafety: Boolean = false
) : Exception(message)
