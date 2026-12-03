package com.example.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.PrimaryKey

enum class CallType(val labelVi: String) {
    INCOMING("Gọi đến"),
    OUTGOING("Gọi đi"),
    MISSED("Cuộc gọi nhỡ"),
    REJECTED("Từ chối")
}

@Immutable
@Entity(tableName = "call_history")
data class CallRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val phoneNumber: String,
    val contactName: String?,
    val callType: CallType,
    val timestamp: Long,
    val durationSeconds: Long = 0L,
    val isFromSystemLog: Boolean = false,
    val simSlot: Int? = null,
    val simLabel: String? = null
)

@Immutable
data class ContactItem(
    val id: String,
    val name: String,
    val phoneNumber: String,
    val normalizedNumber: String,
    val t9Full: String,
    val t9Initials: String
)

@Immutable
data class T9MatchResult(
    val displayName: String?,
    val phoneNumber: String,
    val matchReason: String,
    val isFromContacts: Boolean
)
