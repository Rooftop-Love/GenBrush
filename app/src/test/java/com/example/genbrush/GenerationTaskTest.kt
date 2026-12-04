package com.example.genbrush

import com.example.genbrush.data.local.PreferenceKeys
import com.example.genbrush.data.local.db.GenerationTaskEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationTaskTest {
    private fun task(
        status: String = GenerationTaskEntity.STATUS_RUNNING,
        isAsync: Boolean = true,
        remoteTaskId: String? = "remote-1"
    ) = GenerationTaskEntity(
        providerId = "sub2api",
        requestType = GenerationTaskEntity.TYPE_TEXT_TO_IMAGE,
        prompt = "a cat",
        model = "gpt-image-2",
        size = "1024*1024",
        isAsync = isAsync,
        status = status,
        remoteTaskId = remoteTaskId
    )

    @Test
    fun `只有持有远端 ID 的活动异步任务可恢复`() {
        assertTrue(task().isRecoverable)
        assertFalse(task(remoteTaskId = null).isRecoverable)
        assertFalse(task(isAsync = false).isRecoverable)
    }

    @Test
    fun `终态任务不再进入恢复轮询`() {
        assertFalse(task(status = GenerationTaskEntity.STATUS_SUCCEEDED).isRecoverable)
        assertFalse(task(status = GenerationTaskEntity.STATUS_UNKNOWN).isRecoverable)
        assertFalse(task(status = GenerationTaskEntity.STATUS_CANCELED).isRecoverable)
    }

    @Test
    fun `异步能力配置纳入提供商备份键`() {
        assertTrue(PreferenceKeys.isProviderScoped(PreferenceKeys.asyncCapabilityKey("sub2api")))
        assertTrue(PreferenceKeys.isProviderScoped(PreferenceKeys.asyncCapabilityCheckedKey("sub2api")))
    }
}
