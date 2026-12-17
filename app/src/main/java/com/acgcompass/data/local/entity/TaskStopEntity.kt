package com.acgcompass.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 后台工作被系统停下的一条记录（只留最近几十条）：哪个工作（[worker] 存 `BackgroundWorker.key`）、
 * WorkManager 给的停止原因代码、什么时候。只记这些，不记任务内容。
 */
@Entity(tableName = "task_stops", indices = [Index("stoppedAt")])
data class TaskStopEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val worker: String,
    val reasonCode: Int,
    val stoppedAt: Long,
)
