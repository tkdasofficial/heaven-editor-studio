package com.heaven.editor.studio.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects WHERE isArchived = 0 ORDER BY modifiedAt DESC")
    fun observeActiveProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT id FROM projects WHERE isArchived = 0 ORDER BY modifiedAt DESC")
    fun observeActiveProjectIds(): Flow<List<String>>

    @Query("SELECT * FROM projects WHERE isArchived = 1 ORDER BY modifiedAt DESC")
    fun observeArchivedProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT id FROM projects WHERE isArchived = 1 ORDER BY modifiedAt DESC")
    fun observeArchivedProjectIds(): Flow<List<String>>

    @Query("SELECT * FROM projects")
    fun observeAllProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProjectEntity?

    @Query("SELECT * FROM projects WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun findByName(name: String): ProjectEntity?

    @Query("SELECT id FROM projects WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun findIdByName(name: String): String?

    @Query("SELECT * FROM projects WHERE recoveryJson IS NOT NULL ORDER BY recoveryTimestamp DESC")
    suspend fun getProjectsWithRecovery(): List<ProjectEntity>

    @Query("SELECT id FROM projects WHERE recoveryJson IS NOT NULL ORDER BY recoveryTimestamp DESC")
    suspend fun getProjectIdsWithRecovery(): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ProjectEntity)

    @Query("UPDATE projects SET lastOpenedAt = :lastOpenedAt WHERE id = :id")
    suspend fun updateLastOpenedAt(id: String, lastOpenedAt: Long)

    @Query("UPDATE projects SET isArchived = :archived, modifiedAt = :modifiedAt WHERE id = :id")
    suspend fun setArchived(id: String, archived: Boolean, modifiedAt: Long)

    @Query("UPDATE projects SET recoveryJson = :recoveryJson, recoveryTimestamp = :timestamp WHERE id = :id")
    suspend fun updateRecovery(id: String, recoveryJson: String?, timestamp: Long?)

    @Query("UPDATE projects SET recoveryJson = NULL, recoveryTimestamp = NULL WHERE id = :id")
    suspend fun clearRecoveryById(id: String)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteById(id: String)
}
