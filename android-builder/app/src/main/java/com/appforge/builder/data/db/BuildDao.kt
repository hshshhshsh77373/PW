package com.appforge.builder.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface BuildDao {
    @Query("SELECT * FROM build_records ORDER BY createdAt DESC")
    fun getAllBuilds(): Flow<List<BuildRecord>>

    @Query("SELECT * FROM build_records ORDER BY createdAt DESC LIMIT :limit")
    fun getRecentBuilds(limit: Int = 5): Flow<List<BuildRecord>>

    @Query("SELECT * FROM build_records WHERE id = :id")
    suspend fun getBuildById(id: Long): BuildRecord?

    @Query("SELECT * FROM build_records WHERE status = 'BUILDING' OR status = 'APPLYING' OR status = 'PENDING' ORDER BY createdAt DESC LIMIT 1")
    suspend fun getActiveBuild(): BuildRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: BuildRecord): Long

    @Update
    suspend fun update(record: BuildRecord)

    @Delete
    suspend fun delete(record: BuildRecord)

    @Query("DELETE FROM build_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM build_records")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM build_records")
    suspend fun getCount(): Int

    @Query("SELECT * FROM build_records WHERE status = :status ORDER BY createdAt DESC")
    fun getBuildsByStatus(status: BuildStatus): Flow<List<BuildRecord>>
}
