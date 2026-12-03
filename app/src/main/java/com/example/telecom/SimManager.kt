package com.example.telecom

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

data class SimAccountOption(
    val id: String,
    val label: String,
    val carrierName: String,
    val slotIndex: Int,
    val handle: PhoneAccountHandle
)

data class SimDisplayInfo(
    val slotNumber: Int,      // 1-based physical SIM slot (1 = SIM 1, 2 = SIM 2)
    val label: String,        // e.g. "SIM 1 • Viettel" or "SIM 1"
    val carrierName: String?
)

class SimLookupTable internal constructor(
    private val byExactId: Map<String, SimDisplayInfo>,
    private val byNormalizedIcc: Map<String, SimDisplayInfo>,
    private val orderedSlots: List<SimDisplayInfo>
) {
    fun resolve(rawAccountId: String?): SimDisplayInfo? {
        val raw = rawAccountId?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        // 1. Direct match by PhoneAccountHandle.id, subscriptionId, or raw iccId
        byExactId[raw]?.let { return it }

        // 2. Normalized ICCID match (some OEMs strip/append trailing 'F' or whitespace)
        val norm = normalizeSimKey(raw)
        if (norm.isNotEmpty()) {
            byNormalizedIcc[norm]?.let { return it }
            // Substring match for long ICCIDs wrapped inside OEM PhoneAccount IDs
            if (norm.length >= 10) {
                byNormalizedIcc.entries.firstOrNull { (k, _) ->
                    k.length >= 10 && (norm.contains(k) || k.contains(norm))
                }?.value?.let { return it }
            }
        }

        // 3. Fallback when OEM stores explicit 1-based slot number ("sim1"/"sim2")
        val lower = raw.lowercase()
        when {
            lower == "sim1" || lower == "sim 1" -> {
                return orderedSlots.firstOrNull { it.slotNumber == 1 }
                    ?: SimDisplayInfo(slotNumber = 1, label = "SIM 1", carrierName = null)
            }
            lower == "sim2" || lower == "sim 2" -> {
                return orderedSlots.firstOrNull { it.slotNumber == 2 }
                    ?: SimDisplayInfo(slotNumber = 2, label = "SIM 2", carrierName = null)
            }
        }

        return null
    }

    companion object {
        internal fun normalizeSimKey(raw: String): String {
            return raw.trim().uppercase().trimEnd('F')
        }
    }
}

object SimManager {
    private const val PREFS_NAME = "t9_dialer_sim_prefs"
    private const val KEY_DEFAULT_SIM_ID = "default_sim_id"

    private fun isGenericSimName(raw: String?, slotNum: Int): Boolean {
        val cleaned = raw?.trim()?.replace(Regex("\\s+"), " ") ?: return true
        if (cleaned.isEmpty()) return true
        val lower = cleaned.lowercase()
        if (lower == "sim $slotNum" || lower == "sim$slotNum" ||
            lower == "card $slotNum" || lower == "card$slotNum" ||
            lower == "slot $slotNum" || lower == "slot$slotNum" ||
            lower == "sub $slotNum" || lower == "sub$slotNum" ||
            lower == "sim" || lower == "card" || lower == "unknown" ||
            lower == "nhà mạng $slotNum" ||
            lower.contains("no service") ||
            lower.contains("không có dịch vụ") ||
            lower.contains("emergency") ||
            lower.contains("khẩn cấp")
        ) {
            return true
        }
        return false
    }

    private fun cleanCarrierCandidate(raw: CharSequence?, slotNum: Int): String? {
        val text = raw?.toString()?.trim()?.replace(Regex("\\s+"), " ") ?: return null
        return text.takeIf { !isGenericSimName(it, slotNum) }
    }

    @SuppressLint("MissingPermission")
    private fun querySubOperatorName(context: Context, subscriptionId: Int, slotNum: Int): String? {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return null
        val subTm = runCatching { tm.createForSubscriptionId(subscriptionId) }.getOrNull() ?: tm
        return cleanCarrierCandidate(runCatching { subTm.simOperatorName }.getOrNull(), slotNum)
            ?: cleanCarrierCandidate(runCatching { subTm.networkOperatorName }.getOrNull(), slotNum)
    }

    private fun pickBestCarrierName(
        context: Context,
        slotNum: Int,
        subscriptionId: Int?,
        carrierName: CharSequence?,
        displayName: CharSequence?,
        accountLabel: CharSequence? = null,
        shortDescription: CharSequence? = null
    ): String? {
        // Prefer real network carrier name first, then customized SIM display name, then Telecom account label, then TelephonyManager operator name
        return cleanCarrierCandidate(carrierName, slotNum)
            ?: cleanCarrierCandidate(displayName, slotNum)
            ?: cleanCarrierCandidate(accountLabel, slotNum)
            ?: cleanCarrierCandidate(shortDescription, slotNum)
            ?: subscriptionId?.let { querySubOperatorName(context, it, slotNum) }
    }

    private fun formatSimLabel(slotNum: Int, carrier: String?): String {
        return if (!carrier.isNullOrBlank()) "SIM $slotNum • $carrier" else "SIM $slotNum"
    }

    @SuppressLint("MissingPermission")
    fun getAvailableSims(context: Context): List<SimAccountOption> {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) return emptyList()

        val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return emptyList()
        val subManager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
        val activeSubs = runCatching { subManager?.activeSubscriptionInfoList.orEmpty() }
            .getOrDefault(emptyList())
            .filter { it.simSlotIndex >= 0 }
            .sortedBy { it.simSlotIndex }

        return runCatching {
            val handles = telecomManager.callCapablePhoneAccounts.orEmpty()
            if (handles.isEmpty()) return@runCatching emptyList()

            val mapped = handles.mapIndexedNotNull { index, handle ->
                val account = runCatching { telecomManager.getPhoneAccount(handle) }.getOrNull()
                val handleId = handle.id.trim()
                val normHandle = SimLookupTable.normalizeSimKey(handleId)

                // Match handle to an active physical SIM subscription
                var matchedSub = activeSubs.firstOrNull { sub ->
                    val subIdStr = sub.subscriptionId.toString()
                    val icc = runCatching { sub.iccId.orEmpty() }.getOrDefault("")
                    val normIcc = SimLookupTable.normalizeSimKey(icc)
                    handleId == subIdStr ||
                        (icc.isNotBlank() && (handleId.equals(icc, ignoreCase = true) ||
                            (normIcc.length >= 10 && normHandle.contains(normIcc))))
                }

                // Fallback pairing when OEM uses opaque handle IDs:
                // - If there is exactly 1 active SIM and 1 call-capable handle, pair them directly
                //   so a SIM inserted solely in Slot 2 is accurately detected as SIM 2.
                // - If counts match (e.g. 2 handles & 2 active SIMs), align by order.
                if (matchedSub == null && activeSubs.isNotEmpty()) {
                    if (activeSubs.size == 1 && handles.size == 1) {
                        matchedSub = activeSubs.first()
                    } else if (handles.size == activeSubs.size && index in activeSubs.indices) {
                        matchedSub = activeSubs[index]
                    }
                }

                // If the device reports active physical subscriptions and this handle does not belong
                // to any active SIM (e.g. an inactive slot or third-party VoIP account), skip it
                // once we already have handles matching active SIMs.
                val isSimAccount = matchedSub != null ||
                    activeSubs.isEmpty() ||
                    account?.hasCapabilities(android.telecom.PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION) == true
                if (!isSimAccount) return@mapIndexedNotNull null

                val resolvedSlotIndex = matchedSub?.simSlotIndex?.takeIf { it >= 0 } ?: index
                val slotNum = resolvedSlotIndex + 1
                val carrier = pickBestCarrierName(
                    context = context,
                    slotNum = slotNum,
                    subscriptionId = matchedSub?.subscriptionId,
                    carrierName = matchedSub?.carrierName,
                    displayName = matchedSub?.displayName,
                    accountLabel = account?.label,
                    shortDescription = account?.shortDescription
                )
                val label = formatSimLabel(slotNum, carrier)
                SimAccountOption(
                    id = handle.id,
                    label = label,
                    carrierName = carrier ?: "Nhà mạng $slotNum",
                    slotIndex = resolvedSlotIndex,
                    handle = handle
                )
            }

            // If active physical SIMs exist, keep only active slot entries and deduplicate by slotIndex
            val activeSlotSet = activeSubs.map { it.simSlotIndex }.toSet()
            val filtered = if (activeSlotSet.isNotEmpty()) {
                val onlyActive = mapped.filter { it.slotIndex in activeSlotSet }
                if (onlyActive.isNotEmpty()) onlyActive else mapped
            } else {
                mapped
            }

            filtered
                .distinctBy { it.slotIndex }
                .sortedBy { it.slotIndex }
        }.getOrDefault(emptyList())
    }

    @SuppressLint("MissingPermission")
    fun buildSimLookupTable(context: Context): SimLookupTable {
        val byExactId = HashMap<String, SimDisplayInfo>()
        val byNormalizedIcc = HashMap<String, SimDisplayInfo>()
        val orderedSlots = ArrayList<SimDisplayInfo>(2)

        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED

        if (hasPerm) {
            val subManager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            val activeSubs = runCatching { subManager?.activeSubscriptionInfoList.orEmpty() }.getOrDefault(emptyList())

            for (sub in activeSubs.sortedBy { it.simSlotIndex }) {
                val slotNum = (sub.simSlotIndex.takeIf { it >= 0 } ?: orderedSlots.size) + 1
                val carrier = pickBestCarrierName(
                    context = context,
                    slotNum = slotNum,
                    subscriptionId = sub.subscriptionId,
                    carrierName = sub.carrierName,
                    displayName = sub.displayName
                )
                val info = SimDisplayInfo(
                    slotNumber = slotNum,
                    label = formatSimLabel(slotNum, carrier),
                    carrierName = carrier
                )
                orderedSlots.add(info)
                byExactId[sub.subscriptionId.toString()] = info
                val icc = runCatching { sub.iccId.orEmpty() }.getOrDefault("")
                if (icc.isNotBlank()) {
                    byExactId[icc] = info
                    val normIcc = SimLookupTable.normalizeSimKey(icc)
                    if (normIcc.isNotEmpty()) {
                        byNormalizedIcc[normIcc] = info
                    }
                }
            }

            // Also map Telecom PhoneAccountHandle IDs to their corresponding physical SIM slots
            val sims = getAvailableSims(context)
            for (sim in sims) {
                val slotNum = sim.slotIndex + 1
                val simCarrier = cleanCarrierCandidate(sim.carrierName, slotNum)
                val existingIdx = orderedSlots.indexOfFirst { it.slotNumber == slotNum }
                val info = if (existingIdx >= 0) {
                    val existing = orderedSlots[existingIdx]
                    if (existing.carrierName.isNullOrBlank() && !simCarrier.isNullOrBlank()) {
                        val upgraded = SimDisplayInfo(
                            slotNumber = slotNum,
                            label = formatSimLabel(slotNum, simCarrier),
                            carrierName = simCarrier
                        )
                        orderedSlots[existingIdx] = upgraded
                        // Refresh already-registered IDs for this slot so they get the carrier name too
                        byExactId.entries.forEach { entry ->
                            if (entry.value.slotNumber == slotNum && entry.value.carrierName.isNullOrBlank()) {
                                entry.setValue(upgraded)
                            }
                        }
                        byNormalizedIcc.entries.forEach { entry ->
                            if (entry.value.slotNumber == slotNum && entry.value.carrierName.isNullOrBlank()) {
                                entry.setValue(upgraded)
                            }
                        }
                        upgraded
                    } else {
                        existing
                    }
                } else {
                    SimDisplayInfo(
                        slotNumber = slotNum,
                        label = formatSimLabel(slotNum, simCarrier),
                        carrierName = simCarrier
                    ).also { orderedSlots.add(it) }
                }

                val handleId = sim.id.trim()
                if (handleId.isNotEmpty()) {
                    byExactId[handleId] = info
                    val norm = SimLookupTable.normalizeSimKey(handleId)
                    if (norm.isNotEmpty()) {
                        byNormalizedIcc.putIfAbsent(norm, info)
                    }
                }
            }
        }

        return SimLookupTable(
            byExactId = byExactId,
            byNormalizedIcc = byNormalizedIcc,
            orderedSlots = orderedSlots.distinctBy { it.slotNumber }.sortedBy { it.slotNumber }
        )
    }

    fun resolveSimInfoForHandle(context: Context, handle: PhoneAccountHandle?): SimDisplayInfo? {
        if (handle == null) return null
        val sims = getAvailableSims(context)
        val matched = sims.firstOrNull { it.handle == handle || it.id == handle.id }
        if (matched != null) {
            return SimDisplayInfo(
                slotNumber = matched.slotIndex + 1,
                label = matched.label,
                carrierName = matched.carrierName
            )
        }
        return buildSimLookupTable(context).resolve(handle.id)
    }

    fun getSavedDefaultSimId(context: Context): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_DEFAULT_SIM_ID, null)
    }

    fun setDefaultSimId(context: Context, simId: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_DEFAULT_SIM_ID, simId).apply()
    }

    fun getSelectedSim(context: Context): SimAccountOption? {
        val sims = getAvailableSims(context)
        if (sims.isEmpty()) return null
        val savedId = getSavedDefaultSimId(context)
        return sims.firstOrNull { it.id == savedId } ?: sims.first()
    }

    fun getSelectedPhoneAccountHandle(context: Context): PhoneAccountHandle? {
        return getSelectedSim(context)?.handle
    }

    /**
     * Validates a possibly cached PhoneAccountHandle against the live Telecom accounts
     * so placing a call after the app has been idle never passes a stale handle.
     */
    fun resolveFreshPhoneAccountHandle(
        context: Context,
        preferredHandle: PhoneAccountHandle?
    ): PhoneAccountHandle? {
        val liveSims = getAvailableSims(context)
        if (liveSims.isEmpty()) return null
        if (preferredHandle != null) {
            liveSims.firstOrNull { it.handle == preferredHandle || it.id == preferredHandle.id }?.let {
                return it.handle
            }
        }
        val savedId = getSavedDefaultSimId(context)
        return liveSims.firstOrNull { it.id == savedId }?.handle ?: liveSims.first().handle
    }
}
