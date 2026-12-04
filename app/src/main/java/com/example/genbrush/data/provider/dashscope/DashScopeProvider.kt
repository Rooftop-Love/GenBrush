package com.example.genbrush.data.provider.dashscope

import com.example.genbrush.data.provider.AsyncImageProvider
import com.example.genbrush.data.provider.ImageEditRequest
import com.example.genbrush.data.provider.ImageProvider
import com.example.genbrush.data.provider.ProviderCredentials
import com.example.genbrush.data.provider.ProviderImage
import com.example.genbrush.data.provider.RemoteTaskResult
import com.example.genbrush.data.provider.RemoteTaskStatus
import com.example.genbrush.data.provider.RemoteTaskSubmission
import com.example.genbrush.data.provider.SizeOption
import com.example.genbrush.data.provider.TextToImageRequest

/**
 * 阿里云百炼（DashScope）提供商实现。
 * qwen-image 系列走同步多模态接口，wan 系列走异步任务提交 + 轮询。
 */
class DashScopeProvider(private val api: DashScopeApi) : ImageProvider, AsyncImageProvider {

    override val definition = DashScopeDefinition.definition

    override fun supportsAsyncTextToImage(request: TextToImageRequest): Boolean =
        DashScopeDefinition.isWanModel(request.model)

    override fun supportsAsyncImageEdit(request: ImageEditRequest): Boolean =
        DashScopeDefinition.isWanModel(request.model)

    override suspend fun generateTextToImage(
        credentials: ProviderCredentials,
        request: TextToImageRequest
    ): Result<ProviderImage> {
        return if (DashScopeDefinition.isWanModel(request.model)) {
            generateAsync(credentials.apiKey, request)
        } else {
            generateSync(credentials.apiKey, prompt = request.prompt, negativePrompt = request.negativePrompt, model = request.model, size = request.size)
        }
    }

    override suspend fun generateImageEdit(
        credentials: ProviderCredentials,
        request: ImageEditRequest
    ): Result<ProviderImage> {
        // wan 系列的编辑走异步任务接口；其余走同步接口（与文生图同端点，携带输入图片）
        return if (DashScopeDefinition.isWanModel(request.model)) {
            generateEditAsync(credentials.apiKey, request)
        } else {
            generateSync(credentials.apiKey, prompt = request.prompt, negativePrompt = null, model = request.model, size = request.size, inputImage = request.imageDataUri)
        }
    }

    override fun supportedSizes(model: String?): List<SizeOption> =
        DashScopeDefinition.supportedSizes(model)

    override suspend fun fetchModels(credentials: ProviderCredentials): Result<List<String>> =
        api.listModels(credentials.apiKey).map { ids ->
            ids.filter { DashScopeDefinition.isImageModelId(it) }
        }

    // ==================== 同步接口（qwen-image 系列） ====================

    private suspend fun generateSync(
        apiKey: String,
        prompt: String,
        negativePrompt: String?,
        model: String,
        size: String,
        inputImage: String? = null
    ): Result<ProviderImage> {
        val content = buildList {
            if (inputImage != null) add(ContentItem(image = inputImage))
            add(ContentItem(text = prompt))
        }
        val request = GenerationRequest(
            model = model,
            input = Input(messages = listOf(Message(role = "user", content = content))),
            parameters = Parameters(
                size = size,
                n = 1,
                negative_prompt = negativePrompt?.ifBlank { null },
                prompt_extend = true,
                prompt_extend_mode = if (DashScopeDefinition.isQwenImage3Model(model)) "direct" else null,
                watermark = false
            )
        )

        return api.generateImage(apiKey, request).map { response ->
            val imageUrl = response.output?.choices?.firstOrNull()?.message?.content?.firstOrNull()?.image
                ?: throw Exception("响应中未包含图片")
            ProviderImage.Remote(imageUrl)
        }
    }

    // ==================== 异步任务接口（wan 系列） ====================

    private suspend fun generateAsync(credentialsApiKey: String, request: TextToImageRequest): Result<ProviderImage> =
        submitAndPoll(credentialsApiKey, buildTextSubmitRequest(request))

    private fun buildTextSubmitRequest(request: TextToImageRequest) = TaskSubmitRequest(
        model = request.model,
        input = TaskInput(
            messages = listOf(
                Message(
                    role = "user",
                    content = listOf(ContentItem(text = request.prompt))
                )
            )
        ),
        parameters = TaskParameters(
            size = request.size,
            n = 1,
            watermark = false
        )
    )

    private suspend fun generateEditAsync(apiKey: String, request: ImageEditRequest): Result<ProviderImage> =
        submitAndPoll(apiKey, buildEditSubmitRequest(request))

    private fun buildEditSubmitRequest(request: ImageEditRequest) = TaskSubmitRequest(
        model = request.model,
        input = TaskInput(
            messages = listOf(
                Message(
                    role = "user",
                    content = listOf(
                        ContentItem(image = request.imageDataUri),
                        ContentItem(text = request.prompt)
                    )
                )
            )
        ),
        parameters = TaskParameters(
            size = request.size,
            n = 1,
            watermark = false
        )
    )

    override suspend fun submitTextToImage(
        credentials: ProviderCredentials,
        request: TextToImageRequest
    ): Result<RemoteTaskSubmission> = submit(credentials.apiKey, buildTextSubmitRequest(request))

    override suspend fun submitImageEdit(
        credentials: ProviderCredentials,
        request: ImageEditRequest
    ): Result<RemoteTaskSubmission> = submit(credentials.apiKey, buildEditSubmitRequest(request))

    private suspend fun submit(apiKey: String, request: TaskSubmitRequest): Result<RemoteTaskSubmission> =
        api.submitAsyncTask(apiKey, request).map { response ->
            RemoteTaskSubmission(
                taskId = response.output?.task_id ?: throw Exception("未获取到任务 ID"),
                pollIntervalMillis = 5_000L,
                expiresAtMillis = System.currentTimeMillis() + 24 * 60 * 60 * 1_000L
            )
        }

    override suspend fun queryTask(
        credentials: ProviderCredentials,
        taskId: String
    ): Result<RemoteTaskResult> = api.getTaskStatus(credentials.apiKey, taskId).map { response ->
        val output = response.output
        val imageUrl = output?.choices
            ?.firstOrNull()
            ?.message
            ?.content
            ?.firstOrNull()
            ?.image
            ?: output?.results?.firstOrNull()?.url
        when (output?.task_status) {
            "SUCCEEDED" -> RemoteTaskResult(
                RemoteTaskStatus.SUCCEEDED,
                image = imageUrl?.let { ProviderImage.Remote(it) }
                    ?: throw Exception("响应中未包含图片")
            )
            "FAILED" -> RemoteTaskResult(
                RemoteTaskStatus.FAILED,
                message = response.message ?: output?.task_status ?: "任务失败"
            )
            "CANCELED" -> RemoteTaskResult(RemoteTaskStatus.CANCELED, message = "任务已取消")
            "UNKNOWN" -> RemoteTaskResult(RemoteTaskStatus.UNKNOWN, message = "任务不存在或已过期")
            else -> RemoteTaskResult(RemoteTaskStatus.PROCESSING)
        }
    }

    private suspend fun submitAndPoll(apiKey: String, submitRequest: TaskSubmitRequest): Result<ProviderImage> {
        val taskId = api.submitAsyncTask(apiKey, submitRequest).fold(
            onSuccess = { it.output?.task_id ?: return Result.failure(Exception("未获取到任务 ID")) },
            onFailure = { return Result.failure(it) }
        )
        return api.pollTaskStatus(apiKey, taskId).map { statusResponse ->
            val imageUrl = statusResponse.output?.choices
                ?.firstOrNull()
                ?.message
                ?.content
                ?.firstOrNull()
                ?.image
                ?: statusResponse.output?.results?.firstOrNull()?.url
                ?: throw Exception("响应中未包含图片")
            ProviderImage.Remote(imageUrl)
        }
    }
}
