package com.chess.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.chess.overlay.databinding.ActivityMainBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private companion object {
        const val BACK_AFTER_START = "back_after_start"
        const val SEEN_FAILED = "seen_failed_install"
        const val GAMES_SHOWN = 8
        const val WAIT_FOR_UPDATE = "Wait until the update is done."

        @Volatile
        var ownBrainFailed = false

        /** A start of the overlay takes a moment until the service is there; meanwhile it counts as running. */
        const val START_MS = 5_000L
        var startedAtMs = 0L

        fun overlayUp(): Boolean = OverlayService.instance != null || System.currentTimeMillis() - startedAtMs in 0..START_MS
    }

    /** What the engine card needs from the phone's storage, read off the main thread. */
    private data class EngineView(val entry: EngineEntry, val brainThere: Boolean, val previous: EngineEntry?, val last: LastInstall?)

    private lateinit var binding: ActivityMainBinding
    private val levelButtons = mutableListOf<Pair<Int, MaterialButton>>()
    private val reader = Executors.newSingleThreadExecutor()
    private var engine: EngineView? = null
    private val settingRows = mutableListOf<SettingRow>()
    private var drawnSpec: AppContract.Spec? = null
    private var frozenBoardNotFound = false
    private var standInRead: String? = null
    private var engineWasLoading = false

    /** Set for a start from the quick tile or the "Moodfish stopped" notification: then he goes back to his page. */
    private var backAfterStart = false
    private var capturing = false
    private var notificationAsked = false

    private var dialog: AlertDialog? = null
    private var dialogFor: Any? = null
    private var progressBar: LinearProgressIndicator? = null
    private var progressText: TextView? = null

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            // Android stops asking after a second no; then only its own settings page helps.
            if (!granted && notificationAsked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.POST_NOTIFICATIONS)
            ) {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            notificationAsked = false
        }

    private val requestScreenCapture =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            capturing = false
            val goBack = backAfterStart
            backAfterStart = false
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                val serviceIntent = Intent(this, OverlayService::class.java).apply {
                    putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(OverlayService.EXTRA_DATA, data)
                }
                startedAtMs = System.currentTimeMillis()
                ContextCompat.startForegroundService(this, serviceIntent)
                renderAll()
                // Should the service not come up, nothing tells the screen; it looks again.
                binding.root.postDelayed({ renderAll() }, START_MS + 100)
                if (goBack) moveTaskToBack(true)
            } else {
                Toast.makeText(this, "Moodfish needs to read the screen to see the board.", Toast.LENGTH_LONG).show()
            }
        }

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) startInstall(EngineInstaller.Way.BUTTON, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OldGameFiles.remove(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        backAfterStart = savedInstanceState?.getBoolean(BACK_AFTER_START) == true

        applySystemBarInsets()
        buildLevelButtons()
        setupButtons()
        if (savedInstanceState == null) {
            handleSharedFile(intent)
            handleTileLaunchIntent(intent)
        }
        // F18: test hooks only with the hidden switch file files/bench_hooks.
        BenchHooks.handle(applicationContext, intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(BACK_AFTER_START, backAfterStart)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedFile(intent)
        handleTileLaunchIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        reader.shutdown()
    }

    private fun applySystemBarInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootScrollView) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }
    }

    override fun onStart() {
        super.onStart()
        OverlayService.onServiceStateChanged = { running ->
            runOnUiThread {
                if (!running) startedAtMs = 0L
                reload()
                renderAll()
            }
        }
        OverlayService.onStatusChanged = { status ->
            runOnUiThread {
                // The overlay's start may have installed an engine the PC had put there.
                val loading = status.engineState == EngineState.LOADING
                if (engineWasLoading && !loading) reload()
                engineWasLoading = loading
                renderStatus(status)
            }
        }
        OverlayService.onGameLogChanged = {
            runOnUiThread { renderToday(OverlayService.instance?.getCurrentStatus()) }
        }
        Installation.shared.onChange = {
            runOnUiThread {
                renderInstallation()
                if (!Installation.shared.running) reload()
                renderAll()
            }
        }
        renderInstallation()
    }

    override fun onStop() {
        super.onStop()
        OverlayService.onServiceStateChanged = null
        OverlayService.onStatusChanged = null
        OverlayService.onGameLogChanged = null
        Installation.shared.onChange = null
        closeDialog()
    }

    override fun onResume() {
        super.onResume()
        frozenBoardNotFound = OverlayService.instance?.getCurrentStatus()?.boardNotFound == true
        renderAll()
        reload()
        installWaiting()
    }

    private fun reload() {
        val app = applicationContext
        if (reader.isShutdown) return
        reader.execute {
            val store = Engines.store(app)
            val entry = Engines.inUse(app)
            val view = EngineView(entry, Engines.brainThere(app, entry), store.previous(), store.last())
            runOnUiThread {
                if (!isDestroyed) {
                    engine = view
                    renderAll()
                }
            }
        }
    }

    // ----- starting and stopping ------------------------------------------------------------------------------

    private fun handleTileLaunchIntent(launchIntent: Intent?) {
        if (launchIntent?.getBooleanExtra(OverlayTileService.EXTRA_START_FROM_TILE, false) != true) return
        launchIntent.removeExtra(OverlayTileService.EXTRA_START_FROM_TILE)
        // Opened again from Recents, Android delivers the old intent a second time; nobody asked for a start then.
        if (launchIntent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (OverlayService.instance != null) return
        if (Installation.shared.running) {
            Toast.makeText(this, WAIT_FOR_UPDATE, Toast.LENGTH_LONG).show()
        } else if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow Moodfish to display over other apps first.", Toast.LENGTH_LONG).show()
            openOverlaySettings()
        } else {
            backAfterStart = true
            startOverlayCaptureFlow()
        }
    }

    private fun startOverlayCaptureFlow() {
        maybeRequestNotificationPermission()
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        capturing = true
        requestScreenCapture.launch(captureIntent)
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifications()) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun hasNotifications() = NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun openOverlaySettings() =
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationAsked = true
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    @SuppressLint("BatteryLife")
    private fun setupButtons() {
        binding.btnGrantOverlay.setOnClickListener { openOverlaySettings() }
        binding.btnNotifications.setOnClickListener { askForNotifications() }
        binding.btnBatteryExempt.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        binding.btnNotices.setOnClickListener { startActivity(Intent(this, NoticesActivity::class.java)) }
        binding.btnClearLog.setOnClickListener {
            GameLog.clear()
            renderToday(OverlayService.instance?.getCurrentStatus())
        }

        binding.btnToggleOverlay.setOnClickListener {
            when {
                OverlayService.instance != null -> {
                    startedAtMs = 0L
                    stopService(Intent(this, OverlayService::class.java))
                    renderAll()
                }
                Installation.shared.running -> Toast.makeText(this, WAIT_FOR_UPDATE, Toast.LENGTH_SHORT).show()
                !Settings.canDrawOverlays(this) -> {
                    Toast.makeText(this, "Allow Moodfish to display over other apps first.", Toast.LENGTH_LONG).show()
                    openOverlaySettings()
                }
                else -> {
                    backAfterStart = false
                    startOverlayCaptureFlow()
                }
            }
        }

        binding.btnFullPower.setOnClickListener {
            val cur = PreferencesManager.getPendingConfig(this)
            applyConfig(cur.copy(fullPower = !cur.fullPower))
        }
        binding.sliderCustomElo.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val cur = PreferencesManager.getPendingConfig(this)
            applyConfig(cur.copy(elo = value.toInt(), fullPower = false))
        }
        binding.switchAiChip.setOnClickListener {
            PreferencesManager.setAiChipEnabled(this, binding.switchAiChip.isChecked)
        }

        binding.btnUpdateEngine.setOnClickListener {
            if (overlayUp()) Toast.makeText(this, EngineInstaller.STOP_FIRST, Toast.LENGTH_SHORT).show()
            // Any type: what a download is called or says it is can't be trusted.
            else pickFile.launch(arrayOf("*/*"))
        }
        binding.btnGoBack.setOnClickListener { goBack() }
    }

    // ----- installing -------------------------------------------------------------------------------------------

    private fun handleSharedFile(shared: Intent?) {
        val action = shared?.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_VIEW) return
        if (shared.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val uri = if (action == Intent.ACTION_SEND) IntentCompat.getParcelableExtra(shared, Intent.EXTRA_STREAM, Uri::class.java) else shared.data
        shared.action = null
        // Only what another app hands over: a plain path could name one of Moodfish's own files.
        if (uri == null || uri.scheme != "content") {
            Toast.makeText(this, EngineInstaller.UNREADABLE, Toast.LENGTH_LONG).show()
        } else if (Installation.shared.running) {
            Toast.makeText(this, WAIT_FOR_UPDATE, Toast.LENGTH_LONG).show()
        } else {
            startInstall(EngineInstaller.Way.SHARED, uri)
        }
    }

    private fun startInstall(way: EngineInstaller.Way, uri: Uri) {
        val app = applicationContext
        Installation.shared.start { ask, progress ->
            // Only for the space check and the progress bar: a file whose app won't say how big it is still installs.
            val size = try {
                app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                    if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
                } ?: -1L
            } catch (_: Exception) {
                -1L
            }
            val stream = app.contentResolver.openInputStream(uri)
                ?: return@start EngineInstaller.Outcome(false, EngineInstaller.UNREADABLE)
            val outcome = stream.use { Engines.installer(app).install(way, it, size, { overlayUp() }, ask, progress) }
            Engines.forgetSeen()
            UciLogger.log("ENGINE_INSTALL ok=${outcome.ok} what=[${outcome.sentence}] ${outcome.detail}")
            outcome
        }
    }

    /**
     * The brain that came with the app on a phone that has none, then the file the PC put there. Both are installed when the
     * screen opens with the overlay stopped. The brain first: an engine from the PC may need it.
     */
    private fun installWaiting() {
        val app = applicationContext
        if (reader.isShutdown) return
        reader.execute {
            if (!brainWaits(app) && Engines.installer(app).waiting() == null) return@execute
            runOnUiThread {
                // A start under way installs the PC's file by itself, before its engine starts.
                if (overlayUp() || capturing) return@runOnUiThread
                Installation.shared.start { _, progress ->
                    val brain = if (brainWaits(app)) Engines.installOwnBrain(app, progress) else null
                    if (brain?.ok == false) ownBrainFailed = true
                    val engine = Engines.installWaiting(app, progress)
                    listOfNotNull(brain, engine).forEach { UciLogger.log("ENGINE_INSTALL ok=${it.ok} what=[${it.sentence}] ${it.detail}") }
                    engine ?: brain
                }
            }
        }
    }

    /** Once it has failed it isn't tried again until the app is opened anew: the same message on every look would be a nuisance. */
    private fun brainWaits(app: Context): Boolean = !ownBrainFailed && Engines.ownBrainWaits(app)

    private fun goBack() {
        if (overlayUp()) {
            Toast.makeText(this, EngineInstaller.STOP_FIRST, Toast.LENGTH_SHORT).show()
            return
        }
        val app = applicationContext
        Installation.shared.start { _, _ ->
            Engines.store(app).swap()
            Engines.forgetSeen()
            EngineInstaller.Outcome(true, "${Engines.title(Engines.inUse(app))} plays from the next start.")
        }
    }

    private fun closeDialog() {
        dialog?.dismiss()
        dialog = null
        dialogFor = null
        progressBar = null
        progressText = null
    }

    /** The question, the progress or the result of the installation, whichever screen is there to show it. */
    private fun renderInstallation() {
        val state = Installation.shared.state
        if (state is Installation.State.Running) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val key: Any? = when (state) {
            is Installation.State.Idle -> null
            is Installation.State.Running -> state.offer ?: "progress"
            is Installation.State.Done -> state.outcome
        }
        if (key != dialogFor) {
            closeDialog()
            dialogFor = key
            dialog = when (state) {
                is Installation.State.Idle -> null
                is Installation.State.Running -> state.offer?.let { questionDialog(it) } ?: progressDialog()
                is Installation.State.Done -> MaterialAlertDialogBuilder(this)
                    .setTitle(if (state.outcome.ok) "Done" else "Not installed")
                    .setMessage(state.outcome.sentence)
                    .setCancelable(false)
                    .setPositiveButton("OK") { _, _ -> Installation.shared.acknowledge() }
                    .show()
            }
        }
        if (state is Installation.State.Running && state.offer == null) {
            progressBar?.setProgressCompat(state.percent, false)
            progressText?.text = (if (state.percent >= 80) "Trying it out on this phone…" else "Installing…") +
                "\nThis can take a few minutes. Stay on this screen."
        }
    }

    private fun questionDialog(offer: EngineInstaller.Offer): AlertDialog = MaterialAlertDialogBuilder(this)
        .setTitle(ScreenText.question(offer))
        .setMessage(ScreenText.details(offer))
        .setCancelable(false)
        .setPositiveButton("Install") { _, _ -> Installation.shared.answer(true) }
        .setNegativeButton("Cancel") { _, _ -> Installation.shared.answer(false) }
        .show()

    private fun progressDialog(): AlertDialog {
        val text = TextView(this).apply {
            textSize = 15f
            setTextColor(getColor(R.color.text_primary))
        }
        val bar = LinearProgressIndicator(this).apply { max = 100 }
        progressText = text
        progressBar = bar
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
            addView(text)
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        }
        return MaterialAlertDialogBuilder(this).setView(body).setCancelable(false).show()
    }

    // ----- strength and how it plays ----------------------------------------------------------------------------

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun buildLevelButtons() {
        // Two beside each other with large letters, or the numbers would break.
        val columns = if (resources.configuration.fontScale > 1.3f) 2 else 3
        binding.gridLevels.removeAllViews()
        binding.gridLevels.columnCount = columns
        levelButtons.clear()

        EngineConfig.LEVEL_PRESETS.forEachIndexed { idx, elo ->
            val labelText = "Level ${idx + 1}\n$elo"
            val span = SpannableString(labelText).apply {
                setSpan(RelativeSizeSpan(0.8f), labelText.indexOf('\n') + 1, labelText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val btn = MaterialButton(this).apply {
                text = span
                isAllCaps = false
                minHeight = dp(56)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                cornerRadius = dp(10)
                strokeWidth = dp(1).coerceAtLeast(1)
                textSize = 14f
                setOnClickListener {
                    val cur = PreferencesManager.getPendingConfig(this@MainActivity)
                    applyConfig(cur.copy(elo = elo, fullPower = false))
                }
            }
            btn.layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(idx % columns, 1f)
                rowSpec = GridLayout.spec(idx / columns)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
            binding.gridLevels.addView(btn)
            levelButtons.add(elo to btn)
        }
    }

    private fun applyConfig(newConfig: EngineConfig) {
        PreferencesManager.setPendingConfig(this, newConfig)
        changed()
    }

    private fun changed() {
        OverlayService.instance?.onPendingConfigChanged()
        renderAll()
    }

    private fun paint(button: MaterialButton, chosen: Boolean, fill: Int, words: Int) {
        button.backgroundTintList = ColorStateList.valueOf(getColor(if (chosen) fill else R.color.surface_variant))
        button.setTextColor(getColor(if (chosen) words else R.color.text_primary))
        button.strokeColor = ColorStateList.valueOf(getColor(if (chosen) fill else R.color.outline))
        button.isSelected = chosen
    }

    private fun renderStrength(cfg: EngineConfig) {
        for ((elo, btn) in levelButtons) {
            val chosen = !cfg.fullPower && cfg.elo == elo
            paint(btn, chosen, R.color.accent, R.color.on_accent)
            ViewCompat.setStateDescription(btn, if (chosen) "chosen" else null)
        }
        paint(binding.btnFullPower, cfg.fullPower, R.color.power, R.color.on_power)
        binding.btnFullPower.text = (if (cfg.fullPower) "Full power is on" else "Full power") +
            " (strongest, doesn't play like a person)"
        binding.sliderCustomElo.value = cfg.elo.toFloat()
        binding.tvCustomElo.text = if (cfg.fullPower) "Custom Elo: ${cfg.elo} (not used at full power)" else "Custom Elo: ${cfg.elo}"
    }

    /** One setting of the engine on the screen. Its parts carry "[name]" in their description, for the tests. */
    private inner class SettingRow(val option: AppContract.Option) {
        val box = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        private var toggle: SwitchMaterial? = null
        private val radios = mutableListOf<Pair<AppContract.Choice, MaterialRadioButton>>()
        private var slider: Slider? = null
        private var numberText: TextView? = null
        private val note = words(13f, R.color.text_secondary)

        /** A number's steps, at most 100,000 of them on the slider. */
        private val stride = ((option.max - option.min) / option.step / 100_000L + 1L) * option.step
        private val steps = ((option.max - option.min) / stride).toInt()

        init {
            when (option.kind) {
                AppContract.Kind.SWITCH -> {
                    val view = SwitchMaterial(this@MainActivity).apply {
                        text = option.label
                        textSize = 14f
                        minHeight = dp(48)
                        setTextColor(ContextCompat.getColorStateList(context, R.color.setting_text))
                        thumbTintList = ContextCompat.getColorStateList(context, R.color.switch_thumb)
                        trackTintList = ContextCompat.getColorStateList(context, R.color.switch_track)
                        contentDescription = "${option.label} [${option.name}]"
                        setOnClickListener { set(isChecked.toString()) }
                    }
                    toggle = view
                    box.addView(view, full())
                }
                AppContract.Kind.CHOICE -> {
                    box.addView(words(14f, R.color.text_primary).apply { text = option.label }, full())
                    val group = RadioGroup(this@MainActivity)
                    for (choice in option.choices) {
                        val view = MaterialRadioButton(this@MainActivity).apply {
                            id = View.generateViewId()
                            text = choice.label
                            textSize = 14f
                            minHeight = dp(48)
                            setTextColor(ContextCompat.getColorStateList(context, R.color.setting_text))
                            buttonTintList = ContextCompat.getColorStateList(context, R.color.setting_button)
                            contentDescription = "${choice.label} [${option.name}=${choice.value}]"
                            setOnClickListener { set(choice.value) }
                        }
                        radios.add(choice to view)
                        group.addView(view, full())
                    }
                    box.addView(group, full())
                }
                AppContract.Kind.NUMBER -> {
                    val text = words(14f, R.color.text_primary)
                    numberText = text
                    box.addView(text, full())
                    if (steps > 0) {
                        val view = Slider(this@MainActivity).apply {
                            valueFrom = 0f
                            valueTo = steps.toFloat()
                            stepSize = 1f
                            isTickVisible = false
                            setLabelFormatter { number(it) }
                            thumbTintList = ColorStateList.valueOf(getColor(R.color.accent))
                            trackActiveTintList = ColorStateList.valueOf(getColor(R.color.accent))
                            trackInactiveTintList = ColorStateList.valueOf(getColor(R.color.outline))
                            contentDescription = "${option.label} [${option.name}]"
                            addOnChangeListener { _, at, fromUser -> if (fromUser) set(number(at)) }
                        }
                        slider = view
                        box.addView(view, full())
                    }
                }
            }
            if (option.help.isNotEmpty()) box.addView(words(13f, R.color.text_secondary).apply { text = option.help }, full())
            box.addView(note, full())
        }

        private fun number(at: Float): String = (option.min + Math.round(at) * stride).toString()

        private fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        private fun words(size: Float, colour: Int) = TextView(this@MainActivity).apply {
            textSize = size
            setTextColor(getColor(colour))
        }

        private fun set(value: String) {
            PreferencesManager.setEngineSetting(this@MainActivity, option.name, value)
            changed()
        }

        fun show(value: AppContract.Value, brainThere: Boolean) {
            box.visibility = if (value.shown) View.VISIBLE else View.GONE
            toggle?.let {
                it.isChecked = value.value == "true"
                it.isEnabled = brainThere || option.needsBrain.isEmpty()
            }
            for ((choice, radio) in radios) {
                radio.isChecked = choice.value == value.value
                radio.isEnabled = brainThere || choice.value !in option.needsBrain
            }
            numberText?.text = "${option.label}: ${value.value}"
            slider?.value = (((value.value.toLongOrNull() ?: option.min) - option.min) / stride).toFloat().coerceIn(0f, steps.toFloat())
            val inUse = option.choices.firstOrNull { it.value == value.value }?.label
            note.text = when {
                value.heldBackForBrain && inUse != null ->
                    "The new brain's file is missing, so \"$inUse\" is used for now. Your choice is kept."
                value.heldBackForBrain -> "The new brain's file is missing, so this is off for now. Your choice is kept."
                else -> "The new brain's file is missing."
            }
            note.visibility = if (!brainThere && option.needsBrain.isNotEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun renderSettings(cfg: EngineConfig) {
        val view = engine ?: return
        val spec = view.entry.spec
        if (spec != drawnSpec) {
            drawnSpec = spec
            binding.layoutSettings.removeAllViews()
            settingRows.clear()
            for (option in spec.options) {
                val row = SettingRow(option)
                settingRows.add(row)
                binding.layoutSettings.addView(row.box)
            }
        }
        val values = AppContract.values(spec, cfg.settings, view.brainThere)
        for (row in settingRows) row.show(values.getValue(row.option.name), view.brainThere)
        // The AI chip only serves the old brain.
        val chip = if (values["Brain"]?.value == "Allie") View.GONE else View.VISIBLE
        binding.switchAiChip.visibility = chip
        binding.tvAiChip.visibility = chip
        binding.switchAiChip.isChecked = PreferencesManager.isAiChipEnabled(this)
    }

    // ----- what is going on -----------------------------------------------------------------------------------

    private fun renderAll() {
        val status = OverlayService.instance?.getCurrentStatus()
        val cfg = PreferencesManager.getPendingConfig(this)
        renderStrength(cfg)
        renderSettings(cfg)
        renderStatus(status)
        renderPermissions()
    }

    private fun renderStatus(status: TrackerStatus?) {
        val service = OverlayService.instance
        // With this screen in front no board is to be seen, so what counts is what was true when he came here.
        val shown = status?.copy(boardNotFound = frozenBoardNotFound)
        binding.btnToggleOverlay.text = if (service != null) "Stop overlay" else "Start overlay"
        binding.btnToggleOverlay.isEnabled = service != null || !Installation.shared.running
        if (shown == null) {
            binding.tvEngineStatus.text = "Moodfish is off"
            binding.tvGameStatus.text = "Tap Start overlay, then open your game."
        } else {
            binding.tvEngineStatus.text =
                ScreenText.doing(shown, service?.isAssistanceActive == false, service?.currentReview != null)
            val levels = if (shown.activeConfig == shown.pendingConfig) shown.activeConfig.displayLabel()
            else "This game: ${shown.activeConfig.displayLabel()}. Next game: ${shown.pendingConfig.displayLabel()}."
            binding.tvGameStatus.text = "${ScreenText.gameLine(shown.gameStatus)}\n$levels"
        }
        renderProblem(shown)
        renderToday(status)
        renderEngine(status)
    }

    private fun renderToday(status: TrackerStatus?) {
        val view = engine
        val moods = view?.let {
            AppContract.values(it.entry.spec, PreferencesManager.getPendingConfig(this).settings, it.brainThere)["Moods"]
        }?.takeIf { it.shown }?.let { it.value == "true" }
        val mood = ScreenText.moodLine(moods, status)
        binding.tvMood.text = mood
        binding.tvMood.visibility = if (mood == null) View.GONE else View.VISIBLE

        val games = GameLog.all()
        binding.btnClearLog.visibility = if (games.isEmpty()) View.GONE else View.VISIBLE
        val lines = games.take(GAMES_SHOWN).map {
            "${it.dateText.substringAfter(' ')}  ${it.result} (${it.endedBy})\n${it.levelLabel}, ${it.mode}"
        }
        binding.tvGameLog.text = if (games.isEmpty()) "No games yet. Stopping the overlay forgets them."
        else (lines + listOfNotNull("…and ${games.size - GAMES_SHOWN} more".takeIf { games.size > GAMES_SHOWN })).joinToString("\n\n")
    }

    private fun renderEngine(status: TrackerStatus?) {
        val view = engine ?: return
        fun line(text: TextView, words: String?) {
            text.text = words
            text.visibility = if (words == null) View.GONE else View.VISIBLE
        }
        binding.tvEngine.text = Engines.title(view.entry)
        val brain = AppContract.values(view.entry.spec, PreferencesManager.getPendingConfig(this).settings, view.brainThere)["Brain"]
        line(binding.tvNewBrain, ScreenText.brainLine(brain?.value, view.brainThere, status?.brain))

        val running = overlayUp()
        val free = !running && !Installation.shared.running
        binding.btnUpdateEngine.isEnabled = free
        val back = view.previous
        binding.btnGoBack.visibility = if (back == null) View.GONE else View.VISIBLE
        if (back != null) binding.btnGoBack.text = "Go back to ${Engines.title(back)}" + if (back.name == EngineStore.OWN) " (came with the app)" else ""
        binding.btnGoBack.isEnabled = free
        binding.tvStopFirst.visibility = if (running) View.VISIBLE else View.GONE
        line(binding.tvLastUpdate, ScreenText.lastUpdate(view.last))
    }

    private fun renderProblem(status: TrackerStatus?) {
        val prefs = getSharedPreferences("moodfish_screen", Context.MODE_PRIVATE)
        val last = engine?.last
        val problem = ScreenText.problem(
            Settings.canDrawOverlays(this), hasNotifications(),
            ScreenText.failedUpdate(last, prefs.getLong(SEEN_FAILED, 0L)),
            status?.let { if (it.standIn == standInRead) it.copy(standIn = null) else it },
            status?.boardNotFound == true
        )
        binding.cardProblem.visibility = if (problem == null) View.GONE else View.VISIBLE
        if (problem == null) return
        binding.tvProblemText.text = problem.text
        binding.tvProblemAction.text = problem.action
        binding.cardProblem.setOnClickListener {
            when (problem.card) {
                ScreenText.Card.OVERLAY_PERMISSION -> openOverlaySettings()
                ScreenText.Card.NOTIFICATION_PERMISSION -> askForNotifications()
                ScreenText.Card.UPDATE_FAILED -> {
                    prefs.edit().putLong(SEEN_FAILED, last?.atMs ?: 0L).apply()
                    renderAll()
                }
                ScreenText.Card.NEW_GAME -> MaterialAlertDialogBuilder(this)
                    .setTitle("Needs a new game")
                    .setMessage("Start a new game from the first move, or tap Try again if your game is still on the screen.")
                    .setPositiveButton("Try again") { _, _ -> OverlayService.instance?.retryNeedsNewGame() }
                    .setNegativeButton("Close", null)
                    .show()
                ScreenText.Card.NO_MOVE -> OverlayService.instance?.askAgain()
                ScreenText.Card.STAND_IN -> {
                    standInRead = status?.standIn
                    renderAll()
                }
                ScreenText.Card.NO_BOARD -> MaterialAlertDialogBuilder(this)
                    .setTitle(ScreenText.NO_BOARD)
                    .setMessage("Open your game upright, make sure all 64 squares are visible, and close anything that covers the board.")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    private fun renderPermissions() {
        fun row(text: TextView, button: MaterialButton, fine: Boolean, yes: String, no: String) {
            text.text = if (fine) yes else no
            button.visibility = if (fine) View.GONE else View.VISIBLE
        }
        row(
            binding.tvOverlayStatus, binding.btnGrantOverlay, Settings.canDrawOverlays(this),
            "Display over other apps: allowed", "Display over other apps: not allowed yet"
        )
        row(
            binding.tvNotificationStatus, binding.btnNotifications, hasNotifications(),
            "Notifications: allowed", "Notifications: turned off"
        )
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        row(
            binding.tvBatteryStatus, binding.btnBatteryExempt, pm.isIgnoringBatteryOptimizations(packageName),
            "Android's battery saving is off for Moodfish.", "Android's battery saving may stop Moodfish during a game."
        )
    }
}
