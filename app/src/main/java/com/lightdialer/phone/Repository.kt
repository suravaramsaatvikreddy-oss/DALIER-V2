package com.lightdialer.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.text.format.DateUtils
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/** In-memory contacts + recents, loaded once on a single background thread. */
object Repository {
    private const val MAX_RECENTS = 100
    private const val STALE_MS = 60_000L

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "data-loader").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var contacts: List<Contact> = emptyList()
    @Volatile private var allRows: List<Row> = emptyList()
    @Volatile private var nameByTail: Map<String, String> = emptyMap()
    @Volatile private var lastLoad = 0L

    fun hasPermission(ctx: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED

    fun contactsStale(): Boolean =
        lastLoad == 0L || SystemClock.elapsedRealtime() - lastLoad > STALE_MS

    fun filter(query: String): List<Row> {
        if (query.isEmpty()) return allRows
        return contacts.filter { it.matches(query) }.map { it.row }
    }

    fun nameFor(number: String): String? {
        val d = number.filter { it.isDigit() }
        if (d.length < 5) return null
        return nameByTail[d.takeLast(10)]
    }

    /** [done] always runs on the main thread. */
    fun loadContacts(ctx: Context, done: () -> Unit) {
        val app = ctx.applicationContext
        if (!hasPermission(app, Manifest.permission.READ_CONTACTS)) {
            done()
            return
        }
        executor.execute {
            val list = ArrayList<Contact>()
            val seen = HashSet<String>()
            val tails = HashMap<String, String>()
            try {
                val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                app.contentResolver.query(
                    phone,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ContactsContract.Contacts.STARRED
                    ),
                    null, null, null
                )?.use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(0) ?: continue
                        val number = c.getString(1) ?: continue
                        val digits = number.filter { it.isDigit() }
                        if (digits.isEmpty()) continue
                        if (!seen.add("$name|$digits")) continue
                        list.add(Contact(name, number, digits, T9.encode(name), c.getInt(2) == 1))
                        tails.putIfAbsent(digits.takeLast(10), name)
                    }
                }
            } catch (e: Exception) {
                // Leave whatever was loaded.
            }
            list.sortWith(
                compareByDescending<Contact> { it.row.subtitle.startsWith("★") }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            )
            contacts = list
            allRows = list.map { it.row }
            nameByTail = tails
            lastLoad = SystemClock.elapsedRealtime()
            main.post { done() }
        }
    }

    /** [done] always runs on the main thread. */
    fun loadRecents(ctx: Context, done: (List<Row>) -> Unit) {
        val app = ctx.applicationContext
        if (!hasPermission(app, Manifest.permission.READ_CALL_LOG)) {
            done(emptyList())
            return
        }
        executor.execute {
            val rows = ArrayList<Row>()
            try {
                app.contentResolver.query(
                    CallLog.Calls.CONTENT_URI,
                    arrayOf(
                        CallLog.Calls.NUMBER,
                        CallLog.Calls.CACHED_NAME,
                        CallLog.Calls.TYPE,
                        CallLog.Calls.DATE
                    ),
                    null, null, CallLog.Calls.DATE + " DESC"
                )?.use { c ->
                    val now = System.currentTimeMillis()
                    while (rows.size < MAX_RECENTS && c.moveToNext()) {
                        val number = c.getString(0).orEmpty()
                        val cached = c.getString(1)
                        val type = c.getInt(2)
                        val date = c.getLong(3)
                        val name = if (!cached.isNullOrBlank()) cached else nameFor(number)
                        val title = name ?: if (number.isEmpty()) app.getString(R.string.private_number)
                        else PhoneFormat.format(number)
                        val whenText = DateUtils.getRelativeTimeSpanString(
                            date, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE
                        )
                        rows.add(
                            Row(
                                title = title,
                                subtitle = app.getString(typeLabel(type)) + " · " + whenText,
                                number = number,
                                initial = if (name != null) initialOf(name) else "#",
                                missed = type == CallLog.Calls.MISSED_TYPE
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                // Show what we have.
            }
            main.post { done(rows) }
        }
    }

    private fun typeLabel(type: Int): Int = when (type) {
        CallLog.Calls.INCOMING_TYPE -> R.string.label_incoming
        CallLog.Calls.OUTGOING_TYPE -> R.string.label_outgoing
        CallLog.Calls.MISSED_TYPE -> R.string.label_missed
        CallLog.Calls.REJECTED_TYPE -> R.string.label_rejected
        CallLog.Calls.VOICEMAIL_TYPE -> R.string.label_voicemail
        else -> R.string.label_other
    }
}
