package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CallHistoryDao {
    @Query("SELECT * FROM call_history ORDER BY timestamp DESC")
    fun getAllLocalCalls(): Flow<List<CallRecord>>

    @Query("SELECT * FROM call_history ORDER BY timestamp DESC")
    suspend fun getAllLocalCallsOnce(): List<CallRecord>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCall(call: CallRecord)

    @Query("DELETE FROM call_history WHERE id = :id")
    suspend fun deleteCallById(id: Long)

    @Query("DELETE FROM call_history WHERE id IN (:ids)")
    suspend fun deleteCallsByIds(ids: List<Long>)

    @Query("DELETE FROM call_history")
    suspend fun clearAllLocalCalls()
}
