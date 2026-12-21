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

    @Volatile
    private var libLoaded = false
    @Volatile
    private var acceptThread: Thread? = null
    @Volatile
    var activeSocketPath: String? = null
        private set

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

    fun start(context: Context): String? = startEx(
        context = context,
        modelName = DEFAULT_MODEL,
        device = DEFAULT_DEVICE,
        ckptOverride = null,
        graphOverride = null,
        cacheName = CTX_FILE,
        extraOpts = DEFAULT_EXTRA_OPTS
    )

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
            stop()
            return try {
                ensureLibraryLoaded()
                val nativeDir = context.applicationInfo.nativeLibraryDir
                val ckpt = if (!ckptOverride.isNullOrEmpty()) ckptOverride else File(nativeDir, DEFAULT_CKPT).absolutePath
                val graphPath = if (!graphOverride.isNullOrEmpty()) {
                    graphOverride
                } else {
                    val graphFile = File(context.filesDir, GRAPH_ASSET)
                    if (!graphFile.exists() || graphFile.length() == 0L) {
                        context.assets.open(GRAPH_ASSET).use { inp ->
                            graphFile.outputStream().use { out -> inp.copyTo(out) }
                        }
                    }
                    graphFile.absolutePath
                }
                val cachePath = if (!cacheName.isNullOrEmpty()) File(context.filesDir, cacheName).absolutePath else ""
                val homeDir = File(context.filesDir, "moodfish_home").apply { mkdirs() }
                val sockFile = File(homeDir, SOCK_NAME)

                val res = nativeInitEx(
                    nativeDir,
                    ckpt,
                    modelName,
                    device,
                    cachePath,
                    graphPath,
                    sockFile.absolutePath,
                    extraOpts
                )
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

    fun stop() {
        synchronized(this) {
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
    }
}
