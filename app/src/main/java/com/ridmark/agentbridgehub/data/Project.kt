package com.ridmark.agentbridgehub.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.Instant

@Entity(tableName = "projects")
data class Project(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val url: String,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

@Entity(tableName = "tasks")
data class Task(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: String,
    val taskId: String,
    val seqNum: Long = 0L,
    val status: String = "PENDING",
    val httpCode: Int = -1,
    val balanceUsd: Double = 0.0,
    val freeDailyRequests: Int = 20,
    val freeMonthlyCredits: Int = 50,
    val usedDailyRequests: Int = 0,
    val usedMonthlyCredits: Int = 0,
    val lastRefreshAt: Instant = Instant.now(),
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now(),
    val metadata: String? = null
)

@Entity(tableName = "messages")
data class Message(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: String,
    val taskId: String,
    val content: String,
    val timestamp: Instant = Instant.now(),
    val sender: String = "user"
)

@Entity(tableName = "agents")
data class AgentKey(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val agentId: String,
    val keyId: String,
    val projectId: String,
    val taskId: String,
    val status: String = "NEW"
)

@Entity(tableName = "provider_configs")
data class ProviderConfig(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val providerId: String,
    val config: String,
    val enabled: Boolean = false
)

@Entity(tableName = "memory_docs")
data class MemoryDoc(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val docId: String,
    val content: String,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

@Entity(tableName = "attached_files")
data class AttachedFile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val filePath: String,
    val filename: String,
    val size: Long,
    val mimeType: String,
    val isImage: Boolean = false
)

@Entity(tableName = "prompt_templates")
data class PromptTemplate(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val templateId: String,
    val promptText: String,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)

@Entity(tableName = "task_locks")
data class TaskLock(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val taskId: String,
    val lockedBy: String,
    val lockedAt: Instant = Instant.now()
)

@Entity(tableName = "bridge_configs")
data class BridgeConfig(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val bridgeId: String,
    val config: String,
    val enabled: Boolean = false
)

@Entity(tableName = "app_settings")
data class AppSettings(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val settingKey: String,
    val value: String,
    val type: String = "text"
)
@Entity(tableName = "task_locks")
data class TaskLock(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val taskId: String,
    val owner: String,
    val lockType: String = "task",
    val acquiredAt: Instant = Instant.now(),
    val expiresAt: Instant,
    val isActive: Boolean = true
)
