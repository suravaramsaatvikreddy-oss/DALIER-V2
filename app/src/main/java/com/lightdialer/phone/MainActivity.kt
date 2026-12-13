package com.lightdialer.phone

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telephony.PhoneNumberUtils
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var display: TextView
    private lateinit var banner: TextView
    private lateinit var tabContacts: TextView
    private lateinit var tabRecents: TextView
    private lateinit var listView: ListView
    private lateinit var emptyView: TextView
    private lateinit var keypad: LinearLayout
    private lateinit var backspace: View
    private lateinit var dialpadButton: ImageButton
    private lateinit var adapter: RowAdapter

    private val number = StringBuilder()
    private var pendingCallNumber: String? = null
    private var tab = TAB_CONTACTS
    private var recents: List<Row> = emptyList()

    private val startupPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            reload(contactsToo = true)
            requestRoleIfNeeded()
        }

    private val listPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            reload(contactsToo = true)
        }

    private val callPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val n = pendingCallNumber
            pendingCallNumber = null
            if (!granted) {
                toast(R.string.toast_call_permission)
            } else if (n != null) {
                placeCall(n)
            }
        }

    private val roleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            updateBanner()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<View>(R.id.root).applySystemBarsPadding()
        display = findViewById(R.id.numberDisplay)
        banner = findViewById(R.id.defaultBanner)
        tabContacts = findViewById(R.id.tabContacts)
        tabRecents = findViewById(R.id.tabRecents)
        listView = findViewById(R.id.contactList)
        emptyView = findViewById(R.id.emptyView)
        keypad = findViewById(R.id.keypad)
        backspace = findViewById(R.id.backspaceButton)
        dialpadButton = findViewById(R.id.dialpadButton)

        adapter = RowAdapter(layoutInflater)
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, position, _ ->
            val row = adapter.getItem(position)
            if (row.number.isNotEmpty()) placeCall(row.number)
        }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            val row = adapter.getItem(position)
            if (row.number.isNotEmpty()) {
                setNumber(row.number)
                setKeypadVisible(true)
            }
            true
        }
        emptyView.setOnClickListener { requestListPermissions() }

        tabContacts.setOnClickListener { setTab(TAB_CONTACTS) }
        tabRecents.setOnClickListener { setTab(TAB_RECENTS) }

        buildKeypad(keypad)

        dialpadButton.setOnClickListener { setKeypadVisible(keypad.visibility != View.VISIBLE) }

        backspace.setOnClickListener {
            if (number.isNotEmpty()) {
                number.deleteCharAt(number.length - 1)
                refreshDisplay()
            }
        }
        backspace.setOnLongClickListener {
            number.clear()
            refreshDisplay()
            true
        }

        findViewById<View>(R.id.callButton).setOnClickListener {
            val n = number.toString()
            when {
                n.isNotEmpty() -> placeCall(n)
                keypad.visibility != View.VISIBLE -> setKeypadVisible(true)
                else -> toast(R.string.toast_enter_number)
            }
        }

        banner.setOnClickListener { requestRoleIfNeeded() }

        handleIntent(intent)
        styleTabs()
        refreshDisplay()

        if (savedInstanceState == null) startupFlow()
    }

    override fun onStart() {
        super.onStart()
        reload(contactsToo = Repository.contactsStale())
    }

    override fun onResume() {
        super.onResume()
        updateBanner()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        refreshDisplay()
    }

    // ---- Startup: permissions, then default-dialer role --------------------

    private fun startupFlow() {
        val missing = allPermissions().filter { !isGranted(it) }
        if (missing.isEmpty()) requestRoleIfNeeded()
        else startupPermissions.launch(missing.toTypedArray())
    }

    private fun allPermissions(): List<String> {
        val wanted = mutableListOf(
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_CALL_LOG
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            wanted += Manifest.permission.POST_NOTIFICATIONS
        }
        return wanted
    }

    private fun requestListPermissions() {
        val missing = listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.READ_CALL_LOG)
            .filter { !isGranted(it) }
        if (missing.isNotEmpty()) listPermissions.launch(missing.toTypedArray())
    }

    private fun requestRoleIfNeeded() {
        val roleIntent = DialerRole.requestIntent(this)
        if (roleIntent == null) {
            updateBanner()
            return
        }
        try {
            roleLauncher.launch(roleIntent)
        } catch (e: ActivityNotFoundException) {
            updateBanner()
        }
    }

    private fun updateBanner() {
        banner.visibility = if (DialerRole.isHeld(this)) View.GONE else View.VISIBLE
    }

    // ---- Data --------------------------------------------------------------

    private fun reload(contactsToo: Boolean) {
        if (contactsToo) {
            Repository.loadContacts(this) { if (!isDestroyed) refreshList() }
        }
        Repository.loadRecents(this) { rows ->
            if (!isDestroyed) {
                recents = rows
                refreshList()
            }
        }
    }

    private fun setTab(newTab: Int) {
        tab = newTab
        styleTabs()
        refreshList()
    }

    private fun styleTabs() {
        styleTab(tabContacts, tab == TAB_CONTACTS)
        styleTab(tabRecents, tab == TAB_RECENTS)
    }

    private fun styleTab(view: TextView, selected: Boolean) {
        view.setTextColor(getColor(if (selected) R.color.accent else R.color.text_secondary))
        view.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        view.setBackgroundResource(if (selected) R.drawable.bg_tab_selected else R.drawable.bg_tab)
    }

    private fun refreshList() {
        if (isDestroyed) return
        val q = number.toString().filter { it.isDigit() }
        val rows: List<Row> = when {
            tab == TAB_CONTACTS -> Repository.filter(q)
            q.isEmpty() -> recents
            else -> recents.filter { r -> r.number.filter { it.isDigit() }.contains(q) }
        }
        adapter.submit(rows)
        listView.setSelection(0)
        updateEmpty(rows.isEmpty())
    }

    private fun updateEmpty(empty: Boolean) {
        if (!empty) {
            emptyView.visibility = View.GONE
            return
        }
        val res = if (tab == TAB_CONTACTS) {
            when {
                !isGranted(Manifest.permission.READ_CONTACTS) -> R.string.empty_permission
                number.isNotEmpty() -> R.string.empty_no_match
                else -> R.string.empty_contacts
            }
        } else {
            when {
                !isGranted(Manifest.permission.READ_CALL_LOG) -> R.string.empty_permission
                number.isNotEmpty() -> R.string.empty_no_match
                else -> R.string.empty_recents
            }
        }
        emptyView.setText(res)
        emptyView.visibility = View.VISIBLE
    }

    // ---- Dialing -----------------------------------------------------------

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_DIAL || intent.action == Intent.ACTION_VIEW) {
            val data = intent.data
            if (data != null && data.scheme == "tel") {
                setNumber(data.schemeSpecificPart.orEmpty())
                if (number.isNotEmpty()) setKeypadVisible(true)
            }
        }
    }

    private fun setNumber(raw: String) {
        number.clear()
        number.append(raw.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }.take(MAX_DIGITS))
        refreshDisplay()
    }

    private fun placeCall(raw: String) {
        val n = PhoneNumberUtils.stripSeparators(raw)
        if (n.isNullOrEmpty()) return
        if (!isGranted(Manifest.permission.CALL_PHONE)) {
            pendingCallNumber = n
            callPermission.launch(Manifest.permission.CALL_PHONE)
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", n, null)))
        } catch (e: SecurityException) {
            pendingCallNumber = n
            callPermission.launch(Manifest.permission.CALL_PHONE)
        } catch (e: ActivityNotFoundException) {
            toast(R.string.toast_no_call_app)
        }
    }

    // ---- Keypad ------------------------------------------------------------

    private fun setKeypadVisible(show: Boolean) {
        keypad.visibility = if (show) View.VISIBLE else View.GONE
        dialpadButton.imageTintList = ColorStateList.valueOf(
            getColor(if (show) R.color.accent else R.color.text_secondary)
        )
    }

    private fun buildKeypad(container: LinearLayout) {
        val rows = listOf(
            listOf("1" to "", "2" to "ABC", "3" to "DEF"),
            listOf("4" to "GHI", "5" to "JKL", "6" to "MNO"),
            listOf("7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
            listOf("*" to "", "0" to "+", "#" to "")
        )
        val margin = dp(4)
        for (row in rows) {
            val rowView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60))
            }
            for ((digit, letters) in row) {
                val key = layoutInflater.inflate(R.layout.item_key, rowView, false)
                key.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    .apply { setMargins(margin, margin, margin, margin) }
                key.findViewById<TextView>(R.id.keyDigit).text = digit
                key.findViewById<TextView>(R.id.keyLetters).text = letters
                key.setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    append(digit)
                }
                if (digit == "0") {
                    key.setOnLongClickListener {
                        it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        append("+")
                        true
                    }
                }
                rowView.addView(key)
            }
            container.addView(rowView)
        }
    }

    private fun append(s: String) {
        if (number.length >= MAX_DIGITS) return
        number.append(s)
        refreshDisplay()
    }

    private fun refreshDisplay() {
        display.text = PhoneFormat.format(number.toString())
        backspace.visibility = if (number.isEmpty()) View.INVISIBLE else View.VISIBLE
        refreshList()
    }

    // ---- Helpers -----------------------------------------------------------

    private fun isGranted(permission: String) = Repository.hasPermission(this, permission)

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    private fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val MAX_DIGITS = 32
        private const val TAB_CONTACTS = 0
        private const val TAB_RECENTS = 1
    }
}
