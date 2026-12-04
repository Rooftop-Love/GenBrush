package com.example.genbrush

import com.example.genbrush.data.provider.AsyncCapability
import com.example.genbrush.data.provider.sub2api.ApiError
import com.example.genbrush.data.provider.sub2api.AsyncTaskResponse
import com.example.genbrush.data.provider.sub2api.GenerationRequest
import com.example.genbrush.data.provider.sub2api.ImageApiResponse
import com.example.genbrush.data.provider.sub2api.ImageEditRequest
import com.example.genbrush.data.provider.sub2api.Sub2ApiApi
import com.example.genbrush.data.provider.sub2api.Sub2ApiDefinition
import com.google.gson.Gson
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** 覆盖 Sub2API 提供商的请求形状、响应解析、端点拼接与尺寸映射。 */
class Sub2ApiTest {

    private val gson = Gson()

    @Test
    fun `文生图请求只序列化已设置的参数`() {
        val request = GenerationRequest(
            model = "gpt-image-2",
            prompt = "a cat",
            size = "1024x1024"
        )

        val json = gson.toJson(request)

        assertTrue(json.contains("\"model\":\"gpt-image-2\""))
        assertTrue(json.contains("\"prompt\":\"a cat\""))
        assertTrue(json.contains("\"size\":\"1024x1024\""))
        // quality / n / output_format 缺省时不下发，交给上游按官方默认值处理
        assertFalse(json.contains("\"quality\""))
        assertFalse(json.contains("\"n\""))
        assertFalse(json.contains("\"output_format\""))
        assertFalse(json.contains("\"negative_prompt\""))
    }

    @Test
    fun `内部宽高格式转换为 API 的 WxH`() {
        assertEquals("1024x1024", Sub2ApiDefinition.apiSize("1024*1024"))
        assertEquals("1536x1024", Sub2ApiDefinition.apiSize("1536*1024"))
        assertEquals("1024x1536", Sub2ApiDefinition.apiSize("1024*1536"))
        assertEquals("1536x1024", Sub2ApiDefinition.apiSize("already 1536x1024"))
        assertEquals("1024x1024", Sub2ApiDefinition.apiSize("garbage"))
        assertEquals("1024x1024", Sub2ApiDefinition.apiSize(null))
    }

    @Test
    fun `尺寸档位按模型系列区分`() {
        // gpt-image-1.5 及未知模型只有标准三档
        assertEquals(3, Sub2ApiDefinition.supportedSizes("gpt-image-1.5").size)
        assertEquals(3, Sub2ApiDefinition.supportedSizes("some-custom-model").size)
        assertEquals(3, Sub2ApiDefinition.supportedSizes(null).size)
        // gpt-image-2 / 2.5 支持任意 16 倍数尺寸，提供扩展档位
        assertEquals(8, Sub2ApiDefinition.supportedSizes("gpt-image-2").size)
        assertEquals(8, Sub2ApiDefinition.supportedSizes("gpt-image-2.5-flare").size)
        // 标准三档始终排在前面
        assertEquals(
            Sub2ApiDefinition.supportedSizes("gpt-image-1.5"),
            Sub2ApiDefinition.supportedSizes("gpt-image-2").take(3)
        )
    }

    @Test
    fun `上游模型列表按前缀筛出图像模型`() {
        assertTrue(Sub2ApiDefinition.isImageModelId("gpt-image-2"))
        assertTrue(Sub2ApiDefinition.isImageModelId("GPT-Image-2.5-Flare"))
        assertTrue(Sub2ApiDefinition.isImageModelId("chatgpt-image-latest"))
        assertTrue(Sub2ApiDefinition.isImageModelId("gpt-4o-image"))
        assertFalse(Sub2ApiDefinition.isImageModelId("gpt-5.6-sol"))
        assertFalse(Sub2ApiDefinition.isImageModelId("text-embedding-3-small"))
    }

    @Test
    fun `端点在规范化后的 Base URL 上拼接`() {
        assertEquals(
            "https://h.com/v1/images/generations",
            Sub2ApiDefinition.endpoint("https://h.com/v1/", "/images/generations")
        )
        assertEquals(
            "https://h.com/v1/models",
            Sub2ApiDefinition.endpoint("https://h.com/v1/models", "/models")
        )
    }

    @Test
    fun `定义要求 Base URL 且预置模型同时支持生成与编辑`() {
        val definition = Sub2ApiDefinition.definition
        assertEquals("sub2api", definition.id)
        assertTrue(definition.requiresBaseUrl)
        assertTrue(definition.supportsImageEdit)
        assertTrue(definition.supportsModelListing)
        assertEquals("gpt-image-2", definition.defaultModel)
        assertEquals(definition.presetGenerationModels, definition.presetEditModels)
        assertFalse(definition.presetGenerationModels.contains("gpt-image-1"))
        assertTrue(definition.baseUrlHint("zh").isNotBlank())
        assertTrue(definition.baseUrlHint("en").isNotBlank())
    }

    @Test
    fun `响应同时兼容 b64_json 与 url 两种形态`() {
        val b64 = gson.fromJson(
            """{"created":1,"data":[{"b64_json":"AAAAIGZ0eXBpc29t","revised_prompt":"x"}]}""",
            ImageApiResponse::class.java
        )
        assertEquals("AAAAIGZ0eXBpc29t", b64.data?.single()?.b64_json)
        assertNull(b64.data?.single()?.url)
        assertNull(b64.error)

        val url = gson.fromJson(
            """{"created":1,"data":[{"url":"https://cdn.example.com/a.png"}]}""",
            ImageApiResponse::class.java
        )
        assertEquals("https://cdn.example.com/a.png", url.data?.single()?.url)
    }

    @Test
    fun `错误体解析 OpenAI 风格的 error 对象`() {
        val error = gson.fromJson(
            """{"error":{"message":"group not allowed to generate images","type":"forbidden","code":"image_not_allowed"}}""",
            ImageApiResponse::class.java
        ).error as ApiError
        assertEquals("image_not_allowed", error.code)
        assertEquals("forbidden", error.type)
        assertEquals("group not allowed to generate images", error.message)
    }

    @Test
    fun `图生图请求构造 multipart 表单`() {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val dataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(pngBytes)
        val request = ImageEditRequest(
            model = "gpt-image-2",
            prompt = "make it sunset",
            size = "1024x1024",
            imageDataUri = dataUri
        )

        val body = Sub2ApiApi(OkHttpClient(), gson).buildEditBody(request) as MultipartBody

        assertEquals(MultipartBody.FORM, body.type)
        val parts = body.parts
        val names = parts.mapNotNull { it.headers?.get("Content-Disposition") }
        assertTrue(names.any { it.contains("name=\"model\"") })
        assertTrue(names.any { it.contains("name=\"prompt\"") })
        assertTrue(names.any { it.contains("name=\"size\"") })
        // 未设置的 quality / n 不应出现在表单里
        assertFalse(names.any { it.contains("name=\"quality\"") })
        assertFalse(names.any { it.contains("name=\"n\"") })
        val imagePart = parts.last()
        assertTrue(imagePart.headers?.get("Content-Disposition")?.contains("name=\"image\"") == true)
        assertTrue(imagePart.headers?.get("Content-Disposition")?.contains("filename=\"image.png\"") == true)
        assertEquals("image/png", imagePart.body?.contentType()?.toString())
    }

    @Test
    fun `Data URI 解析对非法输入返回 null`() {
        val api = Sub2ApiApi(OkHttpClient(), gson)
        assertNull(api.decodeDataUri("https://example.com/a.png"))
        assertNull(api.decodeDataUri("data:image/png,notbase64"))
        assertNull(api.decodeDataUri("data:image/png;base64,%%%"))
        assertNull(api.decodeDataUri(""))
        val jpeg = api.decodeDataUri("data:image/jpeg;base64,/9j/4AAQ")
        assertEquals("jpg", jpeg?.extension)
        assertEquals("image/jpeg", jpeg?.mediaType)
    }

    @Test
    fun `异步能力探测只在已知参数错误时判定支持`() {
        assertEquals(
            AsyncCapability.SUPPORTED,
            Sub2ApiApi.classifyAsyncProbe(400, ApiError(message = "Request body is empty")).capability
        )
        assertEquals(
            AsyncCapability.UNKNOWN,
            Sub2ApiApi.classifyAsyncProbe(400, ApiError(message = "bad gateway")).capability
        )
    }

    @Test
    fun `异步能力探测区分未支持与凭据未知`() {
        assertEquals(
            AsyncCapability.UNSUPPORTED,
            Sub2ApiApi.classifyAsyncProbe(404, ApiError(message = "async image tasks are not enabled")).capability
        )
        assertEquals(
            AsyncCapability.UNKNOWN,
            Sub2ApiApi.classifyAsyncProbe(401, ApiError(message = "invalid api key")).capability
        )
        assertEquals(
            AsyncCapability.UNKNOWN,
            Sub2ApiApi.classifyAsyncProbe(503, ApiError(message = "unavailable")).capability
        )
    }

    @Test
    fun `HTTP 200 的 failed 任务终态不被当成传输错误`() {
        val result = Sub2ApiApi(OkHttpClient(), gson).parseAsyncResponse(
            200,
            """{"task_id":"imgtask_failed","status":"failed","http_status":502,
                "error":{"type":"api_error","message":"Upstream request failed"}}"""
        )
        assertTrue(result.isSuccess)
        assertEquals("failed", result.getOrThrow().status)
        assertEquals("Upstream request failed", result.getOrThrow().error?.message)
    }

    @Test
    fun `异步任务响应解析任务 ID 与对象存储结果`() {
        val response = gson.fromJson(
            """{"id":"imgtask_1","task_id":"imgtask_1","object":"image.generation.task",
                "status":"completed","created_at":100,"completed_at":110,"expires_at":200,
                "image_url":"https://storage.example.com/a.png",
                "result":{"created":110,"data":[{"url":"https://storage.example.com/a.png"}]}}""",
            AsyncTaskResponse::class.java
        )
        assertEquals("imgtask_1", response.task_id)
        assertEquals("completed", response.status)
        assertEquals(200L, response.expires_at)
        assertEquals("https://storage.example.com/a.png", response.image_url)
        assertEquals("https://storage.example.com/a.png", response.result?.data?.single()?.url)
    }
}
