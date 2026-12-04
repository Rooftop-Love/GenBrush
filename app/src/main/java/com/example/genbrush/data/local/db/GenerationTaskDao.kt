package com.example.genbrush.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface GenerationTaskDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: GenerationTaskEntity): Long

    @Update
    suspend fun update(entity: GenerationTaskEntity)

    @Query("SELECT * FROM generation_tasks WHERE id = :id")
    suspend fun getById(id: String): GenerationTaskEntity?

    @Query("SELECT * FROM generation_tasks WHERE id = :id")
    fun observeById(id: String): Flow<GenerationTaskEntity?>

    @Query("SELECT * FROM generation_tasks ORDER BY createdAt DESC LIMIT 200")
    fun observeRecent(): Flow<List<GenerationTaskEntity>>

    @Query("SELECT * FROM generation_tasks ORDER BY createdAt DESC")
    suspend fun getAll(): List<GenerationTaskEntity>

    @Query("SELECT * FROM generation_tasks WHERE status IN ('SUBMITTING', 'RUNNING') ORDER BY createdAt ASC")
    suspend fun getActive(): List<GenerationTaskEntity>

    @Query("SELECT * FROM generation_tasks WHERE requestType = :type AND status IN ('SUBMITTING', 'RUNNING') ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestActive(type: String): GenerationTaskEntity?

    @Query("DELETE FROM generation_tasks WHERE status IN ('SUCCEEDED', 'FAILED', 'CANCELED', 'INTERRUPTED', 'UNKNOWN') AND updatedAt < :before")
    suspend fun deleteTerminalOlderThan(before: Long): Int
}
