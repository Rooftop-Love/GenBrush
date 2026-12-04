package com.example.genbrush.data.provider.sub2api

// --- 文生图请求（POST images/generations，JSON） ---
// 可选参数缺省时为 null，Gson 默认不序列化 null 字段，交给上游按官方默认值处理
// （quality=auto、n=1、output_format=png），以最大化对不同中转站实现的兼容性。
data class GenerationRequest(
    val model: String,
    val prompt: String,
    /** "宽x高"，如 1024x1024 / 1536x1024 / 1024x1536 */
    val size: String? = null,
    /** low / medium / high / auto（2.5 系列另有 xhigh / max） */
    val quality: String? = null,
    val n: Int? = null,
    /** png / jpeg / webp */
    val output_format: String? = null
)

// --- 图生图请求（POST images/edits，multipart/form-data） ---
data class ImageEditRequest(
    val model: String,
    val prompt: String,
    val size: String? = null,
    val quality: String? = null,
    val n: Int? = null,
    /** 输入图片，data URI 形式（data:image/jpeg;base64,...） */
    val imageDataUri: String
)

// --- 响应（OpenAI images 兼容格式） ---
// GPT Image 系列默认返回 data[].b64_json；部分中转站会改为返回 data[].url，两种都要兼容。
data class ImageApiResponse(
    val created: Long? = null,
    val data: List<ImageItem>? = null,
    /** 错误响应体（OpenAI 兼容格式：{"error": {...}}） */
    val error: ApiError? = null
)

data class ImageItem(
    val url: String? = null,
    val b64_json: String? = null,
    val revised_prompt: String? = null
)

data class ApiError(
    val message: String? = null,
    val type: String? = null,
    val code: String? = null
)

/** Sub2API 自有异步图片任务（非标准 OpenAI Images API）。 */
data class AsyncTaskResponse(
    val id: String? = null,
    val task_id: String? = null,
    val `object`: String? = null,
    val status: String? = null,
    val created_at: Long? = null,
    val completed_at: Long? = null,
    val expires_at: Long? = null,
    val poll_url: String? = null,
    val http_status: Int? = null,
    val image_url: String? = null,
    val result: ImageApiResponse? = null,
    val error: ApiError? = null
)
