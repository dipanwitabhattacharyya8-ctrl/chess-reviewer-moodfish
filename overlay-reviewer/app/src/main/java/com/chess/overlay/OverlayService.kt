package com.chess.overlay

import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.FileDescriptor
import java.io.PrintWriter

enum class StatusTone {
    INFO,
    WARNING,
    RESIGN
}

data class MoveReview(
    val fromSquare: String,
    val toSquare: String,
    val moveUci: String,
    val resigned: Boolean = false,
    val boardSnapshot: Map<String, Char>? = null,
    val userIsWhite: Boolean = true,
    /** F17: the search this move came from; the arrow is drawn only while that search is still the current one. */
    val evalGeneration: Long = -1L
)

class OverlayService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "media_projection_result_code"
        const val EXTRA_DATA = "media_projection_data"
        const val ACTION_THAT_WAS_WRONG = "com.chess.overlay.THAT_WAS_WRONG"
        const val ACTION_STOP = "com.chess.overlay.STOP"
        private const val RUNNING_CHANNEL = "moodfish_overlay_channel"
        private const val RUNNING_NOTIFICATION = 1001
        private const val ENDED_CHANNEL = "moodfish_ended_channel"
        private const val ENDED_NOTIFICATION = 1002
        private const val SCREEN_ON_CHECK_MS = 5_000L

        @Volatile
        var instance: OverlayService? = null
            private set

        var onServiceStateChanged: ((Boolean) -> Unit)? = null
        var onStatusChanged: ((TrackerStatus) -> Unit)? = null
        var onGameLogChanged: (() -> Unit)? = null
    }

    private val tag = "OverlayService"
    private lateinit var windowManager: WindowManager
    private var bubbleView: FloatingBubbleView? = null
    private var highlightView: BoardHighlightView? = null
    private var highlightParams: WindowManager.LayoutParams? = null // C10: set while the arrow's window follows the board
    private var statusPillView: TextView? = null
    private var resultBannerView: LinearLayout? = null
    private var resultBannerText: TextView? = null
    private var resultFixRow: LinearLayout? = null
    private var problemBannerView: LinearLayout? = null
    private var problemBannerText: TextView? = null
    private var boardTracker: ScreenBoardTracker? = null
    private var autoHideResultRunnable: Runnable? = null
    @Volatile
    private var arrowTemporarilyHidden = false

    @Volatile
    var isAssistanceActive = true
        private set

    @Volatile
    var currentReview: MoveReview? = null
        private set

    @Volatile
    private var isBoardVisible = false

    @Volatile
    private var lastStatus: TrackerStatus? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    /** What the notification says now; it is only posted again when this changes. */
    private var shownNotice: ScreenText.Notice? = null

    /** R4: Android ended the screen capture; nobody pressed Stop. */
    private var endedByAndroid = false
    private val screenOnCheck = object : Runnable {
        override fun run() {
            bubbleView?.keepScreenOn = boardTracker?.keepsScreenOn() == true
            mainHandler.postDelayed(this, SCREEN_ON_CHECK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        startForegroundServiceNotification()
        getSystemService(NotificationManager::class.java)?.cancel(ENDED_NOTIFICATION)
        if (!KeptGame.isThere(System.currentTimeMillis())) forgetEverything()
        BatterySwitches.load(this)
        OldAiFiles.remove(this)
        OldGameFiles.remove(this)
        // Not on the main thread, and after an installation that may still run.
        Thread({ Engines.store(applicationContext).cleanUp(); Engines.forgetSeen() }, "EngineCleanUp").start()
        AppExits.watchCrashes { saveFault(it, now = true) }
        val ends = AppExits.sinceLastLook(this)
        ends.forEach { Events.add(it) }
        ends.lastOrNull()?.let { saveFault(it) }
        AppExits.step(this, "overlay started")

        if (!Settings.canDrawOverlays(this)) {
            Log.e(tag, "SYSTEM_ALERT_WINDOW permission not granted; stopping OverlayService")
            stopSelf()
            return
        }

        if (!setupOverlayViews()) {
            stopSelf()
            return
        }

        instance = this
        onServiceStateChanged?.invoke(true)
        OverlayTileService.requestRefresh(this)
    }

    /** The moves, results, games and events of the last time, all of them in memory. The debug mode stays on. */
    private fun forgetEverything() {
        GameLog.clear()
        Events.clear()
    }

    /** files/fault-N.jsonl: the state and the events now. Off the caller's thread, unless the app is about to go down. */
    fun saveFault(reason: String, now: Boolean = false) {
        val events = Events.since()
        val write = {
            val state = try { boardTracker?.state() } catch (_: Throwable) { null } ?: JSONObject()
            val file = FaultFiles.save(filesDir, reason, state, events)
            if (file != null) Log.w(tag, "Fault saved: ${file.name}")
        }
        if (now) write() else Thread(write, "FaultFile").start()
    }

    /**
     * `adb shell dumpsys activity service com.chess.overlay/.OverlayService [what]`
     *   (nothing)     the present state and the events
     *   json          the state as one JSON line
     *   since N       the events after number N, one a line: number, tab, time, space, text (with the moves in debug mode)
     *   debug on|off  the debug mode: moves stay in the events, in memory only
     */
    override fun dump(fd: FileDescriptor?, out: PrintWriter, args: Array<out String>?) {
        val a = args.orEmpty()
        when (a.getOrNull(0)) {
            "debug" -> {
                Events.debug = a.getOrNull(1) == "on"
                // A recording holds pictures and moves: it ends with the debug mode it needs.
                if (!Events.debug) ReplayRecorder.stop("debug off")
                out.println("debug ${if (Events.debug) "on" else "off"}")
            }
            "since" -> for (e in Events.since(a.getOrNull(1)?.toLongOrNull() ?: 0L)) out.println("${e.seq}\t${Events.time(e.atMs)} ${e.raw ?: e.text}")
            "json" -> out.println(boardTracker?.state() ?: JSONObject())
            else -> {
                val state = boardTracker?.state()
                if (state == null) out.println("The overlay has no screen to look at yet.")
                else for (key in state.keys()) out.println("$key: " + when (val v = state.get(key)) {
                    is JSONObject -> v.keys().asSequence().joinToString(", ") { "$it=${v.get(it)}" }
                    else -> v
                })
                out.println("debug: ${if (Events.debug) "on" else "off"}")
                out.println("fault files: ${FaultFiles.list(filesDir).joinToString(" ") { it.name }.ifEmpty { "none" }}")
                val events = Events.since()
                out.println("events: ${events.size}")
                for (e in events) out.println("${Events.time(e.atMs)} ${e.raw ?: e.text}" + (e.durationMs?.let { " ($it ms)" } ?: ""))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // His own stop, so nothing is kept.
            endedByAndroid = false
            KeptGame.forget()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_THAT_WAS_WRONG) {
            if (boardTracker == null) {
                stopSelf()
            } else {
                Events.add("USER_SAID_WRONG")
                saveFault("USER_SAID_WRONG")
                Toast.makeText(this, "Noted. The PC can look at it now.", Toast.LENGTH_SHORT).show()
            }
            return START_NOT_STICKY
        }
        if (intent != null && boardTracker == null) {
            val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
            val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_DATA)
            }

            if (resultCode == Activity.RESULT_OK && data != null) {
                startScreenTracker(resultCode, data)
            } else {
                Log.w(tag, "Missing MediaProjection grant; stopping OverlayService")
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun startScreenTracker(resultCode: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            mpm.getMediaProjection(resultCode, data)
        } catch (e: Exception) {
            Log.e(tag, "Failed to obtain MediaProjection", e)
            stopSelf()
            return
        }

        if (projection == null) {
            stopSelf()
            return
        }

        val (width, height, dpi) = getScreenMetrics()
        val tracker = ScreenBoardTracker(
            context = this,
            mediaProjection = projection,
            screenWidth = width,
            screenHeight = height,
            screenDensityDpi = dpi,
            onProjectionStopped = {
                mainHandler.post {
                    endedByAndroid = true
                    stopSelf()
                }
            },
            onStatusChanged = { status ->
                val prevEngineState = lastStatus?.engineState
                lastStatus = status
                mainHandler.post {
                    bubbleView?.engineState = status.engineState
                    syncBubbleVisualState(status)
                    if (status.needsNewGame) {
                        problemBannerView?.visibility = if (isBoardVisible && isAssistanceActive) View.VISIBLE else View.GONE
                    } else {
                        problemBannerView?.visibility = View.GONE
                    }
                    if (status.engineState == EngineState.LOADING) {
                        if (!status.needsNewGame && !status.gameOver && !status.resigned) {
                            showLoadingMessage("Loading Moodfish…")
                        }
                    } else if (prevEngineState == EngineState.LOADING) {
                        when {
                            status.needsNewGame -> showStatusMessage("Needs a new game", StatusTone.WARNING)
                            status.gameOver -> showStatusMessage("Game over", StatusTone.WARNING)
                            status.resigned -> showStatusMessage("Moodfish resigns", StatusTone.RESIGN)
                            currentReview == null -> statusPillView?.visibility = View.GONE
                        }
                    }
                    updateNotification()
                    onStatusChanged?.invoke(status)
                }
            },
            kept = KeptGame.take(System.currentTimeMillis())
        )
        boardTracker = tracker
        tracker.onFault = { saveFault(it) }
        tracker.start()
        mainHandler.post(screenOnCheck)
    }

    /** R4: says why there are no more arrows; a tap starts the overlay again, and the game goes on. */
    private fun tellThatAndroidEndedIt(gameUnderWay: Boolean) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(ENDED_CHANNEL, "Moodfish stopped", NotificationManager.IMPORTANCE_HIGH))
        }
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true ||
            getSystemService(PowerManager::class.java)?.isInteractive == false
        // FP-2: a title is one line, and his phone cuts it after some 17 letters; so the reason stands in the text.
        val text = (if (locked) "The phone was locked." else "The screen reading has ended.") + " Tap to start it again." +
            if (gameUnderWay) " If you do it soon, your game goes on." else ""
        val start = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(OverlayTileService.EXTRA_START_FROM_TILE, true)
        manager.notify(ENDED_NOTIFICATION, NotificationCompat.Builder(this, ENDED_CHANNEL)
            .setContentTitle("Moodfish stopped")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setTimeoutAfter(KeptGame.KEEP_MS)
            .setContentIntent(PendingIntent.getActivity(this, 2, start, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build())
    }

    fun onPendingConfigChanged() {
        boardTracker?.onPendingConfigChanged()
    }

    fun notifyGameLogChanged() {
        mainHandler.post { onGameLogChanged?.invoke() }
    }

    fun getCurrentStatus(): TrackerStatus? = boardTracker?.getCurrentStatus() ?: lastStatus

    private fun getScreenMetrics(): Triple<Int, Int, Int> {
        val dpi = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // The capture is of the whole screen, also while this app has only a part of it (split screen).
            val bounds = windowManager.maximumWindowMetrics.bounds
            Triple(bounds.width(), bounds.height(), dpi)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            Triple(dm.widthPixels, dm.heightPixels, dm.densityDpi)
        }
    }

    private fun startForegroundServiceNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(RUNNING_CHANNEL, "Moodfish Overlay", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val notice = ScreenText.notice(null, paused = false, moveReady = false)
        shownNotice = notice
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(RUNNING_NOTIFICATION, runningNotification(notice), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(RUNNING_NOTIFICATION, runningNotification(notice))
        }
    }

    private fun runningNotification(notice: ScreenText.Notice): Notification {
        fun service(code: Int, action: String) = PendingIntent.getService(
            this, code, Intent(this, OverlayService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return NotificationCompat.Builder(this, RUNNING_CHANNEL)
            .setContentTitle(notice.title)
            .setContentText(notice.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.text))
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, 3, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(0, "Stop", service(4, ACTION_STOP))
            .addAction(0, "That was wrong", service(1, ACTION_THAT_WAS_WRONG))
            .build()
    }

    /** Main thread only. */
    private fun updateNotification() {
        if (instance !== this) return
        val notice = ScreenText.notice(lastStatus, !isAssistanceActive, currentReview != null)
        if (notice == shownNotice) return
        shownNotice = notice
        getSystemService(NotificationManager::class.java)?.notify(RUNNING_NOTIFICATION, runningNotification(notice))
    }

    private fun setupOverlayViews(): Boolean {
        val density = resources.displayMetrics.density

        val hlParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val hlView = BoardHighlightView(this).apply { visibility = View.GONE }
        if (BatterySwitches.current.boardSizedArrowWindow) {
            highlightParams = hlParams
            hlView.placeWhenDrawn = true
            hlView.onArrowOutsideWindow = { mainHandler.post { useWholeScreenForArrow() } }
        }

        val (screenW, screenH, _) = getScreenMetrics()
        val bubbleW = (78 * density).toInt()
        val bubbleH = (68 * density).toInt()
        val bubbleParams = WindowManager.LayoutParams(
            bubbleW,
            bubbleH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenW - bubbleW - (10 * density).toInt()).coerceAtLeast(0)
            // Park below the board AND below the bottom-right clock strip
            y = (screenH * 0.895f).toInt().coerceAtMost((screenH - bubbleH - (12 * density).toInt()).coerceAtLeast(0))
        }

        val bView = FloatingBubbleView(this, windowManager, bubbleParams).apply {
            onClickListener = { onBubbleClicked() }
            onLongClickListener = { toggleAssistance() }
            visibility = View.GONE
        }

        val pillBg = GradientDrawable().apply {
            setColor(0xEE181C24.toInt())
            cornerRadius = 18 * density
            setStroke((1.5f * density).toInt().coerceAtLeast(1), 0xFF4CAF50.toInt())
        }
        val sPill = TextView(this).apply {
            background = pillBg
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding((14 * density).toInt(), (7 * density).toInt(), (14 * density).toInt(), (7 * density).toInt())
            visibility = View.GONE
            gravity = Gravity.CENTER
        }
        val pillParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (36 * density).toInt()
        }

        val bannerBg = GradientDrawable().apply {
            setColor(0xF51A2029.toInt())
            cornerRadius = 16 * density
            setStroke((1.5f * density).toInt().coerceAtLeast(1), 0xFFFFB300.toInt())
        }
        val bText = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 2
            maxWidth = (195 * density).toInt()
            setPadding((8 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
        }
        val fBtn = TextView(this).apply {
            text = "Fix"
            setTextColor(0xFF0D1117.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isSingleLine = true
            gravity = Gravity.CENTER
            minWidth = (44 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = (6 * density).toInt() }
            background = GradientDrawable().apply {
                setColor(0xFFFFB300.toInt())
                cornerRadius = 10 * density
            }
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            setOnClickListener {
                autoHideResultRunnable?.let { mainHandler.removeCallbacks(it) }
                resultFixRow?.visibility = View.VISIBLE
            }
        }
        val topBannerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(bText)
            addView(fBtn)
        }
        fun makeFixChoice(label: String, bgHex: Int, onTap: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                background = GradientDrawable().apply {
                    setColor(bgHex)
                    cornerRadius = 8 * density
                }
                setPadding((10 * density).toInt(), (5 * density).toInt(), (10 * density).toInt(), (5 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins((4 * density).toInt(), 0, (4 * density).toInt(), 0) }
                setOnClickListener { onTap() }
            }
        }
        val fixRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, (6 * density).toInt(), 0, 0)
            visibility = View.GONE
            addView(makeFixChoice("Moodfish", 0xFF2E7D32.toInt()) { applyBannerFix("Moodfish won") })
            addView(makeFixChoice("Draw", 0xFF455A64.toInt()) { applyBannerFix("Draw") })
            addView(makeFixChoice("Opponent", 0xFFC62828.toInt()) { applyBannerFix("Opponent won") })
            addView(makeFixChoice("×", 0xFF37474F.toInt()) { hideResultBanner() })
        }
        val rBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = bannerBg
            setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
            visibility = View.GONE
            addView(topBannerRow)
            addView(fixRow)
        }
        val bannerParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            x = (10 * density).toInt()
            // Sit in the bottom-left pill slot clear of clocks and the right-side bubble
            y = (36 * density).toInt()
        }

        isBoardVisible = false

        val probBg = GradientDrawable().apply {
            setColor(0xF51A2029.toInt())
            cornerRadius = 16 * density
            setStroke((1.5f * density).toInt().coerceAtLeast(1), 0xFFEF5350.toInt())
        }
        val pText = TextView(this).apply {
            text = "Needs a new game"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isSingleLine = true
            setPadding((6 * density).toInt(), (1 * density).toInt(), (6 * density).toInt(), (3 * density).toInt())
        }
        val pBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(makeFixChoice("Try again", 0xFF2E7D32.toInt()) {
                problemBannerView?.visibility = View.GONE
                boardTracker?.retryAfterNeedsNewGame()
            })
            addView(makeFixChoice("Open app", 0xFF1565C0.toInt()) {
                startActivity(Intent(this@OverlayService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            })
            addView(makeFixChoice("×", 0xFF37474F.toInt()) {
                problemBannerView?.visibility = View.GONE
            })
        }
        val pBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = probBg
            setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
            visibility = View.GONE
            addView(pText)
            addView(pBtnRow)
        }
        val pParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            x = (10 * density).toInt()
            y = (16 * density).toInt()
        }

        return try {
            windowManager.addView(hlView, hlParams)
            windowManager.addView(sPill, pillParams)
            windowManager.addView(bView, bubbleParams)
            // FP-5: above the bubble, whose empty edge otherwise takes the taps on their last button.
            windowManager.addView(rBanner, bannerParams)
            windowManager.addView(pBanner, pParams)
            highlightView = hlView
            statusPillView = sPill
            resultBannerView = rBanner
            resultBannerText = bText
            resultFixRow = fixRow
            problemBannerView = pBanner
            problemBannerText = pText
            bubbleView = bView
            true
        } catch (e: Exception) {
            Log.e(tag, "Failed to attach overlay views", e)
            try { windowManager.removeView(hlView) } catch (_: Exception) {}
            try { windowManager.removeView(sPill) } catch (_: Exception) {}
            try { windowManager.removeView(bView) } catch (_: Exception) {}
            try { windowManager.removeView(rBanner) } catch (_: Exception) {}
            try { windowManager.removeView(pBanner) } catch (_: Exception) {}
            false
        }
    }

    private fun applyBannerFix(resultLabel: String) {
        hideResultBanner()
        boardTracker?.fixLoggedResult(resultLabel)
    }

    fun hideResultBanner() {
        mainHandler.post {
            autoHideResultRunnable?.let { mainHandler.removeCallbacks(it) }
            autoHideResultRunnable = null
            resultFixRow?.visibility = View.GONE
            resultBannerView?.visibility = View.GONE
        }
    }

    fun showResultBannerWithFix(label: String) {
        mainHandler.post {
            val banner = resultBannerView ?: return@post
            resultBannerText?.text = label
            resultFixRow?.visibility = View.GONE
            statusPillView?.visibility = View.GONE
            banner.visibility = if (isAssistanceActive) View.VISIBLE else View.GONE
            autoHideResultRunnable?.let { mainHandler.removeCallbacks(it) }
            val r = Runnable { hideResultBanner() }
            autoHideResultRunnable = r
            mainHandler.postDelayed(r, 8000L)
        }
    }

    fun getArrowMask(): OverlayArrowMask? {
        return highlightView?.getScreenArrowMask()
    }

    fun getBubbleScreenRect(): Rect? {
        val b = bubbleView ?: return null
        if (b.visibility != View.VISIBLE || b.width <= 0 || b.height <= 0) return null
        val loc = IntArray(2)
        b.getLocationOnScreen(loc)
        val pad = (2 * resources.displayMetrics.density).toInt().coerceAtLeast(4)
        return Rect(loc[0] - pad, loc[1] - pad, loc[0] + b.width + pad, loc[1] + b.height + pad)
    }

    fun getStatusPillScreenRect(): Rect? {
        val rects = listOfNotNull(
            statusPillView?.takeIf { it.visibility == View.VISIBLE && it.width > 0 && it.height > 0 },
            resultBannerView?.takeIf { it.visibility == View.VISIBLE && it.width > 0 && it.height > 0 }
        )
        if (rects.isEmpty()) return null
        val union = Rect()
        val loc = IntArray(2)
        rects.forEachIndexed { i, v ->
            v.getLocationOnScreen(loc)
            val pad = (4 * resources.displayMetrics.density).toInt().coerceAtLeast(6)
            val r = Rect(loc[0] - pad, loc[1] - pad, loc[0] + v.width + pad, loc[1] + v.height + pad)
            if (i == 0) union.set(r) else union.union(r)
        }
        return union
    }

    private fun onBubbleClicked() {
        if (!isAssistanceActive) {
            Toast.makeText(this, "Moodfish paused (long-press to resume)", Toast.LENGTH_SHORT).show()
            return
        }

        val status = getCurrentStatus()
        when {
            status?.engineState == EngineState.LOADING -> {
                Toast.makeText(this, "Loading Moodfish…", Toast.LENGTH_SHORT).show()
                return
            }
            status?.gameOver == true -> {
                showStatusMessage("Game over", StatusTone.WARNING)
                return
            }
            status?.needsNewGame == true -> {
                showStatusMessage("Needs a new game", StatusTone.WARNING)
                problemBannerView?.visibility = View.VISIBLE
                return
            }
            status?.resigned == true -> {
                showStatusMessage("Moodfish resigns", StatusTone.RESIGN)
                return
            }
        }

        if (status?.engineState == EngineState.NOT_RUNNING && currentReview == null) {
            askAgain()
            return
        }

        val hlView = highlightView ?: return
        if (hlView.isShowing) {
            hlView.dismiss()
            return
        }

        val review = currentReview
        if (review != null) {
            showReview(review)
            return
        }

        when (status?.engineState) {
            EngineState.THINKING -> Toast.makeText(this, "Moodfish is thinking...", Toast.LENGTH_SHORT).show()
            EngineState.RESTARTING -> Toast.makeText(this, "Restarting Moodfish...", Toast.LENGTH_SHORT).show()
            else -> Toast.makeText(this, "Waiting for Moodfish's move", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleAssistance() {
        isAssistanceActive = !isAssistanceActive
        bubbleView?.isAssistanceActive = isAssistanceActive
        if (!isAssistanceActive) {
            highlightView?.dismiss()
            statusPillView?.visibility = View.GONE
            hideResultBanner()
            problemBannerView?.visibility = View.GONE
            Toast.makeText(this, "Moodfish Overlay paused", Toast.LENGTH_SHORT).show()
        } else {
            syncBubbleVisualState(lastStatus)
            boardTracker?.onAssistanceResumed()
            Toast.makeText(this, "Moodfish Overlay active", Toast.LENGTH_SHORT).show()
        }
        updateNotification()
    }

    /** R6: a tap on the red bubble, or on the app's card, after every engine failed. */
    fun askAgain() {
        // The message also changes the screen, so a new picture comes even if the page stands still.
        Toast.makeText(this, "Asking Moodfish again…", Toast.LENGTH_SHORT).show()
        boardTracker?.askAgain()
    }

    fun retryNeedsNewGame() {
        mainHandler.post {
            problemBannerView?.visibility = View.GONE
            boardTracker?.retryAfterNeedsNewGame()
        }
    }

    private fun syncBubbleVisualState(status: TrackerStatus?) {
        val bv = bubbleView ?: return
        when {
            !isAssistanceActive -> {
                bv.bubbleState = BubbleColorState.PAUSED
                bv.problemShortLabel = null
            }
            status?.needsNewGame == true -> {
                bv.bubbleState = BubbleColorState.PROBLEM
                bv.problemShortLabel = "new game"
            }
            status?.engineState == EngineState.NOT_RUNNING -> {
                bv.bubbleState = BubbleColorState.PROBLEM
                bv.problemShortLabel = "problem"
            }
            status?.engineState == EngineState.LOADING ||
                status?.engineState == EngineState.THINKING ||
                status?.engineState == EngineState.RESTARTING -> {
                bv.bubbleState = BubbleColorState.THINKING
                bv.problemShortLabel = null
            }
            currentReview != null -> {
                bv.bubbleState = BubbleColorState.MOVE_READY
                bv.problemShortLabel = null
            }
            else -> {
                bv.bubbleState = BubbleColorState.WAITING
                bv.problemShortLabel = null
            }
        }
    }

    fun isArrowHidden(): Boolean = arrowTemporarilyHidden

    /** The board's place on the screen when the arrow was last drawn (F1). Null when no arrow is drawn. */
    @Volatile
    var arrowDrawnForBoard: Rect? = null
        private set

    fun isArrowShowing(): Boolean = !arrowTemporarilyHidden && highlightView?.isShowing == true

    /** F1: the board moved under the arrow; draw the arrow again where the board is now. */
    fun redrawArrowForBoard(board: Rect) {
        arrowDrawnForBoard = Rect(board)
        reshowCurrentReviewIfValid()
    }

    fun hideArrowTemporary(): Boolean {
        val wasVisible = !arrowTemporarilyHidden && (highlightView?.isShowing == true)
        if (!wasVisible && arrowTemporarilyHidden) return false
        arrowTemporarilyHidden = true
        mainHandler.post {
            highlightView?.dismissImmediate()
            if (lastStatus?.needsNewGame != true && lastStatus?.resigned != true && lastStatus?.gameOver != true) {
                statusPillView?.visibility = View.GONE
            }
        }
        return wasVisible
    }

    fun reshowCurrentReviewIfValid() {
        val rev = currentReview ?: return
        arrowTemporarilyHidden = false
        mainHandler.post {
            if (currentReview == rev && isAssistanceActive && isBoardVisible && !arrowTemporarilyHidden) {
                showReview(rev)
            }
        }
    }

    fun setLatestReview(review: MoveReview, autoShow: Boolean = true) {
        UciLogger.log("OVERLAY_REVIEW move=${review.moveUci} from=${review.fromSquare} to=${review.toSquare} resigned=${review.resigned} autoShow=$autoShow")
        // F10: a move that comes while the board is covered waits for the board, then shows when it matches again.
        arrowTemporarilyHidden = !isBoardVisible
        if (!isBoardVisible) UciLogger.log("ARROW_WAITS_FOR_BOARD why=move_while_covered move=${review.moveUci}")
        mainHandler.post {
            // F17: a move seen between the tracker's last check and this post makes the arrow out of date. Drawn now, it
            // would stay: a move changes 2 squares and hiding needs 4.
            if (review.evalGeneration >= 0L && boardTracker?.isEvaluationCurrent(review.evalGeneration) == false) {
                UciLogger.log("ARROW_DROPPED_STALE move=${review.moveUci}")
                return@post
            }
            currentReview = review
            bubbleView?.hasMoveAvailable = true
            syncBubbleVisualState(lastStatus)
            updateNotification()
            if (autoShow && isAssistanceActive && isBoardVisible) {
                arrowTemporarilyHidden = false
                showReview(review)
            } else if (!isBoardVisible) {
                // F31: the board was covered between the check above and this post. The arrow waits for it all the same.
                arrowTemporarilyHidden = true
            }
        }
    }

    fun showLoadingMessage(message: String) {
        mainHandler.post {
            val pill = statusPillView ?: return@post
            val bg = pill.background as? GradientDrawable
            bg?.setStroke((1.5f * resources.displayMetrics.density).toInt().coerceAtLeast(1), 0xFF42A5F5.toInt())
            pill.text = message
            pill.visibility = if (isAssistanceActive) View.VISIBLE else View.GONE
        }
    }

    fun showStatusMessage(message: String, tone: StatusTone) {
        mainHandler.post {
            val pill = statusPillView ?: return@post
            val bg = pill.background as? GradientDrawable
            val strokeColor = when (tone) {
                StatusTone.INFO -> 0xFF4CAF50.toInt()
                StatusTone.WARNING -> 0xFFFFB300.toInt()
                StatusTone.RESIGN -> 0xFFEF5350.toInt()
            }
            bg?.setStroke((1.5f * resources.displayMetrics.density).toInt().coerceAtLeast(1), strokeColor)
            pill.text = message
            pill.visibility = if (isBoardVisible && isAssistanceActive) View.VISIBLE else View.GONE
        }
    }

    fun clearReview() {
        currentReview = null
        arrowTemporarilyHidden = false
        arrowDrawnForBoard = null
        mainHandler.post {
            currentReview = null
            bubbleView?.hasMoveAvailable = false
            syncBubbleVisualState(lastStatus)
            updateNotification()
            highlightView?.dismiss()
            val st = lastStatus
            if (st?.needsNewGame != true && st?.resigned != true && st?.gameOver != true && st?.engineState != EngineState.LOADING) {
                statusPillView?.visibility = View.GONE
            }
        }
    }

    fun setBoardVisible(visible: Boolean) {
        if (isBoardVisible == visible) return
        isBoardVisible = visible
        if (!visible && currentReview != null && !arrowTemporarilyHidden) {
            // F10: the board is covered (the notification shade, another app). Its arrow comes back when the board does
            // and still matches the move's position.
            arrowTemporarilyHidden = true
            UciLogger.log("ARROW_WAITS_FOR_BOARD why=board_covered move=${currentReview?.moveUci}")
        }
        mainHandler.post {
            if (visible) {
                bubbleView?.visibility = View.VISIBLE
                val st = lastStatus
                when {
                    st?.engineState == EngineState.LOADING && isAssistanceActive -> showLoadingMessage("Loading Moodfish…")
                    st?.gameOver == true && isAssistanceActive -> showStatusMessage("Game over", StatusTone.WARNING)
                    st?.needsNewGame == true && isAssistanceActive -> {
                        showStatusMessage("Needs a new game", StatusTone.WARNING)
                        problemBannerView?.visibility = View.VISIBLE
                    }
                    st?.resigned == true && isAssistanceActive -> showStatusMessage("Moodfish resigns", StatusTone.RESIGN)
                }
            } else {
                bubbleView?.visibility = View.GONE
                problemBannerView?.visibility = View.GONE
                if (lastStatus?.engineState != EngineState.LOADING) {
                    statusPillView?.visibility = View.GONE
                    hideResultBanner()
                }
                highlightView?.dismissImmediate()
            }
        }
    }

    private fun showReview(review: MoveReview) {
        if (!isBoardVisible) return
        val snap = review.boardSnapshot
        if (snap != null) {
            val fromPiece = snap[review.fromSquare]
            if (fromPiece == null || fromPiece.isUpperCase() != review.userIsWhite) {
                UciLogger.log("OVERLAY_SKIP_BAD_ARROW move=${review.moveUci} from=${review.fromSquare} piece=${fromPiece ?: "EMPTY"} userIsWhite=${review.userIsWhite}")
                return
            }
        }
        val tracker = boardTracker ?: return
        val fromBounds = tracker.getSquareBounds(review.fromSquare)
        val toBounds = tracker.getSquareBounds(review.toSquare)
        arrowDrawnForBoard = tracker.currentBoardBounds()
        fitArrowWindowToBoard(tracker)
        highlightView?.showHighlight(fromBounds, toBounds, resigned = review.resigned, promotion = review.moveUci.getOrNull(4))

        val msg = if (review.resigned) {
            "Moodfish resigns"
        } else {
            "Moodfish's move: ${review.moveUci}"
        }
        showStatusMessage(msg, if (review.resigned) StatusTone.RESIGN else StatusTone.INFO)
    }

    /** C10. The window is hidden while there is no arrow, and moves only when the board does. */
    private fun fitArrowWindowToBoard(tracker: ScreenBoardTracker) {
        val params = highlightParams ?: return
        val view = highlightView ?: return
        val (screenW, screenH, _) = getScreenMetrics()
        val board = Rect(tracker.getSquareBounds("a1")).apply { union(tracker.getSquareBounds("h8")) }
        val next = ArrowWindow.fit(board, screenW, screenH, resources.displayMetrics.density, ArrowWindow.of(params)) ?: return
        try {
            params.x = next.left
            params.y = next.top
            params.width = next.width()
            params.height = next.height()
            windowManager.updateViewLayout(view, params)
        } catch (e: Exception) {
            Log.w(tag, "Could not size the arrow's window", e)
            useWholeScreenForArrow()
        }
    }

    private fun useWholeScreenForArrow() {
        val params = highlightParams ?: return
        val view = highlightView ?: return
        highlightParams = null
        UciLogger.log("ARROW_WINDOW whole screen")
        try {
            params.x = 0
            params.y = 0
            params.width = WindowManager.LayoutParams.MATCH_PARENT
            params.height = WindowManager.LayoutParams.MATCH_PARENT
            windowManager.updateViewLayout(view, params)
            view.invalidate()
        } catch (e: Exception) {
            Log.w(tag, "Could not reset the arrow's window", e)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        val kept = if (endedByAndroid) boardTracker?.whatToKeep() else null
        boardTracker?.stop()
        boardTracker = null
        currentReview = null
        lastStatus = null
        if (kept != null) {
            KeptGame.keep(kept)
            tellThatAndroidEndedIt(gameUnderWay = kept.game != null)
            // The games of this run are kept as long as the mood, and forgotten with it.
            Handler(Looper.getMainLooper()).postDelayed({
                if (instance == null && !KeptGame.isThere(System.currentTimeMillis())) forgetEverything()
            }, KeptGame.KEEP_MS + 1_000L)
        } else {
            KeptGame.forget()
            forgetEverything()
        }
        if (instance == this) {
            instance = null
            onServiceStateChanged?.invoke(false)
            onGameLogChanged?.invoke()
            OverlayTileService.requestRefresh(this)
        }
        mainHandler.removeCallbacksAndMessages(null)
        try { bubbleView?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        try { problemBannerView?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        try { resultBannerView?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        try { statusPillView?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        try { highlightView?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        bubbleView = null
        problemBannerView = null
        problemBannerText = null
        resultBannerView = null
        resultBannerText = null
        resultFixRow = null
        statusPillView = null
        highlightView = null
        highlightParams = null
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
