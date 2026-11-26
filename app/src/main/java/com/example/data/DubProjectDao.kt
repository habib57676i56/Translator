package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DubProjectDao {
    @Query("SELECT * FROM dub_projects ORDER BY createdAt DESC")
    fun getAllProjects(): Flow<List<DubProjectEntity>>

    @Query("SELECT * FROM dub_projects WHERE id = :id LIMIT 1")
    suspend fun getProjectById(id: Long): DubProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: DubProjectEntity): Long

    @Update
    suspend fun updateProject(project: DubProjectEntity)

    @Query("DELETE FROM dub_projects WHERE id = :id")
    suspend fun deleteProjectById(id: Long)
}
