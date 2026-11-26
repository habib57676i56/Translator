package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DubProjectDao {
    @Query("SELECT * FROM dub_projects ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DubProjectEntity>>

    @Query("SELECT * FROM dub_projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DubProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: DubProjectEntity): Long

    @Query("DELETE FROM dub_projects WHERE id = :id")
    suspend fun deleteById(id: Long)
}
