package com.chess.overlay

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.GridLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.chess.overlay.databinding.ActivityMainBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val levelButtons = mutableListOf<Pair<Int, MaterialButton>>()
    private var suppressUiCallbacks = false
    private var frozenBoardNotFound = false

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    private val requestScreenCapture =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) {
                val serviceIntent = Intent(this, OverlayService::class.java).apply {
                    putExtra(OverlayService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(OverlayService.EXTRA_DATA, data)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                updateOverlayToggleButton(true)
                Toast.makeText(this, "Moodfish Overlay started", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Screen capture permission is required to read the board", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OldGameFiles.remove(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBarInsets()
        buildLevelButtons()
        setupButtons()
        setupControls()
        syncConfigViews(PreferencesManager.getPendingConfig(this))
        renderStatus(OverlayService.instance?.getCurrentStatus())
        renderGameLog()
        handleTileLaunchIntent(intent)
        // F18: test hooks only with the hidden switch file files/bench_hooks.
        BenchHooks.handle(applicationContext, intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleTileLaunchIntent(intent)
    }

    private fun handleTileLaunchIntent(launchIntent: Intent?) {
        if (launchIntent?.getBooleanExtra(OverlayTileService.EXTRA_START_FROM_TILE, false) != true) return
        launchIntent.removeExtra(OverlayTileService.EXTRA_START_FROM_TILE)
        // Opened again from Recents, Android delivers the old intent a second time; nobody asked for a start then.
        if (launchIntent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (OverlayService.instance == null) {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Turn on Display over other apps first", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                startOverlayCaptureFlow()
            }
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
        requestScreenCapture.launch(captureIntent)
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
                updateOverlayToggleButton(running)
                if (!running) renderStatus(null)
            }
        }
        OverlayService.onStatusChanged = { status ->
            runOnUiThread {
                renderStatus(status)
            }
        }
        OverlayService.onGameLogChanged = {
            runOnUiThread {
                renderGameLog()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        OverlayService.onServiceStateChanged = null
        OverlayService.onStatusChanged = null
        OverlayService.onGameLogChanged = null
    }

    override fun onResume() {
        super.onResume()
        frozenBoardNotFound = OverlayService.instance?.getCurrentStatus()?.boardNotFound == true
        updatePermissionStates()
        syncConfigViews(PreferencesManager.getPendingConfig(this))
        renderStatus(OverlayService.instance?.getCurrentStatus())
        renderGameLog()
    }

    private fun buildLevelButtons() {
        val density = resources.displayMetrics.density
        val marginPx = (3 * density).toInt()
        binding.gridLevels.removeAllViews()
        levelButtons.clear()

        EngineConfig.LEVEL_PRESETS.forEachIndexed { idx, elo ->
            val levelNum = idx + 1
            val labelText = "Level $levelNum\n$elo"
            val span = SpannableString(labelText).apply {
                val nl = labelText.indexOf('\n')
                setSpan(RelativeSizeSpan(0.76f), nl + 1, labelText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(0xFFB0BEC5.toInt()), nl + 1, labelText.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val btn = MaterialButton(this).apply {
                text = span
                isAllCaps = false
                minHeight = (50 * density).toInt()
                setPadding((4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt())
                cornerRadius = (10 * density).toInt()
                strokeWidth = (1 * density).toInt().coerceAtLeast(1)
                setTextColor(Color.WHITE)
                textSize = 13f
                setOnClickListener {
                    val cur = PreferencesManager.getPendingConfig(this@MainActivity)
                    applyConfig(cur.copy(elo = elo, fullPower = false))
                }
            }
            val lp = GridLayout.LayoutParams().apply {
                width = 0
                height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(idx % 3, 1f)
                rowSpec = GridLayout.spec(idx / 3)
                setMargins(marginPx, marginPx, marginPx, marginPx)
            }
            btn.layoutParams = lp
            binding.gridLevels.addView(btn)
            levelButtons.add(elo to btn)
        }
    }

    @SuppressLint("BatteryLife")
    private fun setupButtons() {
        binding.btnGrantOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                Toast.makeText(this, "Overlay permission already granted", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnBatteryExempt.setOnClickListener {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            } else {
                Toast.makeText(this, "Already exempt from battery optimisation", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnNotices.setOnClickListener {
            startActivity(Intent(this, NoticesActivity::class.java))
        }

        binding.btnClearLog.setOnClickListener {
            GameLog.clear()
            renderGameLog()
        }

        binding.btnFullPower.setOnClickListener {
            val cur = PreferencesManager.getPendingConfig(this)
            applyConfig(cur.copy(fullPower = !cur.fullPower))
        }

        binding.btnToggleOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Please grant Overlay permission first", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (OverlayService.instance != null) {
                stopService(Intent(this, OverlayService::class.java))
                updateOverlayToggleButton(false)
                renderStatus(null)
                Toast.makeText(this, "Overlay stopped", Toast.LENGTH_SHORT).show()
            } else {
                startOverlayCaptureFlow()
            }
        }
    }

    private fun setupControls() {
        binding.sliderCustomElo.addOnChangeListener { _, value, fromUser ->
            if (!fromUser || suppressUiCallbacks) return@addOnChangeListener
            binding.tvCustomElo.text = "Custom Elo: ${value.toInt()}"
        }
        binding.sliderCustomElo.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) {
                if (suppressUiCallbacks) return
                val elo = slider.value.toInt()
                val cur = PreferencesManager.getPendingConfig(this@MainActivity)
                applyConfig(cur.copy(elo = elo, fullPower = false))
            }
        })

        binding.rgMode.setOnCheckedChangeListener { _, checkedId ->
            if (suppressUiCallbacks) return@setOnCheckedChangeListener
            val mode = if (checkedId == R.id.rbModePersistent) "Persistent" else "Calm"
            val cur = PreferencesManager.getPendingConfig(this)
            if (cur.mode != mode) {
                PreferencesManager.setEngineSetting(this, "Mode", mode)
                applyConfig(PreferencesManager.getPendingConfig(this))
            }
        }

        binding.switchNewBrain.setOnCheckedChangeListener { _, isChecked ->
            if (suppressUiCallbacks) return@setOnCheckedChangeListener
            PreferencesManager.setEngineSetting(this, "Brain", if (isChecked) "Allie" else "Classic")
            OverlayService.instance?.onPendingConfigChanged()
            syncConfigViews(PreferencesManager.getPendingConfig(this))
            renderStatus(OverlayService.instance?.getCurrentStatus())
            Toast.makeText(
                this,
                if (isChecked) "New brain ON (applies next overlay start)" else "New brain OFF (applies next overlay start)",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.switchMoods.setOnCheckedChangeListener { _, isChecked ->
            if (suppressUiCallbacks) return@setOnCheckedChangeListener
            PreferencesManager.setEngineSetting(this, "Moods", isChecked.toString())
            OverlayService.instance?.onPendingConfigChanged()
            renderMood(OverlayService.instance?.getCurrentStatus())
            Toast.makeText(this, if (isChecked) "Moods ON (applies next game)" else "Moods OFF (applies next game)", Toast.LENGTH_SHORT).show()
        }

        binding.switchAiChip.setOnCheckedChangeListener { _, isChecked ->
            if (suppressUiCallbacks) return@setOnCheckedChangeListener
            PreferencesManager.setAiChipEnabled(this, isChecked)
            Toast.makeText(
                this,
                if (isChecked) "AI chip ON (applies next overlay start)" else "AI chip OFF (CPU, applies next overlay start)",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun renderMood(status: TrackerStatus?) {
        binding.tvMood.text = when {
            Engines.values(this, PreferencesManager.getPendingConfig(this))["Moods"]?.value != "true" -> "Mood: off. Every game is played at the level you set."
            status == null -> "Mood: drawn when the overlay starts."
            status.mood == null -> "Mood: from the next game."
            else -> "Mood: ${status.mood}"
        }
    }

    private fun syncConfigViews(cfg: EngineConfig) {
        suppressUiCallbacks = true
        try {
            val accentColor = ContextCompat.getColor(this, R.color.accent)
            for ((elo, btn) in levelButtons) {
                val selected = !cfg.fullPower && cfg.elo == elo
                btn.backgroundTintList = ColorStateList.valueOf(if (selected) accentColor else 0xFF263238.toInt())
                btn.strokeColor = ColorStateList.valueOf(if (selected) 0xFF81C784.toInt() else 0xFF455A64.toInt())
            }
            binding.btnFullPower.backgroundTintList = ColorStateList.valueOf(
                if (cfg.fullPower) 0xFFD84315.toInt() else 0xFF263238.toInt()
            )
            binding.btnFullPower.text = if (cfg.fullPower) {
                "Full power: ON (UCI_LimitStrength false)"
            } else {
                "Full power (UCI_LimitStrength false)"
            }
            binding.sliderCustomElo.value = cfg.elo.toFloat()
            binding.tvCustomElo.text = if (cfg.fullPower) {
                "Custom Elo: ${cfg.elo} (inactive in Full power)"
            } else {
                "Custom Elo: ${cfg.elo}"
            }
            if (cfg.mode == "Persistent") {
                binding.rbModePersistent.isChecked = true
            } else {
                binding.rbModeCalm.isChecked = true
            }
            binding.switchMoods.isChecked = (Engines.values(this, cfg)["Moods"]?.value == "true")
            binding.switchAiChip.isChecked = PreferencesManager.isAiChipEnabled(this)
            val installed = Engines.brainThere(this)
            val on = (Engines.values(this, cfg)["Brain"]?.value == "Allie")
            binding.switchNewBrain.isEnabled = installed
            binding.switchNewBrain.isChecked = on
            binding.tvNewBrain.text = when {
                !installed -> "Not on this phone yet: the PC puts it here (0.8 GB). Until then the old brain plays."
                on -> "Plays, thinks and slips like real people of the level. Calm, Persistent and the AI chip don't matter while it's on."
                else -> "Off: the old brain plays, with the settings above."
            }
            binding.tvEngine.text = Engines.title(Engines.inUse(this))
            binding.rbModeCalm.isEnabled = !on
            binding.rbModePersistent.isEnabled = !on
            binding.switchAiChip.isEnabled = !on
        } finally {
            suppressUiCallbacks = false
        }
    }

    private fun applyConfig(newConfig: EngineConfig) {
        val saved = PreferencesManager.setPendingConfig(this, newConfig)
        OverlayService.instance?.onPendingConfigChanged()
        syncConfigViews(saved)
        renderStatus(OverlayService.instance?.getCurrentStatus())
        Toast.makeText(
            this,
            "${saved.displayLabel()}, ${Engines.playStyle(this, saved)} (applies next game)",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun renderStatus(status: TrackerStatus?) {
        val pendingCfg = PreferencesManager.getPendingConfig(this)
        renderMood(status)
        if (status == null) {
            binding.tvEngineStatus.text = "Moodfish: not running"
            binding.tvGameStatus.text = "Start the overlay to launch Moodfish (single process tree)."
            binding.tvLevelStatus.text = "Next game: ${pendingCfg.displayLabel()}, ${Engines.playStyle(this, pendingCfg)}"
            binding.tvClockStatus.text = "Clock: —"
            updateProblemBanner(null)
            return
        }

        val stateWord = when (status.engineState) {
            EngineState.LOADING -> "Loading Moodfish…"
            EngineState.READY -> "ready"
            EngineState.THINKING -> "thinking"
            EngineState.RESTARTING -> "restarting"
            EngineState.NOT_RUNNING -> "not running"
        }
        binding.tvEngineStatus.text = "Moodfish: $stateWord"
        binding.tvGameStatus.text = "${status.gameStatus} (${status.moveCount} plies)"
        binding.tvLevelStatus.text = if (status.activeConfig == status.pendingConfig) {
            "${status.activeConfig.displayLabel()}, ${Engines.playStyle(this, status.activeConfig)}"
        } else {
            "Active game: ${status.activeConfig.displayLabel()}, ${Engines.playStyle(this, status.activeConfig)} | " +
                "Next game: ${status.pendingConfig.displayLabel()}, ${Engines.playStyle(this, status.pendingConfig)}"
        }
        binding.tvClockStatus.text = "Clock: ${status.lastClockSummary}"
        updateProblemBanner(status)
    }

    private fun updateProblemBanner(status: TrackerStatus? = OverlayService.instance?.getCurrentStatus()) {
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
        when {
            !hasOverlay -> {
                binding.cardProblem.visibility = View.VISIBLE
                binding.tvProblemText.text = "Display over other apps is turned off."
                binding.tvProblemAction.text = "Turn on"
                binding.cardProblem.setOnClickListener {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
            }
            !hasNotif -> {
                binding.cardProblem.visibility = View.VISIBLE
                binding.tvProblemText.text = "Notifications are turned off."
                binding.tvProblemAction.text = "Allow"
                binding.cardProblem.setOnClickListener {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
            status?.needsNewGame == true -> {
                binding.cardProblem.visibility = View.VISIBLE
                binding.tvProblemText.text = "Needs a new game. Start from move 1 or try again."
                binding.tvProblemAction.text = "Try again"
                binding.cardProblem.setOnClickListener {
                    OverlayService.instance?.let { svc ->
                        AlertDialog.Builder(this)
                            .setTitle("Needs a new game")
                            .setMessage("Moodfish lost track of the board. Start a new game from move 1, or tap Try again if your game is still on screen.")
                            .setPositiveButton("Try again") { _, _ ->
                                svc.getCurrentStatus()?.let {
                                    // Trigger retry by restarting tracker check cleanly
                                    svc.retryNeedsNewGame()
                                }
                            }
                            .setNegativeButton("Close", null)
                            .show()
                    }
                }
            }
            frozenBoardNotFound -> {
                binding.cardProblem.visibility = View.VISIBLE
                binding.tvProblemText.text = "Board not found. Make sure all 64 squares are visible."
                binding.tvProblemAction.text = "Fix"
                binding.cardProblem.setOnClickListener {
                    AlertDialog.Builder(this)
                        .setTitle("Board not found")
                        .setMessage("Open your chess app in portrait mode, make sure all 8×8 squares fit on screen, and close any popup covering the board.")
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
            else -> {
                binding.cardProblem.visibility = View.GONE
                binding.cardProblem.setOnClickListener(null)
            }
        }
    }

    private fun renderGameLog() {
        val entries = GameLog.all()
        if (entries.isEmpty()) {
            binding.tvGameLog.text = "No games since the overlay started. Stopping it forgets them."
            return
        }
        val sb = StringBuilder()
        for (e in entries.take(20)) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("${e.dateText} | ${e.levelLabel} | ${e.mode} | ${e.result} (${e.endedBy})")
        }
        if (entries.size > 20) {
            sb.append("\n…and ${entries.size - 20} more")
        }
        binding.tvGameLog.text = sb.toString()
    }

    private fun updatePermissionStates() {
        val hasOverlay = Settings.canDrawOverlays(this)
        binding.tvOverlayStatus.text = if (hasOverlay) {
            "Display over other apps: Granted"
        } else {
            "Display over other apps: Not Granted"
        }
        binding.btnGrantOverlay.isEnabled = !hasOverlay

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val exempt = pm.isIgnoringBatteryOptimizations(packageName)
        binding.tvBatteryStatus.text = if (exempt) {
            "Battery optimisation: Exempt"
        } else {
            "Battery optimisation: Not exempt"
        }
        binding.btnBatteryExempt.isEnabled = !exempt

        updateOverlayToggleButton(OverlayService.instance != null)
        updateProblemBanner()
    }

    private fun updateOverlayToggleButton(running: Boolean) {
        binding.btnToggleOverlay.text = if (running) {
            "Stop Overlay Service"
        } else {
            "Start Overlay Service"
        }
    }
}
