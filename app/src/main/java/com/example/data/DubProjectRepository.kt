package com.example.data

import kotlinx.coroutines.flow.Flow

class DubProjectRepository(private val dao: DubProjectDao) {
    val allProjects: Flow<List<DubProjectEntity>> = dao.getAllProjects()

    suspend fun getById(id: Long): DubProjectEntity? = dao.getProjectById(id)

    suspend fun save(project: DubProjectEntity): Long = dao.insertProject(project)

    suspend fun update(project: DubProjectEntity) = dao.updateProject(project)

    suspend fun deleteById(id: Long) = dao.deleteProjectById(id)
}
