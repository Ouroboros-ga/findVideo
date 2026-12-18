package com.findvideo.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads WHERE status IN ('queued', 'running', 'failed') ORDER BY createdAt DESC")
    fun observeActiveAndFailed(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = 'completed' ORDER BY createdAt DESC")
    fun observeCompleted(): Flow<List<DownloadEntity>>

    @Query("SELECT COUNT(*) FROM downloads WHERE status = 'completed' AND isUnread = 1")
    fun observeUnreadCount(): Flow<Int>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun getById(id: Long): DownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DownloadEntity): Long

    @Query("UPDATE downloads SET status = :status, downloadedBytes = :downloaded, totalBytes = :total, speedBytesPerSec = :speed WHERE id = :id")
    suspend fun updateProgress(id: Long, status: String, downloaded: Long, total: Long, speed: Long)

    @Query("UPDATE downloads SET status = 'completed', localPath = :localPath, mediaStoreUri = :uri, filename = :filename, downloadedBytes = :bytes, totalBytes = :bytes, speedBytesPerSec = 0, isUnread = 1, errorMessage = NULL WHERE id = :id")
    suspend fun markCompleted(id: Long, localPath: String, uri: String?, filename: String, bytes: Long)

    @Query("UPDATE downloads SET status = :status, errorMessage = :error, speedBytesPerSec = 0 WHERE id = :id")
    suspend fun markFailedOrCancelled(id: Long, status: String, error: String?)

    @Query("UPDATE downloads SET isUnread = 0 WHERE status = 'completed' AND isUnread = 1")
    suspend fun clearAllUnread()

    @Query("UPDATE downloads SET isUnread = 0 WHERE id = :id")
    suspend fun markRead(id: Long)

    @Query("UPDATE downloads SET filename = :newFilename, localPath = :newPath WHERE id = :id")
    suspend fun updateFilenameAndPath(id: Long, newFilename: String, newPath: String)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: Long)
}
