package com.acgcompass.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.acgcompass.data.local.entity.TaskStopEntity
import kotlinx.coroutines.flow.Flow

/** 后台工作被系统停下的记录，只留最近 [KEEP] 条。 */
@Dao
abstract class TaskStopDao {
    @Query("SELECT * FROM task_stops ORDER BY stoppedAt DESC, id DESC LIMIT :limit")
    abstract fun observeRecent(limit: Int = KEEP): Flow<List<TaskStopEntity>>

    @Query("SELECT * FROM task_stops ORDER BY stoppedAt DESC, id DESC LIMIT :limit")
    abstract suspend fun recent(limit: Int = KEEP): List<TaskStopEntity>

    @Insert
    protected abstract suspend fun insert(stop: TaskStopEntity)

    @Query(
        "DELETE FROM task_stops WHERE id NOT IN " +
            "(SELECT id FROM task_stops ORDER BY stoppedAt DESC, id DESC LIMIT :keep)",
    )
    protected abstract suspend fun trim(keep: Int)

    /** 记一条，顺带删掉超出 [KEEP] 条的旧记录。 */
    @Transaction
    open suspend fun record(stop: TaskStopEntity) {
        insert(stop)
        trim(KEEP)
    }

    companion object {
        const val KEEP = 50
    }
}
