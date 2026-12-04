package com.example.genbrush.data.provider.sub2api

import com.example.genbrush.data.provider.AsyncCapability
import com.example.genbrush.data.provider.AsyncCapabilityDetection
import com.example.genbrush.data.network.executeCancellable
import com.example.genbrush.data.provider.OpenAIModelListApi
import com.example.genbrush.data.provider.ProviderException
import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.decodeBase64

/**
 * Sub2API / OpenAI 兼容中转站的 Images API 客户端。
 * 端点地址由用户配置的 baseUrl 决定，每次请求时拼接：
 * - 文生图 POST {base}/images/generations（JSON）
 * - 图生图 POST {base}/images/edits（multipart/form-data，与 OpenAI 官方一致）
 * - 模型列表 GET {base}/models
 * 同步生图通常 30s 以上，超时依赖共享 OkHttpClient 的 300s 读超时。
 */
class Sub2ApiApi(
    private val client: OkHttpClient,
    private val gson: Gson
) {

    suspend fun generateImage(
        apiKey: String,
        baseUrl: String,
        request: GenerationRequest
    ): Result<ImageApiResponse> = postJson(
        apiKey = apiKey,
        url = Sub2ApiDefinition.endpoint(baseUrl, GENERATIONS_PATH),
        body = gson.toJson(request)
    )

    suspend fun submitAsyncGeneration(
        apiKey: String,
        baseUrl: String,
        request: GenerationRequest
    ): Result<AsyncTaskResponse> {
        val response = executeForText(
            Request.Builder()
                .url(Sub2ApiDefinition.endpoint(baseUrl, GENERATIONS_ASYNC_PATH))
                .post(gson.toJson(request).toRequestBody("application/json".toMediaType()))
                .addHeader("Authorization", "Bearer $apiKey")
                .build()
        )
        return response.fold(
            onSuccess = { parseAsyncResponse(it.first, it.second) },
            onFailure = { Result.failure(it) }
        )
    }

    suspend fun submitAsyncEdit(
        apiKey: String,
        baseUrl: String,
        request: ImageEditRequest
    ): Result<AsyncTaskResponse> {
        val response = executeForText(
            Request.Builder()
                .url(Sub2ApiDefinition.endpoint(baseUrl, EDITS_ASYNC_PATH))
                .post(buildEditBody(request))
                .addHeader("Authorization", "Bearer $apiKey")
                .build()
        )
        return response.fold(
            onSuccess = { parseAsyncResponse(it.first, it.second) },
            onFailure = { Result.failure(it) }
        )
    }

    suspend fun getAsyncTask(
        apiKey: String,
        baseUrl: String,
        taskId: String
    ): Result<AsyncTaskResponse> {
        val response = executeForText(
            Request.Builder()
                .url(Sub2ApiDefinition.endpoint(baseUrl, "$TASKS_PATH/$taskId"))
                .get()
                .addHeader("Authorization", "Bearer $apiKey")
                .build()
        )
        return response.fold(
            onSuccess = { parseAsyncResponse(it.first, it.second) },
            onFailure = { Result.failure(it) }
        )
    }

    /**
     * 非计费能力探测：当前 Sub2API handler 在创建任务前拒绝空请求。
     * 400 + 已知参数错误代表可用；404 代表未开启/旧版/分组不支持；其他结果保持 UNKNOWN。
     */
    suspend fun detectAsyncCapability(apiKey: String, baseUrl: String): AsyncCapabilityDetection {
        val response = executeForText(
            Request.Builder()
                .url(Sub2ApiDefinition.endpoint(baseUrl, GENERATIONS_ASYNC_PATH))
                .post("".toRequestBody("application/json".toMediaType()))
                .addHeader("Authorization", "Bearer $apiKey")
                .build()
        )
        return response.fold(
            onSuccess = { (code, body) ->
                val parsed = try { gson.fromJson(body, ImageApiResponse::class.java) } catch (_: Exception) { null }
                classifyAsyncProbe(code, parsed?.error)
            },
            onFailure = { AsyncCapabilityDetection(AsyncCapability.UNKNOWN, it.message) }
        )
    }

    private suspend fun executeForText(request: Request): Result<Pair<Int, String>> =
        withContext(Dispatchers.IO) {
            try {
                val response = client.executeCancellable(request)
                val text = response.body?.string()
                    ?: return@withContext Result.failure(Exception("响应内容为空"))
                Result.success(response.code to text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    internal fun parseAsyncResponse(httpCode: Int, body: String): Result<AsyncTaskResponse> {
        val parsed = try {
            gson.fromJson(body, AsyncTaskResponse::class.java)
        } catch (_: Exception) {
            null
        }
        if (httpCode !in 200..299 || (parsed?.status.isNullOrBlank() && parsed?.error != null)) {
            val error = parsed?.error
            return Result.failure(
                Sub2ApiException(
                    code = error?.code ?: error?.type ?: "HTTP_$httpCode",
                    message = error?.message ?: body.takeIf { it.isNotBlank() }?.take(500) ?: "HTTP $httpCode",
                    httpCode = httpCode
                )
            )
        }
        // status=failed 且 HTTP 2xx 是任务终态，应交给 provider 映射，而不是按传输错误重试。
        val id = parsed?.task_id ?: parsed?.id
        if (id.isNullOrBlank()) {
            return Result.failure(Exception("异步任务响应中没有 task_id"))
        }
        return Result.success(parsed!!)
    }

    suspend fun editImage(
        apiKey: String,
        baseUrl: String,
        request: ImageEditRequest
    ): Result<ImageApiResponse> = withContext(Dispatchers.IO) {
        try {
            val httpRequest = Request.Builder()
                .url(Sub2ApiDefinition.endpoint(baseUrl, EDITS_PATH))
                .post(buildEditBody(request))
                .addHeader("Authorization", "Bearer $apiKey")
                .build()

            val response = client.executeCancellable(httpRequest)
            val text = response.body?.string()
                ?: return@withContext Result.failure(Exception("响应内容为空"))
            parseResponse(response.code, text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** 手动刷新模型清单时调用；生成流程不触发。 */
    suspend fun listModels(apiKey: String, baseUrl: String): Result<List<String>> =
        OpenAIModelListApi(client, gson, Sub2ApiDefinition.endpoint(baseUrl, MODELS_PATH))
            .listModels(apiKey)

    private suspend fun postJson(
        apiKey: String,
        url: String,
        body: String
    ): Result<ImageApiResponse> = withContext(Dispatchers.IO) {
        try {
            val httpRequest = Request.Builder()
                .url(url)
                .post(body.toRequestBody("application/json".toMediaType()))
                .addHeader("Authorization", "Bearer $apiKey")
                .build()

            val response = client.executeCancellable(httpRequest)
            val text = response.body?.string()
                ?: return@withContext Result.failure(Exception("响应内容为空"))
            parseResponse(response.code, text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 与 OpenAI 官方 /images/edits 一致：文本字段 + image 文件字段。
     * 可选参数缺省时不发送该 part，交给上游按默认值处理。
     */
    internal fun buildEditBody(request: ImageEditRequest): MultipartBody {
        val image = decodeDataUri(request.imageDataUri)
            ?: throw IllegalArgumentException("输入图片不是有效的 Data URI")

        val builder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", request.model)
            .addFormDataPart("prompt", request.prompt)
        request.size?.let { builder.addFormDataPart("size", it) }
        request.quality?.let { builder.addFormDataPart("quality", it) }
        request.n?.let { builder.addFormDataPart("n", it.toString()) }
        builder.addFormDataPart(
            "image",
            "image.${image.extension}",
            image.bytes.toRequestBody(image.mediaType.toMediaType())
        )
        return builder.build()
    }

    internal class DecodedImage(val bytes: ByteArray, val mediaType: String, val extension: String)

    /** 解析 data:image/jpeg;base64,... 形式的 Data URI；格式不合法时返回 null。 */
    internal fun decodeDataUri(dataUri: String): DecodedImage? {
        val trimmed = dataUri.trim()
        val comma = trimmed.indexOf(',')
        if (comma <= 0 || !trimmed.startsWith("data:", ignoreCase = true)) return null
        val header = trimmed.substring(0, comma)
        if (!header.substringAfter(';').equals("base64", ignoreCase = true)) return null
        val mime = header.removePrefix("data:").substringBefore(';').ifBlank { "image/png" }
        // 用 Okio 解码：java.util.Base64 需 API 26，而 minSdk 为 24
        val bytes = trimmed.substring(comma + 1).decodeBase64()?.toByteArray() ?: return null
        val extension = when (mime.lowercase()) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            else -> "png"
        }
        return DecodedImage(bytes, mime, extension)
    }

    private fun parseResponse(httpCode: Int, body: String): Result<ImageApiResponse> {
        val parsed = try {
            gson.fromJson(body, ImageApiResponse::class.java)
        } catch (_: Exception) {
            null
        }

        if (httpCode !in 200..299) {
            val error = parsed?.error
            val message = error?.message
                ?: body.takeIf { it.isNotBlank() }?.take(500)
                ?: "HTTP $httpCode"
            val code = error?.code ?: error?.type ?: "HTTP_$httpCode"
            return Result.failure(Sub2ApiException(code, message, httpCode))
        }

        val error = parsed?.error
        if (error != null) {
            return Result.failure(
                Sub2ApiException(
                    code = error.code ?: error.type ?: "API_ERROR",
                    message = error.message ?: "未知 API 错误",
                    httpCode = httpCode
                )
            )
        }

        if (parsed?.data.isNullOrEmpty()) {
            return Result.failure(Exception("未生成图片，提示词可能被内容安全过滤器拦截。"))
        }

        return Result.success(parsed)
    }

    companion object {
        const val GENERATIONS_PATH = "/images/generations"
        const val EDITS_PATH = "/images/edits"
        const val MODELS_PATH = "/models"
        const val GENERATIONS_ASYNC_PATH = "/images/generations/async"
        const val EDITS_ASYNC_PATH = "/images/edits/async"
        const val TASKS_PATH = "/images/tasks"

        internal fun classifyAsyncProbe(
            httpCode: Int,
            error: ApiError?
        ): AsyncCapabilityDetection {
            val message = error?.message
            return when {
                httpCode == 400 && message != null && (
                    message.contains("Request body is empty", ignoreCase = true) ||
                        message.contains("model is required", ignoreCase = true)
                    ) -> AsyncCapabilityDetection(AsyncCapability.SUPPORTED)

                httpCode == 404 -> AsyncCapabilityDetection(
                    AsyncCapability.UNSUPPORTED,
                    message ?: "Async image tasks are not supported by this deployment"
                )

                else -> AsyncCapabilityDetection(AsyncCapability.UNKNOWN, message)
            }
        }
    }
}

class Sub2ApiException(
    code: String,
    message: String,
    val httpCode: Int = 0
) : ProviderException(
    code = code,
    message = message,
    isContentSafety = message.contains("content policy", ignoreCase = true) ||
        message.contains("content_policy", ignoreCase = true) ||
        message.contains("moderation", ignoreCase = true) ||
        message.contains("safety", ignoreCase = true)
)
