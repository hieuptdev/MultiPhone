package com.example.data

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.example.telecom.SimManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

class CallRepository(
    private val context: Context,
    private val callHistoryDao: CallHistoryDao
) {
    val localCalls: Flow<List<CallRecord>> = callHistoryDao.getAllLocalCalls()

    suspend fun recordOutgoingCall(
        phoneNumber: String,
        contactName: String?,
        simSlot: Int? = null,
        simLabel: String? = null
    ) {
        val cleaned = T9Matcher.normalizePhoneNumber(phoneNumber)
        if (cleaned.isEmpty()) return
        callHistoryDao.insertCall(
            CallRecord(
                phoneNumber = cleaned,
                contactName = contactName?.takeIf { it.isNotBlank() },
                callType = CallType.OUTGOING,
                timestamp = System.currentTimeMillis(),
                durationSeconds = 0L,
                isFromSystemLog = false,
                simSlot = simSlot,
                simLabel = simLabel
            )
        )
    }

    fun hasWriteCallLogPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CALL_LOG
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun deleteLocalCall(id: Long) {
        callHistoryDao.deleteCallById(id)
    }

    suspend fun deleteSingleCall(record: CallRecord): Boolean = withContext(Dispatchers.IO) {
        var deletedAny = false
        val targetNorm = T9Matcher.normalizePhoneNumber(record.phoneNumber)

        if (!record.isFromSystemLog) {
            callHistoryDao.deleteCallById(record.id)
            deletedAny = true
        } else if (hasWriteCallLogPermission()) {
            val systemId = -(record.id + 1000L)
            if (systemId >= 0L) {
                val rows = runCatching {
                    context.contentResolver.delete(
                        CallLog.Calls.CONTENT_URI,
                        "${CallLog.Calls._ID} = ?",
                        arrayOf(systemId.toString())
                    )
                }.getOrDefault(0)
                if (rows > 0) deletedAny = true
            }
            // Also clean up any matching local fallback call recorded within 15 seconds
            val matchingLocalIds = callHistoryDao.getAllLocalCallsOnce()
                .filter { local ->
                    T9Matcher.normalizePhoneNumber(local.phoneNumber) == targetNorm &&
                        kotlin.math.abs(local.timestamp - record.timestamp) <= 15_000L
                }
                .map { it.id }
            if (matchingLocalIds.isNotEmpty()) {
                callHistoryDao.deleteCallsByIds(matchingLocalIds)
                deletedAny = true
            }
        }
        deletedAny
    }

    suspend fun deleteAllCallsForPhoneNumber(phoneNumber: String): Int = withContext(Dispatchers.IO) {
        val targetNorm = T9Matcher.normalizePhoneNumber(phoneNumber)
        if (targetNorm.isEmpty()) return@withContext 0

        var deletedCount = 0

        // 1. Delete all matching local Room records
        val localMatches = callHistoryDao.getAllLocalCallsOnce()
            .filter { numbersMatch(it.phoneNumber, targetNorm) }
            .map { it.id }
        if (localMatches.isNotEmpty()) {
            callHistoryDao.deleteCallsByIds(localMatches)
            deletedCount += localMatches.size
        }

        // 2. Delete all matching Android system CallLog records using parameterized _ID batches
        if (hasWriteCallLogPermission()) {
            val systemIdsToDelete = mutableListOf<String>()
            runCatching {
                context.contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(CallLog.Calls._ID)
                    val numberIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                    while (cursor.moveToNext()) {
                        val rawNumber = if (numberIdx >= 0) cursor.getString(numberIdx).orEmpty() else ""
                        if (numbersMatch(rawNumber, targetNorm) && idIdx >= 0) {
                            systemIdsToDelete.add(cursor.getLong(idIdx).toString())
                        }
                    }
                }
            }

            if (systemIdsToDelete.isNotEmpty()) {
                systemIdsToDelete.chunked(50).forEach { batch ->
                    val placeholders = batch.joinToString(",") { "?" }
                    val rows = runCatching {
                        context.contentResolver.delete(
                            CallLog.Calls.CONTENT_URI,
                            "${CallLog.Calls._ID} IN ($placeholders)",
                            batch.toTypedArray()
                        )
                    }.getOrDefault(0)
                    deletedCount += rows
                }
            }
        }

        deletedCount
    }

    private fun numbersMatch(rawNumber: String, normalizedTarget: String): Boolean {
        return Companion.numbersMatch(rawNumber, normalizedTarget)
    }

    companion object {
        fun numbersMatch(first: String, second: String): Boolean {
            val normA = T9Matcher.normalizePhoneNumber(first)
            val normB = T9Matcher.normalizePhoneNumber(second)
            if (normA.isEmpty() || normB.isEmpty()) return false
            if (normA == normB) return true
            val localA = normA.removePrefix("+84").let { if (it.startsWith("0")) it else "0$it" }
            val localB = normB.removePrefix("+84").let { if (it.startsWith("0")) it else "0$it" }
            return localA == localB
        }
    }

    suspend fun clearLocalHistory() {
        callHistoryDao.clearAllLocalCalls()
    }

    suspend fun loadSystemCallLog(): List<CallRecord> = withContext(Dispatchers.IO) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALL_LOG
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return@withContext emptyList()

        val simLookup = SimManager.buildSimLookupTable(context)
        val result = mutableListOf<CallRecord>()
        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.PHONE_ACCOUNT_ID
        )

        runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CallLog.Calls._ID)
                val numberIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
                val durationIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)
                val accountIdIdx = cursor.getColumnIndex(CallLog.Calls.PHONE_ACCOUNT_ID)

                var count = 0
                while (cursor.moveToNext() && count < 1500) {
                    val number = if (numberIdx >= 0) cursor.getString(numberIdx).orEmpty() else ""
                    if (number.isBlank()) continue
                    val id = if (idIdx >= 0) cursor.getLong(idIdx) else count.toLong()
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val rawType = if (typeIdx >= 0) cursor.getInt(typeIdx) else CallLog.Calls.OUTGOING_TYPE
                    val date = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    val duration = if (durationIdx >= 0) cursor.getLong(durationIdx) else 0L
                    val rawAccountId = if (accountIdIdx >= 0) cursor.getString(accountIdIdx) else null
                    val simInfo = simLookup.resolve(rawAccountId)

                    val callType = when (rawType) {
                        CallLog.Calls.INCOMING_TYPE -> CallType.INCOMING
                        CallLog.Calls.OUTGOING_TYPE -> CallType.OUTGOING
                        CallLog.Calls.MISSED_TYPE -> CallType.MISSED
                        CallLog.Calls.REJECTED_TYPE,
                        CallLog.Calls.BLOCKED_TYPE -> CallType.REJECTED
                        else -> CallType.OUTGOING
                    }

                    result.add(
                        CallRecord(
                            id = -id - 1000L, // Negative ID distinguishes system CallLog entries
                            phoneNumber = number,
                            contactName = name?.takeIf { it.isNotBlank() },
                            callType = callType,
                            timestamp = date,
                            durationSeconds = duration,
                            isFromSystemLog = true,
                            simSlot = simInfo?.slotNumber,
                            simLabel = simInfo?.label
                        )
                    )
                    count++
                }
            }
        }
        result
    }

    /**
     * Ultra-fast targeted query of only the latest [limit] system calls (no SIM table IPC)
     * so missed/ended calls can be uploaded to other devices within ~1-2 seconds.
     */
    suspend fun loadRecentSystemCalls(limit: Int = 15): List<CallRecord> = withContext(Dispatchers.IO) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALL_LOG
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return@withContext emptyList()

        val result = ArrayList<CallRecord>(limit)
        val projection = arrayOf(
            CallLog.Calls._ID,
            CallLog.Calls.NUMBER,
            CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION
        )

        runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CallLog.Calls._ID)
                val numberIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
                val durationIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)

                var count = 0
                while (cursor.moveToNext() && count < limit) {
                    val number = if (numberIdx >= 0) cursor.getString(numberIdx).orEmpty() else ""
                    if (number.isBlank()) continue
                    val id = if (idIdx >= 0) cursor.getLong(idIdx) else count.toLong()
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val rawType = if (typeIdx >= 0) cursor.getInt(typeIdx) else CallLog.Calls.OUTGOING_TYPE
                    val date = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                    val duration = if (durationIdx >= 0) cursor.getLong(durationIdx) else 0L

                    val callType = when (rawType) {
                        CallLog.Calls.INCOMING_TYPE -> CallType.INCOMING
                        CallLog.Calls.OUTGOING_TYPE -> CallType.OUTGOING
                        CallLog.Calls.MISSED_TYPE -> CallType.MISSED
                        CallLog.Calls.REJECTED_TYPE,
                        CallLog.Calls.BLOCKED_TYPE -> CallType.REJECTED
                        else -> CallType.OUTGOING
                    }

                    result.add(
                        CallRecord(
                            id = -id - 1000L,
                            phoneNumber = number,
                            contactName = name?.takeIf { it.isNotBlank() },
                            callType = callType,
                            timestamp = date,
                            durationSeconds = duration,
                            isFromSystemLog = true
                        )
                    )
                    count++
                }
            }
        }
        result
    }

    suspend fun loadDeviceContacts(): List<ContactItem> = withContext(Dispatchers.IO) {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return@withContext emptyList()

        val contacts = mutableListOf<ContactItem>()
        val seen = mutableSetOf<String>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )

        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)

                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                    val rawNumber = if (numberIdx >= 0) cursor.getString(numberIdx).orEmpty() else ""
                    val normalized = T9Matcher.normalizePhoneNumber(rawNumber)
                    if (name.isBlank() || normalized.isEmpty()) continue

                    val key = "$name|$normalized"
                    if (!seen.add(key)) continue

                    val id = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else key
                    contacts.add(
                        ContactItem(
                            id = id,
                            name = name,
                            phoneNumber = rawNumber,
                            normalizedNumber = normalized,
                            t9Full = T9Matcher.nameToT9Full(name),
                            t9Initials = T9Matcher.nameToT9Initials(name)
                        )
                    )
                }
            }
        }
        contacts
    }

    suspend fun saveContact(name: String, phoneNumber: String): Boolean = withContext(Dispatchers.IO) {
        val trimmedName = name.trim()
        val trimmedPhone = phoneNumber.trim()
        if (trimmedName.isEmpty() || trimmedPhone.isEmpty()) return@withContext false

        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) return@withContext false

        val ops = ArrayList<ContentProviderOperation>().apply {
            add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build()
            )
            add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                    )
                    .withValue(
                        ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME,
                        trimmedName
                    )
                    .build()
            )
            add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, trimmedPhone)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                    )
                    .build()
            )
        }

        runCatching {
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            true
        }.getOrDefault(false)
    }
}
