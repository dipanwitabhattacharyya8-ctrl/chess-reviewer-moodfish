package com.chess.overlay

import android.content.Context
import android.util.Log
import java.io.File

/**
 * In-process JNI host for Maia-3 79M Hexagon NPU inference via ORT-QNN (FP16, split-nopow graph).
 * Runs inside the app's classloader namespace so <uses-native-library libcdsprpc.so> applies.
 * ON by default when the "AI chip" setting is enabled; falls back to 79M CPU if disabled or init fails.
 */
object MaiaQnnServer {
    private const val TAG = "MaiaQnnServer"
    private const val DEFAULT_MODEL = "maia3-79m"
    private const val DEFAULT_DEVICE = "qnn-htp-fp16"
    private const val DEFAULT_CKPT = "libmaia3_79m.so"
    private const val GRAPH_ASSET = "maia3-79m-split-nopow.graph"
    private const val CTX_FILE = "maia79_snp_htp_fp16.onnx"
    private const val DEFAULT_EXTRA_OPTS = "rpc_control_latency=100;qnn_context_priority=high;htp_performance_mode=burst"
    private const val SOCK_NAME = "maia_qnn.sock"
    private const val PONDER_MODEL = "maia3-23m-ponder"
    private const val PONDER_CKPT = "libmaia3_23m_ponder.so"
    private const val PONDER_GRAPH_ASSET = "maia3-23m-ponder-split-nopow.graph"
    private const val PONDER_CTX_FILE = "maia23_ponder_snp_htp_fp16.onnx"
    private const val PONDER_SOCK_NAME = "maia_ponder.sock"

    @Volatile
    private var libLoaded = false
    @Volatile
    private var acceptThread: Thread? = null
    @Volatile
    private var ponderAcceptThread: Thread? = null
    @Volatile
    var activeSocketPath: String? = null
        private set
    @Volatile
    var activePonderSocketPath: String? = null
        private set

    private var startCount = 0L // guarded by `this`

    /** Starts the move server and returns its socket path with a token for [stopIfOwner]. */
    fun startOwned(context: Context): Pair<String?, Long> = synchronized(this) {
        val path = start(context)
        path to startCount
    }

    /** Stops the servers only if nobody has started a newer one since [owner] was handed out. */
    fun stopIfOwner(owner: Long) {
        synchronized(this) {
            if (owner == startCount) stop()
        }
    }

    private fun ensureLibraryLoaded() {
        if (!libLoaded) {
            synchronized(this) {
                if (!libLoaded) {
                    System.loadLibrary("maia_qnn_jni")
                    libLoaded = true
                }
            }
        }
    }

    private external fun nativeInit(
        nativeDir: String,
        ckptPath: String,
        device: String,
        cachePath: String,
        graphPath: String,
        sockPath: String
    ): String

    private external fun nativeInitEx(
        nativeDir: String,
        ckptPath: String,
        modelName: String,
        device: String,
        cachePath: String,
        graphPath: String,
        sockPath: String,
        extraOpts: String
    ): String

    private external fun nativeAcceptLoop()

    private external fun nativeStopServer()

    private external fun nativeInitPonderEx(
        nativeDir: String,
        ckptPath: String,
        modelName: String,
        device: String,
        cachePath: String,
        graphPath: String,
        sockPath: String,
        extraOpts: String
    ): String

    private external fun nativeAcceptPonderLoop()

    private external fun nativeStopPonderServer()

    fun start(context: Context): String? = startEx(
        context = context,
        modelName = DEFAULT_MODEL,
        device = DEFAULT_DEVICE,
        ckptOverride = null,
        graphOverride = null,
        cacheName = CTX_FILE,
        extraOpts = DEFAULT_EXTRA_OPTS
    )

    fun startPonder(context: Context): String? = startPonderEx(
        context = context,
        modelName = PONDER_MODEL,
        device = DEFAULT_DEVICE,
        ckptOverride = null,
        graphOverride = null,
        cacheName = PONDER_CTX_FILE,
        extraOpts = DEFAULT_EXTRA_OPTS
    )

    /**
     * Keeps the extracted graph identical to the one in the APK (an app update or an interrupted copy must not leave
     * an old or cut-off file behind). A changed graph also invalidates the compiled context cache made from it.
     */
    private fun extractGraphAsset(context: Context, assetName: String, cacheName: String?): String {
        val graphFile = File(context.filesDir, assetName)
        val wanted = context.assets.open(assetName).use { it.readBytes() }
        if (!graphFile.exists() || !graphFile.readBytes().contentEquals(wanted)) {
            if (graphFile.exists() && !cacheName.isNullOrEmpty()) {
                File(context.filesDir, cacheName).delete()
            }
            val tmp = File(context.filesDir, "$assetName.tmp")
            tmp.writeBytes(wanted)
            if (!tmp.renameTo(graphFile)) {
                tmp.delete()
                throw java.io.IOException("cannot replace $assetName")
            }
            UciLogger.log("AI_CHIP_GRAPH_REFRESHED $assetName bytes=${wanted.size}")
        }
        return graphFile.absolutePath
    }

    fun startEx(
        context: Context,
        modelName: String,
        device: String,
        ckptOverride: String? = null,
        graphOverride: String? = null,
        cacheName: String? = CTX_FILE,
        extraOpts: String = ""
    ): String? {
        synchronized(this) {
            startCount++
            stopMoveLocked()
            return try {
                ensureLibraryLoaded()
                val nativeDir = context.applicationInfo.nativeLibraryDir
                val ckpt = if (!ckptOverride.isNullOrEmpty()) ckptOverride else File(nativeDir, DEFAULT_CKPT).absolutePath
                val graphPath = if (!graphOverride.isNullOrEmpty()) graphOverride else extractGraphAsset(context, GRAPH_ASSET, cacheName)
                val cachePath = if (!cacheName.isNullOrEmpty()) File(context.filesDir, cacheName).absolutePath else ""
                val homeDir = File(context.filesDir, "moodfish_home").apply { mkdirs() }
                val sockFile = File(homeDir, SOCK_NAME)

                fun init() = nativeInitEx(
                    nativeDir,
                    ckpt,
                    modelName,
                    device,
                    cachePath,
                    graphPath,
                    sockFile.absolutePath,
                    extraOpts
                )
                val hadCache = cachePath.isNotEmpty() && File(cachePath).exists()
                var res = init()
                if (!res.startsWith("OK ") && hadCache) {
                    // A damaged cache would otherwise force the CPU fallback on every start: rebuild it once.
                    UciLogger.log("AI_CHIP_CACHE_RETRY first=$res")
                    File(cachePath).delete()
                    res = init()
                }
                UciLogger.log("AI_CHIP_INIT $res")
                Log.i(TAG, "nativeInitEx -> $res")
                if (!res.startsWith("OK ")) {
                    return null
                }
                activeSocketPath = sockFile.absolutePath
                val t = Thread({ nativeAcceptLoop() }, "MaiaQnnAccept").apply {
                    isDaemon = true
                    start()
                }
                acceptThread = t
                sockFile.absolutePath
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to start MaiaQnnServer", e)
                UciLogger.log("AI_CHIP_ERR ${e.javaClass.simpleName}: ${e.message}")
                activeSocketPath = null
                null
            }
        }
    }

    fun startPonderEx(
        context: Context,
        modelName: String,
        device: String,
        ckptOverride: String? = null,
        graphOverride: String? = null,
        cacheName: String? = PONDER_CTX_FILE,
        extraOpts: String = ""
    ): String? {
        synchronized(this) {
            stopPonderLocked()
            return try {
                ensureLibraryLoaded()
                val nativeDir = context.applicationInfo.nativeLibraryDir
                val ckpt = if (!ckptOverride.isNullOrEmpty()) ckptOverride else File(nativeDir, PONDER_CKPT).absolutePath
                val graphPath = if (!graphOverride.isNullOrEmpty()) graphOverride else extractGraphAsset(context, PONDER_GRAPH_ASSET, cacheName)
                val cachePath = if (!cacheName.isNullOrEmpty()) File(context.filesDir, cacheName).absolutePath else ""
                val homeDir = File(context.filesDir, "moodfish_home").apply { mkdirs() }
                val sockFile = File(homeDir, PONDER_SOCK_NAME)

                val res = nativeInitPonderEx(
                    nativeDir,
                    ckpt,
                    modelName,
                    device,
                    cachePath,
                    graphPath,
                    sockFile.absolutePath,
                    extraOpts
                )
                UciLogger.log("AI_CHIP_PONDER_INIT $res")
                Log.i(TAG, "nativeInitPonderEx -> $res")
                if (!res.startsWith("OK ")) {
                    return null
                }
                activePonderSocketPath = sockFile.absolutePath
                val t = Thread({ nativeAcceptPonderLoop() }, "MaiaQnnPonderAccept").apply {
                    isDaemon = true
                    start()
                }
                ponderAcceptThread = t
                sockFile.absolutePath
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to start MaiaQnnServer ponder slot", e)
                UciLogger.log("AI_CHIP_PONDER_ERR ${e.javaClass.simpleName}: ${e.message}")
                activePonderSocketPath = null
                null
            }
        }
    }

    private fun stopMoveLocked() {
        activeSocketPath = null
        if (!libLoaded) return
        try {
            nativeStopServer()
        } catch (e: Throwable) {
            Log.w(TAG, "nativeStopServer error: ${e.message}")
        }
        val t = acceptThread
        acceptThread = null
        if (t != null) {
            try {
                t.join(1000)
            } catch (_: InterruptedException) {}
        }
    }

    private fun stopPonderLocked() {
        activePonderSocketPath = null
        if (!libLoaded) return
        try {
            nativeStopPonderServer()
        } catch (e: Throwable) {
            Log.w(TAG, "nativeStopPonderServer error: ${e.message}")
        }
        val t = ponderAcceptThread
        ponderAcceptThread = null
        if (t != null) {
            try {
                t.join(1000)
            } catch (_: InterruptedException) {}
        }
    }

    fun stopPonder() {
        synchronized(this) {
            stopPonderLocked()
        }
    }

    fun stop() {
        synchronized(this) {
            stopPonderLocked()
            stopMoveLocked()
        }
    }
}
