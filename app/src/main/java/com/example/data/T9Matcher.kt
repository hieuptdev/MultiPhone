package com.example.data

import java.text.Normalizer

object T9Matcher {
    fun normalizeVietnamese(input: String): String {
        var hasNonAscii = false
        for (i in input.indices) {
            if (input[i].code >= 128) {
                hasNonAscii = true
                break
            }
        }
        if (!hasNonAscii) return input.lowercase()

        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        return buildString(decomposed.length) {
            for (i in decomposed.indices) {
                val ch = decomposed[i]
                if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
                when (ch) {
                    'đ', 'Đ' -> append('d')
                    else -> append(ch.lowercaseChar())
                }
            }
        }
    }

    fun charToT9Digit(c: Char): Char? = when (c.lowercaseChar()) {
        'a', 'b', 'c' -> '2'
        'd', 'e', 'f' -> '3'
        'g', 'h', 'i' -> '4'
        'j', 'k', 'l' -> '5'
        'm', 'n', 'o' -> '6'
        'p', 'q', 'r', 's' -> '7'
        't', 'u', 'v' -> '8'
        'w', 'x', 'y', 'z' -> '9'
        in '0'..'9' -> c
        else -> null
    }

    fun nameToT9Full(name: String): String {
        val normalized = normalizeVietnamese(name)
        return normalizedToT9Full(normalized)
    }

    fun nameToT9Initials(name: String): String {
        val normalized = normalizeVietnamese(name)
        return normalizedToT9Initials(normalized)
    }

    private fun normalizedToT9Full(normalized: String): String {
        return buildString(normalized.length) {
            for (ch in normalized) {
                charToT9Digit(ch)?.let { append(it) }
            }
        }
    }

    private fun normalizedToT9Initials(normalized: String): String {
        return buildString(8) {
            var atWordStart = true
            for (ch in normalized) {
                if (ch.isWhitespace()) {
                    atWordStart = true
                } else if (atWordStart) {
                    charToT9Digit(ch)?.let { append(it) }
                    atWordStart = false
                }
            }
        }
    }

    fun normalizePhoneNumber(phone: String): String {
        return buildString(phone.length) {
            for (ch in phone) {
                if (ch.isDigit() || ch == '+' || ch == '*' || ch == '#') {
                    append(ch)
                }
            }
        }
    }

    fun formatPhoneNumber(raw: String): String {
        val digits = normalizePhoneNumber(raw)
        if (digits.startsWith("+84") && digits.length >= 11) {
            val rest = digits.removePrefix("+84")
            return "+84 ${rest.take(3)} ${rest.drop(3).take(3)} ${rest.drop(6)}".trim()
        }
        if (digits.startsWith("0") && (digits.length == 10 || digits.length == 11)) {
            return "${digits.substring(0, 4)} ${digits.substring(4, 7)} ${digits.substring(7)}"
        }
        return digits
    }

    fun search(
        query: String,
        contacts: List<ContactItem>,
        history: List<CallRecord>,
        limit: Int = 30
    ): List<T9MatchResult> {
        val cleanQuery = normalizePhoneNumber(query)
        if (cleanQuery.isEmpty()) return emptyList()

        val results = ArrayList<T9MatchResult>(limit)
        val seenNumbers = HashSet<String>(limit * 2)

        // 1. Search contacts by T9 name, T9 initials, or phone number (early-exit at limit)
        for (contact in contacts) {
            if (results.size >= limit) break
            if (!seenNumbers.add(contact.normalizedNumber)) continue
            val matchReason = when {
                contact.normalizedNumber.contains(cleanQuery) -> "Khớp số điện thoại"
                contact.t9Initials.startsWith(cleanQuery) -> "Khớp chữ cái đầu T9"
                contact.t9Full.contains(cleanQuery) -> "Khớp tên T9"
                else -> null
            }
            if (matchReason != null) {
                results.add(
                    T9MatchResult(
                        displayName = contact.name,
                        phoneNumber = contact.phoneNumber,
                        matchReason = matchReason,
                        isFromContacts = true
                    )
                )
            } else {
                seenNumbers.remove(contact.normalizedNumber)
            }
        }

        // 2. Search call history for numbers or names not already matched (early-exit at limit)
        for (record in history) {
            if (results.size >= limit) break
            val normNum = normalizePhoneNumber(record.phoneNumber)
            if (normNum in seenNumbers) continue
            val matchReason = if (normNum.contains(cleanQuery)) {
                "Lịch sử cuộc gọi"
            } else {
                val rawName = record.contactName
                if (rawName.isNullOrBlank()) {
                    null
                } else {
                    val normalizedName = normalizeVietnamese(rawName)
                    when {
                        normalizedToT9Initials(normalizedName).startsWith(cleanQuery) -> "Khớp tên lịch sử T9"
                        normalizedToT9Full(normalizedName).contains(cleanQuery) -> "Khớp tên lịch sử T9"
                        else -> null
                    }
                }
            }
            if (matchReason != null) {
                seenNumbers.add(normNum)
                results.add(
                    T9MatchResult(
                        displayName = record.contactName,
                        phoneNumber = record.phoneNumber,
                        matchReason = matchReason,
                        isFromContacts = false
                    )
                )
            }
        }

        return results
    }
}
