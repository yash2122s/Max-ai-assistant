package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "guest_messages",
    indices = [
        Index(value = ["ownerKey", "conversationId", "timestamp"]),
        Index(value = ["expiresAt"])
    ]
)
data class GuestMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val ownerKey: String,
    val conversationId: String,
    val packageName: String,
    val senderDisplay: String,
    val role: String, // "guest" or "max"
    val text: String,
    val messageFingerprint: String,
    val timestamp: Long,
    val expiresAt: Long
)

@Entity(
    tableName = "guest_public_info",
    indices = [Index(value = ["ownerKey"])]
)
data class GuestPublicInfoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val ownerKey: String,
    val title: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "guest_reply_diagnostics",
    indices = [Index(value = ["ownerKey", "timestamp"])]
)
data class GuestReplyDiagnosticEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val ownerKey: String,
    val conversationId: String,
    val packageName: String,
    val senderDisplay: String,
    val mode: String,
    val deliveryStatus: String,
    val modelName: String? = null,
    val latencyMs: Long = 0L,
    val errorDetail: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)
