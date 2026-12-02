package com.example.genbrush.data.provider.sub2api

import com.example.genbrush.data.provider.ImageEditRequest
import com.example.genbrush.data.provider.ImageProvider
import com.example.genbrush.data.provider.ProviderCredentials
import com.example.genbrush.data.provider.ProviderImage
import com.example.genbrush.data.provider.SizeOption
import com.example.genbrush.data.provider.TextToImageRequest
import okio.ByteString.Companion.decodeBase64

/**
 * Sub2API / OpenAI 兼容中转站的提供商实现。
 * 文生图走 JSON 的 /images/generations，图生图走 multipart 的 /images/edits；
 * 响应优先取 b64_json（GPT Image 默认），其次取 url（部分中转站的变体）。
 * OpenAI Images API 无负面提示词参数，negativePrompt 不发送。
 */
class Sub2ApiProvider(private val api: Sub2ApiApi) : ImageProvider {

    override val definition = Sub2ApiDefinition.definition

    override suspend fun generateTextToImage(
        credentials: ProviderCredentials,
        request: TextToImageRequest
    ): Result<ProviderImage> {
        val apiRequest = GenerationRequest(
            model = request.model,
            prompt = request.prompt,
            size = Sub2ApiDefinition.apiSize(request.size)
        )
        return api.generateImage(credentials.apiKey, credentials.baseUrl, apiRequest)
            .map { it.toProviderImage() }
    }

    override suspend fun generateImageEdit(
        credentials: ProviderCredentials,
        request: ImageEditRequest
    ): Result<ProviderImage> {
        val apiRequest = ImageEditRequest(
            model = request.model,
            prompt = request.prompt,
            size = Sub2ApiDefinition.apiSize(request.size),
            imageDataUri = request.imageDataUri
        )
        return api.editImage(credentials.apiKey, credentials.baseUrl, apiRequest)
            .map { it.toProviderImage() }
    }

    override fun supportedSizes(model: String?): List<SizeOption> =
        Sub2ApiDefinition.supportedSizes(model)

    override suspend fun fetchModels(credentials: ProviderCredentials): Result<List<String>> =
        api.listModels(credentials.apiKey, credentials.baseUrl).map { ids ->
            ids.filter { Sub2ApiDefinition.isImageModelId(it) }
        }
}

private fun ImageApiResponse.toProviderImage(): ProviderImage {
    val item = data?.firstOrNull()
        ?: throw Exception("未生成图片，提示词可能被内容安全过滤器拦截。")
    item.b64_json?.takeIf { it.isNotBlank() }?.let {
        return ProviderImage.Raw(it.decodeBase64()?.toByteArray() ?: throw Exception("图片数据解码失败"))
    }
    item.url?.takeIf { it.isNotBlank() }?.let { return ProviderImage.Remote(it) }
    throw Exception("响应中未包含图片")
}
