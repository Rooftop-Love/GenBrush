package com.example.genbrush.data.local.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/** 持久化生成任务。与 images 分表，避免未完成任务污染相册查询。 */
@Entity(
    tableName = "generation_tasks",
    indices = [
        Index("status"),
        Index(value = ["providerId", "remoteTaskId"], unique = true)
    ]
)
data class GenerationTaskEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val providerId: String,
    val requestType: String,
    val prompt: String,
    val negativePrompt: String? = null,
    val model: String,
    val size: String,
    val baseUrl: String? = null,
    val credentialFingerprint: String? = null,
    val isAsync: Boolean = false,
    val status: String = STATUS_SUBMITTING,
    val remoteTaskId: String? = null,
    val pollIntervalMillis: Long = 5_000L,
    val resultImageId: String? = null,
    val errorMessage: String? = null,
    val sourceImagePath: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val expiresAt: Long? = null
) {
    val isActive: Boolean
        get() = status == STATUS_SUBMITTING || status == STATUS_RUNNING

    /** 只有服务端已接受且持有远端 ID 的任务才能安全继续查询。 */
    val isRecoverable: Boolean
        get() = isAsync && !remoteTaskId.isNullOrBlank() && isActive

    companion object {
        const val TYPE_TEXT_TO_IMAGE = "text_to_image"
        const val TYPE_IMAGE_EDIT = "image_edit"

        const val STATUS_SUBMITTING = "SUBMITTING"
        const val STATUS_RUNNING = "RUNNING"
        const val STATUS_SUCCEEDED = "SUCCEEDED"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_CANCELED = "CANCELED"
        const val STATUS_INTERRUPTED = "INTERRUPTED"
        const val STATUS_UNKNOWN = "UNKNOWN"
    }
}
