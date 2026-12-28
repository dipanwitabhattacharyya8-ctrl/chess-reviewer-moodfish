package replay

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.view.View
import android.view.WindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/** One version of the app with one set of switches, started on the stand-in phone. */
class Variant(val name: String, classes: File, val filesDir: File, w: Int, h: Int, dpi: Int, flags: List<String>, assets: File, prefs: Map<String, Any>, aiChip: Boolean = false, sameProcess: Variant? = null) {
    val loader: VariantLoader = sameProcess?.loader ?: VariantLoader(classes, Variant::class.java.classLoader)
    val ocr = FakeOcr()
    val windows = WindowManager(w, h)
    private val serviceClass = loader.loadClass("com.chess.overlay.OverlayService")
    val service: Any
    val tracker: Any
    private val capture: java.lang.reflect.Method
    val logLines = mutableListOf<Pair<Long, String>>()
    /** Every line the app logged, with the virtual time it was logged at (the log file has real time). */
    val timedLog = mutableListOf<Pair<Long, String>>()

    /** This version writes no log and no games to files (UciLogger has a tap to read along). */
    private val memoryOnly: Boolean

    init {
        val tap = try { loader.loadClass("com.chess.overlay.UciLogger").getField("tap") } catch (_: NoSuchFieldException) { null }
        memoryOnly = tap != null
        tap?.set(null, java.util.function.Consumer<String> { m -> synchronized(timedLog) { timedLog.add(Sim.now to m) } })
        if (memoryOnly && "replay_record" in flags) { // the recorder also wants the debug mode
            val c = loader.loadClass("com.chess.overlay.Events")
            c.getMethod("setDebug", Boolean::class.java).invoke(c.getField("INSTANCE").get(null), true)
        }
        val phone = Context.Phone()
        phone.filesDir = filesDir.apply { mkdirs() }
        // The launcher only has to exist; SimProcessBuilder answers in its place.
        phone.app.nativeLibraryDir = File(filesDir, "lib").apply { mkdirs() }.path
        File(phone.app.nativeLibraryDir, "libstockfish.so").writeText("")
        phone.res = android.content.res.Resources(w, h, dpi)
        phone.assets = android.content.res.AssetManager(assets)
        phone.services["window"] = windows
        phone.services["media_projection"] = android.media.projection.MediaProjectionManager()
        phone.prefs["moodfish_ai_chip"] = aiChip
        phone.prefs.putAll(prefs)
        Context.phone = phone
        for (f in flags) File(filesDir, f).writeText("")
        com.google.mlkit.vision.text.TextRecognition.shared = ocr
        android.os.Looper.queue = Sim.mainQueue
        android.util.Log.sink = java.util.function.BiConsumer { t, m ->
            if (t == "ScreenBoardTracker" && m.startsWith("Error")) Sim.failures.add(RuntimeException(m))
            // Versions up to 1.6 log to Android's log and a file. Since then the lines stay in memory: see the tap below.
            if (t == "MoodfishEngine" && !memoryOnly) synchronized(timedLog) { timedLog.add(Sim.now to m) }
        }
        android.graphics.Bitmap.bytesMoved = 0
        FakeEngine.trace.clear()

        service = serviceClass.getDeclaredConstructor().newInstance()
        serviceClass.getMethod("onCreate").invoke(service)
        val start = Intent().putExtra("media_projection_result_code", -1).putExtra("media_projection_data", Intent() as Any)
        serviceClass.getMethod("onStartCommand", Intent::class.java, Int::class.java, Int::class.java).invoke(service, start, 0, 1)
        tracker = get(service, "boardTracker")!!
        // The replay decides when a tick happens, not the 200 ms loop.
        for (job in listOf("pollJob", "frameStatsJob")) (get(tracker, job) as kotlinx.coroutines.Job?)?.cancel()
        capture = tracker.javaClass.getDeclaredMethod("captureAndProcess", Continuation::class.java).apply { isAccessible = true }
        Sim.drain()
    }

    fun get(o: Any, field: String): Any? = o.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(o)
    fun set(o: Any, field: String, v: Any?) = o.javaClass.getDeclaredField(field).apply { isAccessible = true }.set(o, v)
    fun call(o: Any, m: String): Any? = o.javaClass.getMethod(m).invoke(o)
    val highlight: View get() = get(service, "highlightView") as View
    val bubble: View get() = get(service, "bubbleView") as View

    /** The last tick's work; it goes on after [tick] while it waits for a text read. */
    var lastTick: kotlinx.coroutines.Job? = null
        private set

    fun tick(image: android.media.Image?) {
        var next = image
        android.media.ImageReader.source = java.util.function.Supplier { next.also { next = null } }
        lastTick = CoroutineScope(SimDispatcher).launch {
            suspendCoroutineUninterceptedOrReturn<Any?> { c -> capture.invoke(tracker, c) }
        }
        Sim.drain()
        android.media.ImageReader.source = java.util.function.Supplier { null }
    }

    /** The level and the style. Up to 1.6 the style was a field; since then it is one of the engine's settings. */
    private val config: String get() = get(tracker, "activeConfig")!!.let { c ->
        val style = try { get(c, "mode").toString() } catch (_: NoSuchFieldException) { ((get(c, "settings") as Map<*, *>)["Mode"] ?: "Calm").toString() }
        "elo=${get(c, "elo")} full=${get(c, "fullPower")} style=${style.uppercase()}"
    }

    /** Everything the app knows and shows after a tick. Two versions must agree on every line of it. */
    fun state(): String {
        val t = tracker
        val snap = get(t, "currentSnapshot")
        val rev = call(service, "getCurrentReview")
        return buildString {
            append("moves=").append((get(t, "moveList") as List<*>).joinToString(" "))
            append(" side=").append(snap?.let { get(it, "sideToMoveIsWhite") }).append(" fen=").append(snap?.let { board(get(it, "board") as Map<*, *>) })
            append(" white=").append(get(t, "userIsWhite")).append(" cfg=").append(config)
            append(" status=").append(get(t, "lastGameStatus")).append(" clock=").append(get(t, "lastClockSummary"))
            append(" my=").append(get(t, "myLastClockMs")).append(" opp=").append(get(t, "oppLastClockMs")).append(" inc=").append(get(t, "clockIncMs")).append(" init=").append(get(t, "clockInitialMs"))
            append(" need=").append(get(t, "needsNewGame")).append(" over=").append(get(t, "gameOver")).append(" resigned=").append(get(t, "gameResigned")).append(" logged=").append(get(t, "resultLoggedForCurrentGame"))
            append(" seen=").append(get(t, "hasActiveBoard")).append(" bounds=").append(get(t, "boardBounds"))
            append(" stash=").append((get(t, "lastLostGame")?.let { get(it, "moves") }))
            append(" arrow=").append(call(service, "getArrowMask")).append(" review=").append(rev?.let { get(it, "moveUci") })
            append(" hidden=").append(call(service, "isArrowHidden"))
            append(" pill=").append((get(service, "statusPillView") as android.widget.TextView).let { if (it.visibility == 0) it.text.toString() else "-" })
        }
    }

    private fun board(m: Map<*, *>): String = (0..63).joinToString("") { (m[Chess.name(it)] ?: '.').toString() }

    /** What the overlay windows look like now, to know whether the captured picture changed. */
    fun overlayKey(): String = windows.windows.keys.filter { it.visibility == 0 }.joinToString { "${it.screenX},${it.screenY},${it.width},${it.height},${it.invalidations},${(it as? android.widget.TextView)?.text}" }

    fun drawOverlays(px: IntArray, w: Int, h: Int) {
        for (v in windows.windows.keys) {
            if (v.visibility != 0) continue
            if (v is android.widget.TextView || v is android.widget.LinearLayout) {
                for (y in maxOf(0, v.screenY) until minOf(h, v.screenY + v.height)) java.util.Arrays.fill(px, y * w + maxOf(0, v.screenX), y * w + minOf(w, v.screenX + v.width), 0xFF181C24.toInt())
            } else {
                v.drawWindow(px, w, h)
            }
        }
    }

    fun uciLog(): List<String> {
        if (memoryOnly) return synchronized(timedLog) { timedLog.map { it.second } }
        val f = File(filesDir, "moodfish_uci.log")
        return if (f.exists()) f.readLines().map { it.drop(24) } else emptyList()
    }

    fun gameLog(): String {
        if (memoryOnly) {
            val c = loader.loadClass("com.chess.overlay.GameLog")
            return (c.getMethod("all").invoke(c.getField("INSTANCE").get(null)) as List<*>).joinToString(" | ") { e ->
                "${get(e!!, "result")}/${get(e, "endedBy")}/${get(e, "levelLabel")}/${get(e, "mode")}"
            }
        }
        val f = File(filesDir, "game_log.json")
        if (!f.exists()) return ""
        val a = org.json.JSONArray(f.readText())
        return (0 until a.length()).joinToString(" | ") { i -> a.getJSONObject(i).let { "${it.optString("result", "")}/${it.optString("endedBy", "")}/${it.optString("levelLabel", "")}/${it.optString("mode", "")}" } }
    }

    /**
     * Ends the run. The app itself is dropped, not stopped: its shutdown uses a real thread, which would make the last lines
     * of two equal runs differ.
     */
    fun finish() {
        Sim.drain()
        try {
            val c = loader.loadClass("com.chess.overlay.ReplayRecorder")
            c.getMethod("stop", String::class.java).invoke(c.getField("INSTANCE").get(null), "replay finished")
        } catch (_: ClassNotFoundException) { // 1.3.0 has no recorder
        }
        try {
            val c = loader.loadClass("com.chess.overlay.UciLogger")
            c.getMethod("flush").invoke(c.getField("INSTANCE").get(null))
        } catch (_: NoSuchMethodException) { // 1.3.0 never holds lines back
        }
    }

    companion object {
        fun rectOf(v: View, pad: Int) = Rect(v.screenX - pad, v.screenY - pad, v.screenX + v.width + pad, v.screenY + v.height + pad)
    }
}
