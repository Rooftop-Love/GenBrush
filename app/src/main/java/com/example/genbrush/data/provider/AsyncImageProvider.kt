package com.example.genbrush.data.provider

/** 配置阶段检测到的异步图片任务能力；UNKNOWN 不等于不支持。 */
enum class AsyncCapability { SUPPORTED, UNSUPPORTED, UNKNOWN }

data class AsyncCapabilityDetection(
    val capability: AsyncCapability,
    val message: String? = null
)

/** 异步提交已被服务端接受后返回的恢复句柄。 */
data class RemoteTaskSubmission(
    val taskId: String,
    val pollIntervalMillis: Long = 5_000L,
    /** Epoch milliseconds；null 时由任务协调器按提供商默认保留期限处理。 */
    val expiresAtMillis: Long? = null
)

enum class RemoteTaskStatus { PROCESSING, SUCCEEDED, FAILED, CANCELED, UNKNOWN }

data class RemoteTaskResult(
    val status: RemoteTaskStatus,
    val image: ProviderImage? = null,
    val message: String? = null
)

/**
 * 可恢复异步提供商的提交/查询单任务能力。实现不得包含持久化或 UI 逻辑；
 * 轮询、任务落库与进程重启后的恢复由 GenerationTaskManager 统一负责。
 */
interface AsyncImageProvider {
    fun supportsAsyncTextToImage(request: TextToImageRequest): Boolean

    fun supportsAsyncImageEdit(request: ImageEditRequest): Boolean

    suspend fun submitTextToImage(
        credentials: ProviderCredentials,
        request: TextToImageRequest
    ): Result<RemoteTaskSubmission>

    suspend fun submitImageEdit(
        credentials: ProviderCredentials,
        request: ImageEditRequest
    ): Result<RemoteTaskSubmission>

    /** 只执行一次状态查询，不循环轮询。 */
    suspend fun queryTask(
        credentials: ProviderCredentials,
        taskId: String
    ): Result<RemoteTaskResult>
}
