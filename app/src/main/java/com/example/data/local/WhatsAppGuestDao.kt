package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class GuestConversationSummary(
    val conversationId: String,
    val packageName: String,
    val senderDisplay: String,
    val lastTimestamp: Long,
    val messageCount: Int
)

@Dao
interface WhatsAppGuestDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(msg: GuestMessageEntity): Long

    @Query("""
        SELECT * FROM (
            SELECT * FROM guest_messages
            WHERE ownerKey = :ownerKey AND conversationId = :conversationId
            ORDER BY timestamp DESC, id DESC
            LIMIT :limit
        ) ORDER BY timestamp ASC, id ASC
    """)
    suspend fun getRecentMessages(ownerKey: String, conversationId: String, limit: Int = 20): List<GuestMessageEntity>

    @Query("""
        SELECT COUNT(*) FROM guest_messages
        WHERE ownerKey = :ownerKey AND conversationId = :conversationId
          AND role = 'max' AND timestamp >= :sinceMs
    """)
    suspend fun countRepliesSince(ownerKey: String, conversationId: String, sinceMs: Long): Int

    @Query("""
        SELECT COUNT(*) FROM guest_messages
        WHERE ownerKey = :ownerKey AND role = 'max' AND timestamp >= :sinceMs
    """)
    suspend fun countAllRepliesSince(ownerKey: String, sinceMs: Long): Int

    @Query("""
        SELECT conversationId, MAX(packageName) AS packageName, MAX(senderDisplay) AS senderDisplay,
               MAX(timestamp) AS lastTimestamp, COUNT(*) AS messageCount
        FROM guest_messages
        WHERE ownerKey = :ownerKey
        GROUP BY conversationId
        ORDER BY lastTimestamp DESC
    """)
    fun observeConversations(ownerKey: String): Flow<List<GuestConversationSummary>>

    @Query("""
        SELECT conversationId, MAX(packageName) AS packageName, MAX(senderDisplay) AS senderDisplay,
               MAX(timestamp) AS lastTimestamp, COUNT(*) AS messageCount
        FROM guest_messages
        WHERE ownerKey = :ownerKey AND timestamp >= :sinceMs
        GROUP BY conversationId
        ORDER BY lastTimestamp DESC
        LIMIT :limit
    """)
    suspend fun getRecentConversationsSince(ownerKey: String, sinceMs: Long, limit: Int = 20): List<GuestConversationSummary>

    @Query("SELECT * FROM guest_reply_diagnostics WHERE ownerKey = :ownerKey ORDER BY timestamp DESC, id DESC LIMIT :limit")
    suspend fun getRecentDiagnostics(ownerKey: String, limit: Int = 20): List<GuestReplyDiagnosticEntity>

    @Query("DELETE FROM guest_messages WHERE ownerKey = :ownerKey AND conversationId = :conversationId")
    suspend fun clearConversation(ownerKey: String, conversationId: String)

    @Query("DELETE FROM guest_messages WHERE ownerKey = :ownerKey")
    suspend fun clearAllConversations(ownerKey: String)

    @Query("DELETE FROM guest_messages WHERE expiresAt > 0 AND expiresAt < :nowMs")
    suspend fun deleteExpiredMessages(nowMs: Long)

    // Public Info ("Information MAX Can Share")
    @Query("SELECT * FROM guest_public_info WHERE ownerKey = :ownerKey ORDER BY updatedAt DESC, id DESC")
    fun observePublicInfo(ownerKey: String): Flow<List<GuestPublicInfoEntity>>

    @Query("SELECT * FROM guest_public_info WHERE ownerKey = :ownerKey ORDER BY updatedAt DESC, id DESC")
    suspend fun getPublicInfo(ownerKey: String): List<GuestPublicInfoEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPublicInfo(entry: GuestPublicInfoEntity): Long

    @Query("DELETE FROM guest_public_info WHERE ownerKey = :ownerKey AND id = :id")
    suspend fun deletePublicInfo(ownerKey: String, id: Long)

    // Diagnostics & Reply History
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDiagnostic(entry: GuestReplyDiagnosticEntity): Long

    @Query("SELECT * FROM guest_reply_diagnostics WHERE ownerKey = :ownerKey ORDER BY timestamp DESC, id DESC LIMIT :limit")
    fun observeDiagnostics(ownerKey: String, limit: Int = 40): Flow<List<GuestReplyDiagnosticEntity>>

    @Query("DELETE FROM guest_reply_diagnostics WHERE ownerKey = :ownerKey")
    suspend fun clearDiagnostics(ownerKey: String)
}
