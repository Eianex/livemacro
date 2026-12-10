package com.eianex.livemacro

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.eianex.livemacro.overlay.OverlayService
import com.eianex.livemacro.shared.ArchiveEntry
import com.eianex.livemacro.shared.MacroArchive
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {
    companion object {
        const val ACTION_COMBINE = "com.eianex.livemacro.COMBINE"
        const val ACTION_SPLIT = "com.eianex.livemacro.SPLIT"
    }

    private lateinit var statusDot: View
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var statusAction: MaterialButton
    private lateinit var deviceText: TextView
    private lateinit var testButton: MaterialButton
    private lateinit var bubbleButton: MaterialButton
    private lateinit var macroList: LinearLayout
    private lateinit var emptyText: TextView
    private lateinit var macrosTitle: TextView
    private lateinit var exportAllButton: MaterialButton

    private var probedService: IInputService? = null

    private val refreshAll: () -> Unit = { render() }

    /** Macros waiting for the user to pick where the export file goes. */
    private var pendingExport: List<String> = emptyList()

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            if (uri != null) exportTo(uri, pendingExport)
        }

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importFrom(uri, confirm = false)
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { Controls.show(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        statusDot = findViewById(R.id.statusDot)
        statusTitle = findViewById(R.id.statusTitle)
        statusDetail = findViewById(R.id.statusDetail)
        statusAction = findViewById(R.id.statusAction)
        deviceText = findViewById(R.id.deviceText)
        testButton = findViewById(R.id.testButton)
        bubbleButton = findViewById(R.id.bubbleButton)
        macroList = findViewById(R.id.macroList)
        emptyText = findViewById(R.id.emptyText)
        macrosTitle = findViewById(R.id.macrosTitle)
        exportAllButton = findViewById(R.id.exportAllButton)

        statusAction.setOnClickListener { onStatusAction() }
        testButton.setOnClickListener { startActivity(Intent(this, TestActivity::class.java)) }
        bubbleButton.setOnClickListener { toggleBubble() }
        findViewById<MaterialButton>(R.id.importButton).setOnClickListener { importLauncher.launch(arrayOf("*/*")) }
        exportAllButton.setOnClickListener {
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
            export(MacroStore.all().map { it.id }, "LiveMacro backup $day")
        }

        setUpRepeat()
        findViewById<MaterialButton>(R.id.combineButton).setOnClickListener { MacroTools.combine(this) }

        val speed = findViewById<MaterialButtonToggleGroup>(R.id.speedGroup)
        speed.check(
            when (Prefs.speed) {
                0.5f -> R.id.speedHalf
                2f -> R.id.speedTwo
                else -> R.id.speedOne
            }
        )
        speed.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            Prefs.speed = when (id) {
                R.id.speedHalf -> 0.5f
                R.id.speedTwo -> 2f
                else -> 1f
            }
        }

        if (savedInstanceState == null) handleIncoming(intent)
    }

    /** Repeat: Once, N× (tap again to change N) or ↻ until stopped. Shared with the bubble. */
    private fun setUpRepeat() {
        val group = findViewById<MaterialButtonToggleGroup>(R.id.repeatGroup)
        val count = findViewById<MaterialButton>(R.id.repeatCount)
        fun sync() {
            count.text = "${Prefs.repeatCount}×"
            group.check(
                when (Prefs.repeat) {
                    1 -> R.id.repeatOnce
                    0 -> R.id.repeatLoop
                    else -> R.id.repeatCount
                }
            )
        }
        sync()
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            Prefs.repeat = when (id) {
                R.id.repeatOnce -> 1
                R.id.repeatLoop -> 0
                else -> Prefs.repeatCount
            }
        }
        // Tapping N× (also when it's already chosen) asks how many times.
        count.setOnClickListener {
            MacroTools.askNumber(this, "Play how many times?", Prefs.repeatCount) { n ->
                if (n == 1) {
                    Prefs.repeat = 1
                } else {
                    Prefs.repeatCount = n
                    Prefs.repeat = n
                }
                sync()
            }
        }
        repeatSync = ::sync
    }

    private var repeatSync: (() -> Unit)? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    override fun onStart() {
        super.onStart()
        repeatSync?.invoke() // The bubble may have changed it.
        Backend.listeners += refreshAll
        MacroStore.listeners += refreshAll
        OverlayService.listeners += refreshAll
        Backend.refresh()
        render()
    }

    override fun onStop() {
        Backend.listeners -= refreshAll
        MacroStore.listeners -= refreshAll
        OverlayService.listeners -= refreshAll
        super.onStop()
    }

    private fun render() {
        renderStatus()
        renderBubbleButton()
        renderMacros()
    }

    // ---- Status ----

    private fun renderStatus() {
        val green = 0xFF2EB872.toInt()
        val amber = 0xFFF5A524.toInt()
        val red = 0xFFE5484D.toInt()
        val (color, title, detail, action) = when (Backend.status) {
            Backend.Status.READY -> Quad(green, "Ready", "Shizuku is running and LiveMacro is connected.", null)
            Backend.Status.CONNECTING -> Quad(amber, "Connecting…", "Starting the touch service through Shizuku.", null)
            Backend.Status.NO_PERMISSION -> Quad(
                amber, "Allow LiveMacro in Shizuku",
                "Shizuku will ask once whether LiveMacro may use it.", "Allow",
            )
            Backend.Status.NOT_RUNNING -> Quad(
                red, "Shizuku isn't running",
                "Open Shizuku and tap Start. You only need to do this again after the phone restarts.",
                "Open Shizuku",
            )
            Backend.Status.NOT_INSTALLED -> Quad(
                red, "Shizuku isn't installed",
                "LiveMacro uses Shizuku to see your touches without blocking them.", "Get Shizuku",
            )
            Backend.Status.FAILED -> Quad(red, "Something went wrong", Backend.error ?: "Unknown error", "Retry")
        }
        statusDot.backgroundTintList = ColorStateList.valueOf(color)
        statusTitle.text = title
        statusDetail.text = detail
        statusAction.visibility = if (action == null) View.GONE else View.VISIBLE
        statusAction.text = action

        val svc = Backend.service
        testButton.isEnabled = svc != null
        if (svc == null) {
            probedService = null
            deviceText.text = "Available once connected"
        } else if (probedService !== svc) {
            probedService = svc
            deviceText.text = "Checking…"
            Backend.io.execute {
                val b = runCatching { svc.probe() }.getOrNull()
                Backend.ui {
                    deviceText.text = when {
                        b == null -> "Couldn't check the touchscreen"
                        b.getBoolean("ok") -> "${b.getString("name")} · ${b.getString("path")}\nRange X ${b.getString("rangeX")}, Y ${b.getString("rangeY")}"
                        else -> "Problem: ${b.getString("error")}"
                    }
                }
            }
        }
    }

    private fun onStatusAction() {
        when (Backend.status) {
            Backend.Status.NO_PERMISSION -> if (!Backend.requestPermission()) {
                toast("Permission was denied. Allow LiveMacro in Shizuku's app list.")
                openShizuku()
            }
            Backend.Status.NOT_RUNNING -> openShizuku()
            Backend.Status.NOT_INSTALLED -> openUrl("https://shizuku.rikka.app/download/")
            Backend.Status.FAILED -> Backend.retry()
            else -> Unit
        }
    }

    private fun openShizuku() {
        val intent = Backend.shizukuLaunchIntent()
        if (intent != null) startActivity(intent) else openUrl("https://shizuku.rikka.app/download/")
    }

    // ---- Floating controls ----

    private fun renderBubbleButton() {
        val on = OverlayService.running
        bubbleButton.text = if (on) "Hide floating controls" else "Show floating controls"
    }

    private fun toggleBubble() {
        if (OverlayService.running) {
            Controls.hide(this)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && Backend.service == null &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            Controls.show(this)
        }
    }

    // ---- Macros ----

    private fun renderMacros() {
        val macros = MacroStore.all()
        val selected = MacroStore.selected()?.id
        macrosTitle.text = if (macros.isEmpty()) "Macros" else "Macros (${macros.size})"
        emptyText.visibility = if (macros.isEmpty()) View.VISIBLE else View.GONE
        exportAllButton.isEnabled = macros.isNotEmpty()
        macroList.removeAllViews()
        val accent = MaterialColors.getColor(macroList, com.google.android.material.R.attr.colorPrimary)
        val faint = MaterialColors.getColor(macroList, com.google.android.material.R.attr.colorOutlineVariant)
        for (m in macros) {
            val item = layoutInflater.inflate(R.layout.item_macro, macroList, false)
            val isSelected = m.id == selected
            val card = item.findViewById<MaterialCardView>(R.id.card)
            card.isChecked = isSelected
            item.findViewById<View>(R.id.selectedDot).backgroundTintList =
                ColorStateList.valueOf(if (isSelected) accent else faint)
            item.findViewById<TextView>(R.id.name).text = m.name
            item.findViewById<TextView>(R.id.meta).text =
                if (isSelected) "${describe(m)} · plays from the bubble" else describe(m)
            card.setOnClickListener { MacroStore.select(m.id) }
            item.findViewById<MaterialButton>(R.id.editButton).apply {
                visibility = if (isSelected) View.VISIBLE else View.GONE
                setOnClickListener { openTimeline(m) }
            }
            val menuButton = item.findViewById<ImageButton>(R.id.menu)
            menuButton.setOnClickListener { showMenu(menuButton, m) }
            macroList.addView(item)
        }
    }

    private fun showMenu(anchor: View, m: MacroInfo) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 6, 0, "Edit timeline")
            menu.add(0, 3, 0, "Edit as text")
            menu.add(0, 1, 1, "Rename")
            menu.add(0, 7, 1, "Duplicate")
            menu.add(0, 8, 1, "Split in two…")
            menu.add(0, 9, 1, "Combine with others…")
            menu.add(0, 4, 2, "Export…")
            menu.add(0, 5, 3, "Share…")
            menu.add(0, 2, 4, "Delete")
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> rename(m)
                    2 -> confirmDelete(m)
                    3 -> startActivity(
                        Intent(this@MainActivity, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_ID, m.id)
                    )
                    4 -> export(listOf(m.id), m.name)
                    6 -> openTimeline(m)
                    7 -> duplicate(m)
                    8 -> MacroTools.split(this@MainActivity, m)
                    9 -> MacroTools.combine(this@MainActivity)
                    5 -> share(m)
                }
                true
            }
            show()
        }
    }

    private fun rename(m: MacroInfo) {
        val input = EditText(this).apply {
            setText(m.name)
            setSelection(m.name.length)
            setSingleLine()
        }
        val box = FrameLayout(this).apply {
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Rename")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) thread { runCatching { MacroStore.rename(m.id, name) } }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDelete(m: MacroInfo) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${m.name}?")
            .setMessage("This can't be undone.")
            .setPositiveButton("Delete") { _, _ -> MacroStore.delete(m.id) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openTimeline(m: MacroInfo) {
        startActivity(Intent(this, TimelineActivity::class.java).putExtra(TimelineActivity.EXTRA_ID, m.id))
    }

    private fun duplicate(m: MacroInfo) {
        thread {
            val result = runCatching { MacroStore.duplicate(m.id) }
            runOnUiThread {
                result.onSuccess { toast("Created ${it.name}") }.onFailure { toast("Couldn't duplicate: ${it.message}") }
            }
        }
    }

    // ---- Export / import ----

    private fun fileName(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim() + ".livemacro"

    private fun export(ids: List<String>, name: String) {
        pendingExport = ids
        exportLauncher.launch(fileName(name))
    }

    private fun exportTo(uri: Uri, ids: List<String>) {
        thread {
            val result = runCatching {
                val entries = MacroStore.exportEntries(ids)
                contentResolver.openOutputStream(uri, "wt")!!.use { MacroArchive.write(it, entries) }
                entries.size
            }
            runOnUiThread {
                result.onSuccess { n -> toast(if (n == 1) "Exported" else "Exported $n macros") }
                    .onFailure { toast("Export failed: ${it.message}") }
            }
        }
    }

    private fun share(m: MacroInfo) {
        thread {
            val result = runCatching {
                val dir = File(cacheDir, "export").apply {
                    deleteRecursively()
                    mkdirs()
                }
                val file = File(dir, fileName(m.name))
                file.outputStream().use { MacroArchive.write(it, MacroStore.exportEntries(listOf(m.id))) }
                FileProvider.getUriForFile(this, "$packageName.files", file)
            }
            runOnUiThread {
                result.onSuccess { uri ->
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("application/octet-stream")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri(m.name, uri)
                    startActivity(Intent.createChooser(send, "Share ${m.name}"))
                }.onFailure { toast("Couldn't share: ${it.message}") }
            }
        }
    }

    /** A .livemacro file opened from a file manager or shared from another app. */
    private fun handleIncoming(intent: Intent?) {
        // From the bubble's menu.
        when (intent?.action) {
            ACTION_COMBINE -> {
                setIntent(Intent(this, MainActivity::class.java))
                MacroTools.combine(this)
                return
            }
            ACTION_SPLIT -> {
                setIntent(Intent(this, MainActivity::class.java))
                MacroStore.selected()?.let { MacroTools.split(this, it) }
                return
            }
        }
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            }
            else -> null
        } ?: return
        setIntent(Intent(this, MainActivity::class.java))
        importFrom(uri, confirm = true)
    }

    private fun importFrom(uri: Uri, confirm: Boolean) {
        thread {
            val entries = runCatching {
                contentResolver.openInputStream(uri)!!.use { MacroArchive.read(it) }
            }
            runOnUiThread {
                entries.onSuccess { list ->
                    when {
                        list.isEmpty() -> toast("This file has no macros")
                        confirm -> {
                            val what = if (list.size == 1) list[0].name else "${list.size} macros"
                            MaterialAlertDialogBuilder(this)
                                .setTitle("Import $what?")
                                .setPositiveButton("Import") { _, _ -> addImported(list) }
                                .setNegativeButton("Cancel", null)
                                .show()
                        }
                        else -> addImported(list)
                    }
                }.onFailure { toast("Couldn't import: ${it.message}") }
            }
        }
    }

    private fun addImported(entries: List<ArchiveEntry>) {
        thread {
            val result = runCatching { MacroStore.import(entries) }
            runOnUiThread {
                result.onSuccess { added ->
                    if (added.size == 1) MacroStore.select(added[0].id)
                    toast(if (added.size == 1) "Imported ${added[0].name}" else "Imported ${added.size} macros")
                }.onFailure { toast("Couldn't import: ${it.message}") }
            }
        }
    }

    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private data class Quad(val color: Int, val title: String, val detail: String, val action: String?)
}
