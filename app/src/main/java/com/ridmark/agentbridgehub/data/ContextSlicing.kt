package com.ridmark.agentbridgehub.data

/**
 * Slices application context into logical units (project, task, actor) for
 * isolated data access and to prevent cross-contamination between different
 * projects' keys/tasks/messages in the same app instance.
 */
data class SliceContext(
    val projectId: String?,
    val taskId: String?,
    val actorId: String? = null
)

/**
 * Provides context-slicing helpers to isolate data access per project/task/actor.
 */
object ContextSlicing {
    fun slice(projectId: String?, taskId: String? = null): SliceContext =
        SliceContext(projectId, taskId)
}