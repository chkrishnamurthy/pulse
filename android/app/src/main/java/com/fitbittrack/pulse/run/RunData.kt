package com.fitbittrack.pulse.run

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/*
 * Runs and walks live in the training database: the only copy there is, never erased by signing out.
 * A session is one row of totals, plus everything the sensors said, in chunks (see RunCodec).
 */

/** Open: being recorded, or finished and waiting for Save. */
enum class RunRowState { Open, Saved }

@Serializable
@Entity(tableName = "run")
data class RunEntity(
    @PrimaryKey val id: String,
    val kind: RunKind,
    val state: RunRowState,
    /** The phone's clock at the start, for the date in the history. Never used for counting. */
    val startMs: Long,
    val zone: String,
    val date: String,
    /** [RunConfig] as JSON, so the session is counted the same way when it is played back. */
    val config: String,
    val title: String = "",
    val note: String = "",
    /** 0 = not said, then 1 (easy) to 4 (too hard). */
    val feeling: Int = 0,
    /** Session time of the newest saved event. */
    val lastT: Long = 0,
    // The totals, filled in on Save.
    val movingMs: Long = 0,
    val elapsedMs: Long = 0,
    val meters: Double? = null,
    /** What the treadmill showed, if the user typed it. */
    val treadmillMeters: Double? = null,
    val steps: Long = 0,
    val avgBpm: Int? = null,
    val maxBpm: Int? = null,
    val recovery: Int? = null,
    val calories: Double? = null,
    val climbMeters: Double = 0.0,
    val fast1kMs: Long? = null,
    val fast5kMs: Long? = null,
    val changedMs: Long = 0,
) {
    val endMs: Long get() = startMs + elapsedMs
}

@Serializable
@Entity(tableName = "run_chunk", primaryKeys = ["runId", "seq"])
data class RunChunkEntity(val runId: String, val seq: Int, val data: String)

@Dao
abstract class RunDao {
    @Query("SELECT * FROM run WHERE state = 'Open' ORDER BY startMs DESC LIMIT 1") abstract fun openRun(): Flow<RunEntity?>
    @Query("SELECT * FROM run WHERE state = 'Open' ORDER BY startMs DESC LIMIT 1") abstract suspend fun openRunNow(): RunEntity?
    @Query("SELECT * FROM run WHERE state = 'Saved' ORDER BY startMs DESC") abstract fun saved(): Flow<List<RunEntity>>
    @Query("SELECT * FROM run WHERE id = :id") abstract suspend fun run(id: String): RunEntity?
    @Query("SELECT * FROM run WHERE id = :id") abstract fun runFlow(id: String): Flow<RunEntity?>
    @Insert abstract suspend fun insert(row: RunEntity)
    @Update abstract suspend fun update(row: RunEntity)
    @Query("UPDATE run SET lastT = MAX(lastT, :lastT) WHERE id = :id") abstract suspend fun setLastT(id: String, lastT: Long)
    @Query("DELETE FROM run WHERE id = :id") abstract suspend fun deleteRow(id: String)

    @Query("SELECT * FROM run_chunk WHERE runId = :id ORDER BY seq") abstract suspend fun chunks(id: String): List<RunChunkEntity>
    @Query("SELECT COALESCE(MAX(seq), -1) FROM run_chunk WHERE runId = :id") abstract suspend fun lastSeq(id: String): Int
    @Insert abstract suspend fun insertChunk(row: RunChunkEntity)
    @Query("DELETE FROM run_chunk WHERE runId = :id") abstract suspend fun deleteChunks(id: String)

    /** One write for the events and how far they go, so the two never disagree. */
    @Transaction
    open suspend fun append(id: String, data: String, lastT: Long) {
        // A run that was deleted meanwhile must not leave a chunk behind.
        if (run(id) == null) return
        insertChunk(RunChunkEntity(id, lastSeq(id) + 1, data))
        setLastT(id, lastT)
    }

    @Transaction
    open suspend fun delete(id: String) {
        deleteChunks(id)
        deleteRow(id)
    }
}
