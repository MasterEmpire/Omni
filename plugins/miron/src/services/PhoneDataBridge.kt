package com.omni.plugin.miron.services

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import android.util.Base64
import com.omni.hub.api.HostBridge
import com.omni.hub.api.NotificationDispatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PhoneDataBridge {

    private val isoFmt = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    }

    private fun fmtDate(ms: Long): String = isoFmt.get()?.format(Date(ms)) ?: ms.toString()

    private fun normalizeDigits(raw: String): String = raw.filter { it.isDigit() }

    private fun buildPhoneToNameCache(context: Context, bridge: HostBridge): Map<String, String> {
        if (!bridge.hasPermission(Manifest.permission.READ_CONTACTS)) return emptyMap()
        val map = HashMap<String, String>()
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )?.use { c ->
                val idxName = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val idxNum = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (c.moveToNext()) {
                    val name = if (idxName >= 0) c.getString(idxName).orEmpty() else ""
                    val num = if (idxNum >= 0) c.getString(idxNum).orEmpty() else ""
                    val digits = normalizeDigits(num)
                    if (name.isNotBlank() && digits.length >= 6) {
                        map[digits.takeLast(9)] = name
                    }
                }
            }
        } catch (_: Exception) {}
        return map
    }

    private fun resolveContactNumber(context: Context, bridge: HostBridge, nameOrPhone: String): String {
        val trimmed = nameOrPhone.trim()
        if (trimmed.isEmpty()) return ""
        val digits = normalizeDigits(trimmed)
        if (digits.length >= 3 && trimmed.all { it.isDigit() || it in "+- ()#" }) {
            return trimmed
        }
        if (!bridge.hasPermission(Manifest.permission.READ_CONTACTS)) return trimmed
        try {
            val q = trimmed.lowercase()
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )?.use { c ->
                val idxName = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val idxNum = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (c.moveToNext()) {
                    val name = if (idxName >= 0) c.getString(idxName).orEmpty() else ""
                    val num = if (idxNum >= 0) c.getString(idxNum).orEmpty() else ""
                    if (name.lowercase().contains(q) && num.isNotBlank()) {
                        return num
                    }
                }
            }
        } catch (_: Exception) {}
        return trimmed
    }

    fun querySms(
        context: Context,
        bridge: HostBridge,
        folder: String = "all",
        query: String = "",
        sender: String = "",
        unreadOnly: Boolean = false,
        daysAgo: Int = 0,
        limit: Int = 35
    ): String {
        if (!bridge.hasPermission(Manifest.permission.READ_SMS)) {
            bridge.requestPermission(Manifest.permission.READ_SMS) {}
            return JSONObject()
                .put("error", "Missing READ_SMS permission. A permission prompt was triggered—ask the user to tap Allow and retry.")
                .toString()
        }

        val uri = when (folder.lowercase()) {
            "inbox" -> Telephony.Sms.Inbox.CONTENT_URI
            "sent" -> Telephony.Sms.Sent.CONTENT_URI
            else -> Telephony.Sms.CONTENT_URI
        }

        val minTs = if (daysAgo > 0) System.currentTimeMillis() - daysAgo * 86_400_000L else 0L
        val qBody = query.trim().lowercase()
        val qSender = sender.trim().lowercase()
        val maxItems = limit.coerceIn(1, 500)
        val contactNames = buildPhoneToNameCache(context, bridge)

        val rows = JSONArray()
        var totalScanned = 0

        try {
            val selection = if (minTs > 0) "${Telephony.Sms.DATE} >= ?" else null
            val selArgs = if (minTs > 0) arrayOf(minTs.toString()) else null
            context.contentResolver.query(
                uri,
                arrayOf(
                    Telephony.Sms._ID,
                    Telephony.Sms.ADDRESS,
                    Telephony.Sms.BODY,
                    Telephony.Sms.DATE,
                    Telephony.Sms.TYPE,
                    Telephony.Sms.READ
                ),
                selection,
                selArgs,
                "${Telephony.Sms.DATE} DESC"
            )?.use { c ->
                val idxAddr = c.getColumnIndex(Telephony.Sms.ADDRESS)
                val idxBody = c.getColumnIndex(Telephony.Sms.BODY)
                val idxDate = c.getColumnIndex(Telephony.Sms.DATE)
                val idxType = c.getColumnIndex(Telephony.Sms.TYPE)
                val idxRead = c.getColumnIndex(Telephony.Sms.READ)

                while (c.moveToNext() && totalScanned < 2000) {
                    totalScanned++
                    val addr = if (idxAddr >= 0) c.getString(idxAddr).orEmpty() else ""
                    val body = if (idxBody >= 0) c.getString(idxBody).orEmpty() else ""
                    val ts = if (idxDate >= 0) c.getLong(idxDate) else 0L
                    val typeInt = if (idxType >= 0) c.getInt(idxType) else 1
                    val isRead = if (idxRead >= 0) c.getInt(idxRead) == 1 else true

                    if (unreadOnly && isRead) continue
                    val digits = normalizeDigits(addr)
                    val resolvedName = if (digits.length >= 6) contactNames[digits.takeLast(9)].orEmpty() else ""

                    if (qSender.isNotEmpty() && !addr.lowercase().contains(qSender) && !resolvedName.lowercase().contains(qSender)) {
                        continue
                    }
                    if (qBody.isNotEmpty() && !body.lowercase().contains(qBody) && !addr.lowercase().contains(qBody) && !resolvedName.lowercase().contains(qBody)) {
                        continue
                    }

                    val typeLabel = when (typeInt) {
                        Telephony.Sms.MESSAGE_TYPE_INBOX -> "INBOX"
                        Telephony.Sms.MESSAGE_TYPE_SENT -> "SENT"
                        Telephony.Sms.MESSAGE_TYPE_DRAFT -> "DRAFT"
                        else -> "OTHER"
                    }

                    rows.put(JSONObject().apply {
                        put("address", addr)
                        if (resolvedName.isNotBlank()) put("name", resolvedName)
                        put("body", body)
                        put("type", typeLabel)
                        put("read", isRead)
                        put("ts", ts)
                        put("date_iso", fmtDate(ts))
                    })
                    if (rows.length() >= maxItems) break
                }
            }
        } catch (e: Exception) {
            return JSONObject().put("error", "SMS query failed: ${e.message}").toString()
        }

        return JSONObject()
            .put("returned", rows.length())
            .put("messages", rows)
            .toString()
    }

    fun sendSms(context: Context, bridge: HostBridge, to: String, message: String, direct: Boolean): String {
        val resolvedNumber = resolveContactNumber(context, bridge, to)
        if (resolvedNumber.isBlank() || message.isBlank()) {
            return JSONObject().put("error", "Recipient ('to') and 'message' are required").toString()
        }

        if (direct) {
            if (!bridge.hasPermission(Manifest.permission.SEND_SMS)) {
                bridge.requestPermission(Manifest.permission.SEND_SMS) {}
                return JSONObject()
                    .put("error", "Missing SEND_SMS permission. Prompt triggered—ask user to Allow, or call with direct=false to open SMS app.")
                    .toString()
            }
            return try {
                val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                val parts = smsManager.divideMessage(message)
                if (parts.size > 1) {
                    smsManager.sendMultipartTextMessage(resolvedNumber, null, parts, null, null)
                } else {
                    smsManager.sendTextMessage(resolvedNumber, null, message, null, null)
                }
                JSONObject()
                    .put("status", "sent_directly")
                    .put("to", resolvedNumber)
                    .put("parts", parts.size)
                    .toString()
            } catch (e: Exception) {
                JSONObject().put("error", "Direct SMS failed: ${e.message}").toString()
            }
        }

        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(resolvedNumber)}")).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            JSONObject().put("status", "opened_sms_composer").put("to", resolvedNumber).toString()
        } catch (e: Exception) {
            JSONObject().put("error", "Failed opening SMS app: ${e.message}").toString()
        }
    }

    fun queryCallLogs(
        context: Context,
        bridge: HostBridge,
        callType: String = "all",
        query: String = "",
        daysAgo: Int = 0,
        minDurationSec: Int = 0,
        limit: Int = 40
    ): String {
        if (!bridge.hasPermission(Manifest.permission.READ_CALL_LOG)) {
            bridge.requestPermission(Manifest.permission.READ_CALL_LOG) {}
            return JSONObject()
                .put("error", "Missing READ_CALL_LOG permission. Permission dialog opened—ask user to Allow and retry.")
                .toString()
        }

        val minTs = if (daysAgo > 0) System.currentTimeMillis() - daysAgo * 86_400_000L else 0L
        val q = query.trim().lowercase()
        val typeFilter = callType.trim().lowercase()
        val maxItems = limit.coerceIn(1, 500)
        val contactNames = buildPhoneToNameCache(context, bridge)

        val rows = JSONArray()
        var totalTalkSec = 0L
        var missedCount = 0

        try {
            val selection = if (minTs > 0) "${CallLog.Calls.DATE} >= ?" else null
            val selArgs = if (minTs > 0) arrayOf(minTs.toString()) else null

            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.CACHED_NAME,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DATE,
                    CallLog.Calls.DURATION
                ),
                selection,
                selArgs,
                "${CallLog.Calls.DATE} DESC"
            )?.use { c ->
                val idxNum = c.getColumnIndex(CallLog.Calls.NUMBER)
                val idxName = c.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val idxType = c.getColumnIndex(CallLog.Calls.TYPE)
                val idxDate = c.getColumnIndex(CallLog.Calls.DATE)
                val idxDur = c.getColumnIndex(CallLog.Calls.DURATION)

                var scanned = 0
                while (c.moveToNext() && scanned < 2000) {
                    scanned++
                    val num = if (idxNum >= 0) c.getString(idxNum).orEmpty() else ""
                    val rawName = if (idxName >= 0) c.getString(idxName).orEmpty() else ""
                    val digits = normalizeDigits(num)
                    val name = rawName.ifBlank {
                        if (digits.length >= 6) contactNames[digits.takeLast(9)].orEmpty() else ""
                    }
                    val tInt = if (idxType >= 0) c.getInt(idxType) else 0
                    val ts = if (idxDate >= 0) c.getLong(idxDate) else 0L
                    val dur = if (idxDur >= 0) c.getLong(idxDur) else 0L

                    val tStr = when (tInt) {
                        CallLog.Calls.INCOMING_TYPE -> "INCOMING"
                        CallLog.Calls.OUTGOING_TYPE -> "OUTGOING"
                        CallLog.Calls.MISSED_TYPE -> "MISSED"
                        CallLog.Calls.REJECTED_TYPE -> "REJECTED"
                        CallLog.Calls.VOICEMAIL_TYPE -> "VOICEMAIL"
                        else -> "OTHER"
                    }

                    if (typeFilter.isNotEmpty() && typeFilter != "all" && !tStr.lowercase().contains(typeFilter)) continue
                    if (dur < minDurationSec) continue
                    if (q.isNotEmpty() && !num.lowercase().contains(q) && !name.lowercase().contains(q)) continue

                    totalTalkSec += dur
                    if (tStr == "MISSED") missedCount++

                    rows.put(JSONObject().apply {
                        put("number", num)
                        if (name.isNotBlank()) put("name", name)
                        put("type", tStr)
                        put("duration_sec", dur)
                        put("ts", ts)
                        put("date_iso", fmtDate(ts))
                    })
                    if (rows.length() >= maxItems) break
                }
            }
        } catch (e: Exception) {
            return JSONObject().put("error", "Call log query failed: ${e.message}").toString()
        }

        return JSONObject()
            .put("returned", rows.length())
            .put("missed_in_batch", missedCount)
            .put("total_duration_sec", totalTalkSec)
            .put("calls", rows)
            .toString()
    }

    fun placeOrDialCall(context: Context, bridge: HostBridge, target: String, directCall: Boolean): String {
        val number = resolveContactNumber(context, bridge, target)
        if (number.isBlank()) {
            return JSONObject().put("error", "Phone number or contact name is required").toString()
        }

        if (directCall) {
            if (!bridge.hasPermission(Manifest.permission.CALL_PHONE)) {
                bridge.requestPermission(Manifest.permission.CALL_PHONE) {}
                return JSONObject()
                    .put("error", "Missing CALL_PHONE permission. Prompt triggered—ask user to Allow, or use direct=false to open dialer.")
                    .toString()
            }
            return try {
                val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(number)}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                JSONObject().put("status", "calling").put("number", number).toString()
            } catch (e: Exception) {
                JSONObject().put("error", "Direct call failed: ${e.message}").toString()
            }
        }

        return try {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            JSONObject().put("status", "opened_dialer").put("number", number).toString()
        } catch (e: Exception) {
            JSONObject().put("error", "Dialer failed: ${e.message}").toString()
        }
    }

    fun queryContacts(
        context: Context,
        bridge: HostBridge,
        query: String = "",
        starredOnly: Boolean = false,
        limit: Int = 60
    ): String {
        if (!bridge.hasPermission(Manifest.permission.READ_CONTACTS)) {
            bridge.requestPermission(Manifest.permission.READ_CONTACTS) {}
            return JSONObject()
                .put("error", "Missing READ_CONTACTS permission. Permission prompt opened—ask user to Allow and retry.")
                .toString()
        }

        val q = query.trim().lowercase()
        val maxItems = limit.coerceIn(1, 500)
        val grouped = LinkedHashMap<Long, JSONObject>()

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.STARRED
                ),
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { c ->
                val idxId = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val idxName = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val idxNum = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val idxStar = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.STARRED)

                while (c.moveToNext()) {
                    val cid = if (idxId >= 0) c.getLong(idxId) else 0L
                    val name = if (idxName >= 0) c.getString(idxName).orEmpty() else ""
                    val num = if (idxNum >= 0) c.getString(idxNum).orEmpty() else ""
                    val starred = if (idxStar >= 0) c.getInt(idxStar) == 1 else false

                    if (starredOnly && !starred) continue
                    if (q.isNotEmpty() && !name.lowercase().contains(q) && !normalizeDigits(num).contains(normalizeDigits(q)) && !num.lowercase().contains(q)) {
                        continue
                    }

                    val existing = grouped[cid]
                    if (existing != null) {
                        val phones = existing.getJSONArray("phones")
                        if (num.isNotBlank()) phones.put(num)
                    } else if (grouped.size < maxItems) {
                        val obj = JSONObject().apply {
                            put("id", cid)
                            put("name", name)
                            put("starred", starred)
                            put("phones", JSONArray().apply { if (num.isNotBlank()) put(num) })
                        }
                        grouped[cid] = obj
                    }
                }
            }
        } catch (e: Exception) {
            return JSONObject().put("error", "Contacts query failed: ${e.message}").toString()
        }

        val arr = JSONArray()
        grouped.values.forEach { arr.put(it) }
        return JSONObject().put("returned", arr.length()).put("contacts", arr).toString()
    }

    fun addContact(context: Context, bridge: HostBridge, name: String, phone: String, email: String = ""): String {
        if (name.isBlank() || phone.isBlank()) {
            return JSONObject().put("error", "Contact 'name' and 'phone' are required").toString()
        }
        if (!bridge.hasPermission(Manifest.permission.WRITE_CONTACTS)) {
            bridge.requestPermission(Manifest.permission.WRITE_CONTACTS) {}
            return JSONObject().put("error", "Missing WRITE_CONTACTS permission. Prompt opened—retry after allowing.").toString()
        }

        return try {
            val ops = ArrayList<ContentProviderOperation>()
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build()
            )
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name)
                    .build()
            )
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phone)
                    .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                    .build()
            )
            if (email.isNotBlank()) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, email)
                        .build()
                )
            }
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            JSONObject().put("status", "created").put("name", name).put("phone", phone).toString()
        } catch (e: Exception) {
            JSONObject().put("error", "Failed adding contact: ${e.message}").toString()
        }
    }

    fun queryInstalledApps(
        context: Context,
        query: String = "",
        includeSystem: Boolean = false,
        limit: Int = 100
    ): String {
        val pm = context.packageManager
        val q = query.trim().lowercase()
        val maxItems = limit.coerceIn(1, 500)

        return try {
            val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }

            val arr = JSONArray()
            val mapped = all.mapNotNull { ai ->
                val isSys = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                if (!includeSystem && isSys && pm.getLaunchIntentForPackage(ai.packageName) == null) {
                    return@mapNotNull null
                }
                val label = pm.getApplicationLabel(ai).toString()
                val launchable = pm.getLaunchIntentForPackage(ai.packageName) != null
                if (!includeSystem && isSys && !launchable) return@mapNotNull null
                if (q.isNotEmpty() && !label.lowercase().contains(q) && !ai.packageName.lowercase().contains(q)) {
                    return@mapNotNull null
                }
                Triple(label, ai.packageName, Pair(isSys, launchable))
            }.sortedBy { it.first.lowercase() }

            for (item in mapped.take(maxItems)) {
                arr.put(JSONObject().apply {
                    put("name", item.first)
                    put("package", item.second)
                    put("is_system", item.third.first)
                    put("launchable", item.third.second)
                })
            }

            JSONObject().put("returned", arr.length()).put("total_matching", mapped.size).put("apps", arr).toString()
        } catch (e: Exception) {
            JSONObject().put("error", "Failed listing apps: ${e.message}").toString()
        }
    }

    fun launchAppSmart(context: Context, bridge: HostBridge, nameOrPackage: String): String {
        val target = nameOrPackage.trim()
        if (target.isEmpty()) return JSONObject().put("error", "App name or package required").toString()

        if (bridge.launchApp(target)) {
            return JSONObject().put("launched", true).put("package", target).toString()
        }

        val pm = context.packageManager
        val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }

        val q = target.lowercase()
        val launchableMatches = all.mapNotNull { ai ->
            if (pm.getLaunchIntentForPackage(ai.packageName) == null) return@mapNotNull null
            val label = pm.getApplicationLabel(ai).toString()
            Pair(label, ai.packageName)
        }

        val best = launchableMatches.firstOrNull { it.first.equals(target, ignoreCase = true) }
            ?: launchableMatches.firstOrNull { it.first.lowercase().contains(q) }
            ?: launchableMatches.firstOrNull { it.second.lowercase().contains(q) }

        return if (best != null && bridge.launchApp(best.second)) {
            JSONObject().put("launched", true).put("name", best.first).put("package", best.second).toString()
        } else {
            JSONObject().put("launched", false).put("error", "No launchable app found matching '$target'").toString()
        }
    }

    fun queryNotifications(
        context: Context,
        activeOnly: Boolean = false,
        appQuery: String = "",
        keyword: String = "",
        limit: Int = 40
    ): Pair<String, String?> {
        if (!NotificationDispatcher.isServiceActive(context)) {
            return JSONObject()
                .put("error", "Omni Notification Brain is not enabled yet in Android Settings.")
                .put("needs_notification_access", true)
                .toString() to "omni://notification_settings"
        }

        val jsonStr = NotificationDispatcher.getNotificationsJson(context, activeOnly, appQuery, keyword, limit)
        val arr = JSONArray(jsonStr)
        return JSONObject()
            .put("returned", arr.length())
            .put("notifications", arr)
            .toString() to null
    }

    suspend fun runPythonAnalytics(
        context: Context,
        bridge: HostBridge,
        dataset: String,
        pythonCode: String,
        daysAgo: Int = 0,
        limit: Int = 500
    ): String {
        if (!bridge.isPythonEngineAvailable()) {
            return JSONObject().put("error", "Nexus Python Engine is not installed or unavailable.").toString()
        }
        val ds = dataset.trim().lowercase()
        val cap = limit.coerceIn(10, 1200)

        val payloadJson = when (ds) {
            "sms" -> {
                val res = JSONObject(querySms(context, bridge, daysAgo = daysAgo, limit = cap))
                if (res.has("error")) return res.toString()
                res.optJSONArray("messages")?.toString() ?: "[]"
            }
            "calls" -> {
                val res = JSONObject(queryCallLogs(context, bridge, daysAgo = daysAgo, limit = cap))
                if (res.has("error")) return res.toString()
                res.optJSONArray("calls")?.toString() ?: "[]"
            }
            "contacts" -> {
                val res = JSONObject(queryContacts(context, bridge, limit = cap))
                if (res.has("error")) return res.toString()
                res.optJSONArray("contacts")?.toString() ?: "[]"
            }
            "apps" -> {
                val res = JSONObject(queryInstalledApps(context, includeSystem = true, limit = cap))
                if (res.has("error")) return res.toString()
                res.optJSONArray("apps")?.toString() ?: "[]"
            }
            "notifications" -> {
                val (raw, _) = queryNotifications(context, limit = cap)
                val res = JSONObject(raw)
                if (res.has("error")) return res.toString()
                res.optJSONArray("notifications")?.toString() ?: "[]"
            }
            else -> return JSONObject().put("error", "Unknown dataset '$dataset'. Choose: sms, calls, contacts, apps, notifications").toString()
        }

        val b64Data = Base64.encodeToString(payloadJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val fullPython = buildString {
            append("import json, base64\n")
            append("data = json.loads(base64.b64decode('").append(b64Data).append("').decode('utf-8'))\n")
            append(pythonCode)
        }

        val deferred = CompletableDeferred<String>()
        val outBuf = StringBuilder()
        bridge.executePython(
            code = fullPython,
            onOutput = { outBuf.append(it) },
            onInputRequested = { _, provide -> provide("") },
            onComplete = { ok, finalOut ->
                val combined = (outBuf.toString() + "\n" + finalOut).trim()
                deferred.complete(
                    JSONObject()
                        .put("success", ok)
                        .put("dataset", ds)
                        .put("output", combined.take(12000))
                        .toString()
                )
            }
        )
        return withTimeoutOrNull(30_000L) { deferred.await() }
            ?: JSONObject().put("error", "Python analytics timed out after 30s").toString()
    }
}