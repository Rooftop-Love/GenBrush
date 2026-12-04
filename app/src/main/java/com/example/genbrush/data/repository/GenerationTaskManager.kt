package com.example.genbrush.data.repository

import android.content.Context
import android.net.Uri
import com.example.genbrush.data.local.GenerationTaskStore
import com.example.genbrush.data.local.PreferencesManager
import com.example.genbrush.data.local.db.GenerationTaskEntity
import com.example.genbrush.data.provider.AsyncCapability
import com.example.genbrush.data.provider.AsyncCapabilityDetection
import com.example.genbrush.data.provider.AsyncImageProvider
import com.example.genbrush.data.provider.ImageEditRequest
import com.example.genbrush.data.provider.ProviderCredentials
import com.example.genbrush.data.provider.ProviderException
import com.example.genbrush.data.provider.ProviderRegistry
import com.example.genbrush.data.provider.RemoteTaskStatus
import com.example.genbrush.data.provider.TextToImageRequest
import com.example.genbrush.data.provider.sub2api.Sub2ApiDefinition
import com.example.genbrush.data.provider.sub2api.Sub2ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 应用级持久化任务协调器。ViewModel 只负责提交与观察，不持有实际生成协程。
 * 进程重启后，仅恢复持有远端 ID 的异步任务；其他未完成任务标记为结果未知，绝不盲目重提。
 */
class GenerationTaskManager(
    private val context: Context,
    private val repository: GenerationRepository,
    private val registry: ProviderRegistry,
    private val prefs: PreferencesManager,
    private val taskStore: GenerationTaskStore,
    private val detectSub2Api: suspend (apiKey: String, baseUrl: String) -> AsyncCapabilityDetection,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val jobs = ConcurrentHashMap<String, Job>()

    fun observeTasks(): Flow<List<GenerationTaskEntity>> = taskStore.observeRecent()
    fun observeTask(id: String): Flow<GenerationTaskEntity?> = taskStore.observe(id)

    suspend fun submitTextToImage(
        prompt: String,
        negativePrompt: String,
        model: String,
        size: String
    ): String {
        val providerId = registry.resolve(prefs.providerId).definition.id
        val credentials = repository.taskCredentials(providerId)
        val provider = registry.resolve(providerId)
        val supportsAsync = (provider as? AsyncImageProvider)?.supportsAsyncTextToImage(
            TextToImageRequest(prompt, negativePrompt, model, size)
        ) == true
        val task = GenerationTaskEntity(
            providerId = providerId,
            requestType = GenerationTaskEntity.TYPE_TEXT_TO_IMAGE,
            prompt = prompt,
            negativePrompt = negativePrompt,
            model = model,
            size = size,
            baseUrl = credentials?.baseUrl?.takeIf { it.isNotBlank() },
            credentialFingerprint = fingerprint(credentials?.apiKey.orEmpty()),
            isAsync = shouldUseAsync(providerId, supportsAsync)
        )
        insertAndLaunch(task) { executeTextTask(it) }
        return task.id
    }

    suspend fun submitImageEdit(
        imageUri: Uri,
        prompt: String,
        model: String,
        size: String
    ): String {
        val providerId = registry.resolve(prefs.providerId).definition.id
        val credentials = repository.taskCredentials(providerId)
        val provider = registry.resolve(providerId)
        val supportsAsync = (provider as? AsyncImageProvider)?.supportsAsyncImageEdit(
            ImageEditRequest(prompt, "", model, size, "")
        ) == true
        val taskId = java.util.UUID.randomUUID().toString()
        val sourcePath = copySourceImage(imageUri, taskId)
        val task = GenerationTaskEntity(
            id = taskId,
            providerId = providerId,
            requestType = GenerationTaskEntity.TYPE_IMAGE_EDIT,
            prompt = prompt,
            model = model,
            size = size,
            baseUrl = credentials?.baseUrl?.takeIf { it.isNotBlank() },
            credentialFingerprint = fingerprint(credentials?.apiKey.orEmpty()),
            isAsync = shouldUseAsync(providerId, supportsAsync),
            sourceImagePath = sourcePath
        )
        insertAndLaunch(task) { executeEditTask(it) }
        return task.id
    }

    private fun shouldUseAsync(providerId: String, providerSupports: Boolean): Boolean {
        if (!providerSupports) return false
        if (providerId == Sub2ApiDefinition.ID) {
            return prefs.asyncCapability(providerId) == AsyncCapability.SUPPORTED
        }
        return true
    }

    private suspend fun insertAndLaunch(
        task: GenerationTaskEntity,
        action: suspend (GenerationTaskEntity) -> Unit
    ) = withContext(NonCancellable) {
        check(taskStore.insert(task) != -1L) { "生成任务创建失败" }
        val job = scope.launch {
            try {
                action(task)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                taskStore.get(task.id)?.takeIf { it.isActive }?.let {
                    taskStore.update(
                        it.copy(
                            status = GenerationTaskEntity.STATUS_FAILED,
                            errorMessage = e.message ?: "任务执行异常",
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
            }
        }
        jobs[task.id] = job
        job.invokeOnCompletion { jobs.remove(task.id, job) }
    }

    private suspend fun executeTextTask(task: GenerationTaskEntity) {
        val request = TextToImageRequest(
            task.prompt,
            task.negativePrompt.orEmpty(),
            task.model,
            task.size
        )
        if (!task.isAsync) {
            runSyncText(task, request)
            return
        }
        val provider = registry.resolve(task.providerId) as? AsyncImageProvider
            ?: return finishTask(task, GenerationTaskEntity.STATUS_FAILED, "当前提供商不支持异步任务")
        val credentials = repository.taskCredentials(task.providerId, task.baseUrl)
            ?: return finishTask(task, GenerationTaskEntity.STATUS_FAILED, GenerationCore.ERROR_MISSING_BASE_URL)
        if (credentials.apiKey.isBlank()) {
            return finishTask(task, GenerationTaskEntity.STATUS_FAILED, GenerationCore.ERROR_MISSING_API_KEY)
        }
        val submission = provider.submitTextToImage(credentials, request)
        handleAsyncSubmission(task, submission, onSyncFallback = { runSyncText(it, request) })
    }

    private suspend fun executeEditTask(task: GenerationTaskEntity) {
        val sourcePath = task.sourceImagePath
            ?: return finishTask(task, GenerationTaskEntity.STATUS_FAILED, "原图不存在，请重新选择")
        if (!task.isAsync) {
            runSyncEdit(task)
            return
        }
        val provider = registry.resolve(task.providerId) as? AsyncImageProvider
            ?: return finishTask(task, GenerationTaskEntity.STATUS_FAILED, "当前提供商不支持异步任务")
        val credentials = repository.taskCredentials(task.providerId, task.baseUrl)
            ?: return finishTask(task, GenerationTaskEntity.STATUS_FAILED, GenerationCore.ERROR_MISSING_BASE_URL)
        if (credentials.apiKey.isBlank()) {
            return finishTask(task, GenerationTaskEntity.STATUS_FAILED, GenerationCore.ERROR_MISSING_API_KEY)
        }
        val request = ImageEditRequest(
            task.prompt,
            "",
            task.model,
            task.size,
            repository.encodeImageToDataUri(Uri.fromFile(File(sourcePath)))
        )
        val submission = provider.submitImageEdit(credentials, request)
        handleAsyncSubmission(task, submission, onSyncFallback = { runSyncEdit(it) })
    }

    private suspend fun handleAsyncSubmission(
        task: GenerationTaskEntity,
        submission: Result<com.example.genbrush.data.provider.RemoteTaskSubmission>,
        onSyncFallback: suspend (GenerationTaskEntity) -> Unit
    ) {
        val remote = submission.getOrElse { error ->
            if (task.providerId == Sub2ApiDefinition.ID &&
                (error as? Sub2ApiException)?.httpCode == 404
            ) {
                // 官方保证：未启用或旧版无路由时，这次提交没有创建远端任务，可安全降级一次。
                prefs.setAsyncCapability(task.providerId, AsyncCapability.UNSUPPORTED)
                val latest = taskStore.get(task.id) ?: return
                if (!latest.isActive) return
                val syncTask = latest.copy(
                    isAsync = false,
                    remoteTaskId = null,
                    status = GenerationTaskEntity.STATUS_RUNNING,
                    errorMessage = "异步功能不可用，本次已安全切换为同步模式"
                )
                taskStore.update(syncTask)
                onSyncFallback(syncTask)
            } else {
                val unknown = error is IOException
                finishTask(
                    task,
                    if (unknown) GenerationTaskEntity.STATUS_UNKNOWN else GenerationTaskEntity.STATUS_FAILED,
                    if (unknown) "异步提交结果未知，请勿立即重复生成" else error.message ?: "异步提交失败"
                )
            }
            return
        }

        // 必须先把恢复句柄落盘，再进入轮询；提交期间用户已取消时不能重新激活任务。
        val beforeAccept = taskStore.get(task.id) ?: return
        if (!beforeAccept.isActive) return
        val accepted = beforeAccept.copy(
            remoteTaskId = remote.taskId,
            pollIntervalMillis = remote.pollIntervalMillis,
            expiresAt = remote.expiresAtMillis
                ?: (System.currentTimeMillis() + DEFAULT_TASK_RETENTION_MILLIS),
            status = GenerationTaskEntity.STATUS_RUNNING,
            updatedAt = System.currentTimeMillis(),
            errorMessage = null
        )
        taskStore.update(accepted)
        pollAsyncTask(accepted)
    }

    private suspend fun runSyncText(task: GenerationTaskEntity, request: TextToImageRequest) {
        markRunning(task)
        val result = try {
            repository.generateTextToImage(
                request.prompt,
                request.negativePrompt,
                request.model,
                request.size,
                providerId = task.providerId
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        handleImageResult(task, result)
    }

    private suspend fun runSyncEdit(task: GenerationTaskEntity) {
        markRunning(task)
        val source = task.sourceImagePath ?: return finishTask(task, GenerationTaskEntity.STATUS_FAILED, "原图不存在")
        val result = try {
            repository.generateImageEdit(
                imageUri = Uri.fromFile(File(source)),
                prompt = task.prompt,
                model = task.model,
                size = task.size,
                context = context,
                providerId = task.providerId
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
        handleImageResult(task, result)
    }

    private suspend fun markRunning(task: GenerationTaskEntity) {
        val latest = taskStore.get(task.id) ?: return
        if (latest.isActive) {
            taskStore.update(latest.copy(status = GenerationTaskEntity.STATUS_RUNNING, updatedAt = System.currentTimeMillis()))
        }
    }

    private suspend fun pollAsyncTask(initial: GenerationTaskEntity) {
        val provider = registry.resolve(initial.providerId) as? AsyncImageProvider
            ?: return finishTask(initial, GenerationTaskEntity.STATUS_FAILED, "当前提供商不支持任务查询")
        var current = initial
        while (true) {
            if (!current.isRecoverable) return
            val expiry = current.expiresAt
            if (expiry != null && System.currentTimeMillis() > expiry) {
                finishTask(current, GenerationTaskEntity.STATUS_UNKNOWN, "远端任务已过期，无法继续获取结果")
                return
            }
            val credentials = recoveryCredentials(current)
                ?: return finishTask(current, GenerationTaskEntity.STATUS_UNKNOWN, "原 API Key 已变更或配置缺失，无法查询此任务")
            delay(current.pollIntervalMillis.coerceAtLeast(1_000L))
            current = taskStore.get(current.id) ?: return
            if (!current.isRecoverable) return

            val result = provider.queryTask(credentials, current.remoteTaskId.orEmpty())
            val remote = result.getOrElse { error ->
                if (isTaskNotFound(error)) {
                    finishTask(current, GenerationTaskEntity.STATUS_UNKNOWN, "远端任务不存在、已过期或不属于当前 API Key")
                } else if ((error as? Sub2ApiException)?.httpCode in 400..499 &&
                    (error as Sub2ApiException).httpCode !in listOf(404, 408, 429)
                ) {
                    finishTask(current, GenerationTaskEntity.STATUS_FAILED, error.message ?: "任务查询被拒绝")
                } else {
                    updateTransientError(current, "状态查询暂时失败，将自动重试")
                }
                return@getOrElse null
            } ?: continue

            when (remote.status) {
                RemoteTaskStatus.PROCESSING -> {
                    if (current.errorMessage != null) {
                        updateTransientError(current, null)
                    }
                }
                RemoteTaskStatus.SUCCEEDED -> {
                    val image = remote.image
                        ?: return finishTask(current, GenerationTaskEntity.STATUS_FAILED, remote.message ?: "任务成功但未返回图片")
                    val saved = repository.persistProviderImage(
                        image = image,
                        prompt = current.prompt,
                        model = current.model,
                        size = current.size,
                        negativePrompt = current.negativePrompt.orEmpty(),
                        type = current.requestType,
                        entryId = current.id,
                        fileName = "task_${current.id}.jpg"
                    )
                    val entry = saved.getOrNull()
                    if (entry == null) {
                        // 远端已成功，本地下载/写盘失败不能变成终态；保留 remoteTaskId 供重启后继续取回。
                        updateTransientError(current, "图片已生成，但本地保存失败，将自动重试")
                        delay(30_000L)
                        current = taskStore.get(current.id) ?: return
                        continue
                    }
                    handleImageResult(current, Result.success(entry))
                    return
                }
                RemoteTaskStatus.FAILED -> return finishTask(current, GenerationTaskEntity.STATUS_FAILED, remote.message ?: "远端任务失败")
                RemoteTaskStatus.CANCELED -> return finishTask(current, GenerationTaskEntity.STATUS_CANCELED, remote.message ?: "远端任务已取消")
                RemoteTaskStatus.UNKNOWN -> return finishTask(current, GenerationTaskEntity.STATUS_UNKNOWN, remote.message ?: "远端任务状态未知")
            }
        }
    }

    private suspend fun handleImageResult(task: GenerationTaskEntity, result: Result<com.example.genbrush.data.local.ImageEntry>) {
        val entry = result.getOrElse { error ->
            val unknown = error is IOException
            finishTask(
                task,
                if (unknown) GenerationTaskEntity.STATUS_UNKNOWN else GenerationTaskEntity.STATUS_FAILED,
                error.message ?: "生成失败"
            )
            return
        }
        finishTask(task, GenerationTaskEntity.STATUS_SUCCEEDED, null, entry.id)
    }

    private suspend fun finishTask(
        task: GenerationTaskEntity,
        status: String,
        message: String?,
        resultImageId: String? = null
    ) {
        val latest = taskStore.get(task.id) ?: return
        if (!latest.isActive) return
        taskStore.update(
            latest.copy(
                status = status,
                errorMessage = message,
                resultImageId = resultImageId ?: latest.resultImageId,
                updatedAt = System.currentTimeMillis()
            )
        )
        cleanupSource(task)
    }

    private suspend fun updateTransientError(task: GenerationTaskEntity, message: String?) {
        val latest = taskStore.get(task.id) ?: return
        if (latest.isActive) {
            taskStore.update(latest.copy(errorMessage = message, updatedAt = System.currentTimeMillis()))
        }
    }

    private fun recoveryCredentials(task: GenerationTaskEntity): ProviderCredentials? {
        if (task.providerId == Sub2ApiDefinition.ID &&
            task.credentialFingerprint != null &&
            task.credentialFingerprint != fingerprint(prefs.providerApiKey(task.providerId))
        ) {
            return null
        }
        return repository.taskCredentials(task.providerId, task.baseUrl)?.takeIf { it.apiKey.isNotBlank() }
    }

    private fun isTaskNotFound(error: Throwable): Boolean {
        if ((error as? Sub2ApiException)?.httpCode == 404) return true
        return (error as? ProviderException)?.code == "HTTP_404"
    }

    /** 仅在 Application.onCreate 调用一次：把上次进程遗留的非可恢复任务标记为中断。 */
    fun recoverInterruptedTasks(): Job = scope.launch {
        taskStore.getActive().forEach { task ->
            if (task.isRecoverable) {
                val job = scope.launch { pollAsyncTaskSafely(task) }
                if (jobs.putIfAbsent(task.id, job) == null) {
                    job.invokeOnCompletion { jobs.remove(task.id, job) }
                } else {
                    job.cancel()
                }
            } else {
                taskStore.update(
                    task.copy(
                        status = GenerationTaskEntity.STATUS_UNKNOWN,
                        errorMessage = "应用上次退出时任务尚未完成，远端结果未知；请勿立即重复生成",
                        updatedAt = System.currentTimeMillis()
                    )
                )
                cleanupSource(task)
            }
        }
    }

    /** 用户手动刷新时，只恢复有远端 ID 且当前没有执行协程的任务，不打断正在运行的任务。 */
    fun resumeRecoverableTasks(): Job = scope.launch {
        taskStore.getActive().filter { it.isRecoverable }.forEach { task ->
            val job = scope.launch { pollAsyncTaskSafely(task) }
            if (jobs.putIfAbsent(task.id, job) == null) {
                job.invokeOnCompletion { jobs.remove(task.id, job) }
            } else {
                job.cancel()
            }
        }
    }

    private suspend fun pollAsyncTaskSafely(task: GenerationTaskEntity) {
        try {
            pollAsyncTask(task)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            taskStore.get(task.id)?.takeIf { it.isActive }?.let {
                taskStore.update(it.copy(errorMessage = "恢复任务时发生错误：${e.message}", updatedAt = System.currentTimeMillis()))
            }
        }
    }

    suspend fun cancelTask(id: String) {
        jobs.remove(id)?.cancel()
        taskStore.get(id)?.takeIf { it.isActive }?.let { task ->
            taskStore.update(
                task.copy(
                    status = GenerationTaskEntity.STATUS_CANCELED,
                    errorMessage = "已停止本地任务；远端任务可能仍在执行",
                    updatedAt = System.currentTimeMillis()
                )
            )
            cleanupSource(task)
        }
    }

    suspend fun latestActiveTask(type: String): GenerationTaskEntity? = taskStore.getLatestActive(type)

    /** 配置保存/手动刷新时调用；不会发送有效生图请求，因此不会创建任务或产生图片费用。 */
    suspend fun detectSub2ApiCapability(): AsyncCapabilityDetection {
        val providerId = Sub2ApiDefinition.ID
        val apiKey = prefs.providerApiKey(providerId).trim()
        val baseUrl = prefs.providerBaseUrl(providerId).trim()
        val detection = if (apiKey.isBlank() || baseUrl.isBlank()) {
            AsyncCapabilityDetection(AsyncCapability.UNKNOWN, "请先保存 API Key 和服务地址")
        } else {
            detectSub2Api(apiKey, baseUrl)
        }
        prefs.setAsyncCapability(providerId, detection.capability)
        return detection
    }

    private suspend fun copySourceImage(uri: Uri, taskId: String): String = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "generation_task_inputs").apply { mkdirs() }
        val target = File(dir, "${taskId}.source")
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法打开原图")
        input.use { source -> target.outputStream().use { source.copyTo(it) } }
        target.absolutePath
    }

    private fun cleanupSource(task: GenerationTaskEntity) {
        task.sourceImagePath?.let { File(it).delete() }
    }

    private fun fingerprint(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    companion object {
        private const val DEFAULT_TASK_RETENTION_MILLIS = 24 * 60 * 60 * 1_000L
    }
}
