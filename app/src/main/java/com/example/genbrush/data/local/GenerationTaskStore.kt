package com.example.genbrush.data.local

import android.content.Context
import com.example.genbrush.data.local.db.AppDatabase
import com.example.genbrush.data.local.db.GenerationTaskDao
import com.example.genbrush.data.local.db.GenerationTaskEntity
import kotlinx.coroutines.flow.Flow

/** 任务持久化的唯一入口，屏蔽 Room 与进程重启恢复所需的生命周期。 */
class GenerationTaskStore(context: Context) {
    private val dao: GenerationTaskDao = AppDatabase.getInstance(context).generationTaskDao()

    suspend fun insert(task: GenerationTaskEntity): Long = dao.insert(task)
    suspend fun update(task: GenerationTaskEntity) = dao.update(task)
    suspend fun get(id: String): GenerationTaskEntity? = dao.getById(id)
    fun observe(id: String): Flow<GenerationTaskEntity?> = dao.observeById(id)
    fun observeRecent(): Flow<List<GenerationTaskEntity>> = dao.observeRecent()
    suspend fun getActive(): List<GenerationTaskEntity> = dao.getActive()
    suspend fun getLatestActive(type: String): GenerationTaskEntity? = dao.getLatestActive(type)
    suspend fun getAll(): List<GenerationTaskEntity> = dao.getAll()
    suspend fun deleteTerminalOlderThan(before: Long): Int = dao.deleteTerminalOlderThan(before)
}
