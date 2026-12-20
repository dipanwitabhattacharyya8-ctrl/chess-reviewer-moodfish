package com.chess.overlay

import android.content.Context
import android.util.Log
import java.io.File

/**
 * In-process JNI host for Maia-3 GPU inference via ORT-QNN (Adreno OpenCL, FP32).
 * Runs inside the app's classloader namespace so <uses-native-library libOpenCL.so> applies.
 * Only loaded when the user enables the "AI chip" setting (off by default).
 */
object MaiaQnnServer {
    private const val TAG = "MaiaQnnServer"
    private const val GRAPH_ASSET = "maia3-23m-noeinsum.graph"
    private const val CTX_FILE = "maia_gpu_ctx.onnx"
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

    private external fun nativeAcceptLoop()

    private external fun nativeStopServer()

    fun start(context: Context): String? {
        synchronized(this) {
            stop()
            return try {
                ensureLibraryLoaded()
                val nativeDir = context.applicationInfo.nativeLibraryDir
                val ckpt = File(nativeDir, "libmaia3_23m.so").absolutePath
                val graphFile = File(context.filesDir, GRAPH_ASSET)
                if (!graphFile.exists() || graphFile.length() == 0L) {
                    context.assets.open(GRAPH_ASSET).use { inp ->
                        graphFile.outputStream().use { out -> inp.copyTo(out) }
                    }
                }
                val cacheFile = File(context.filesDir, CTX_FILE)
                val homeDir = File(context.filesDir, "moodfish_home").apply { mkdirs() }
                val sockFile = File(homeDir, SOCK_NAME)

                val res = nativeInit(
                    nativeDir,
                    ckpt,
                    "qnn-gpu",
                    cacheFile.absolutePath,
                    graphFile.absolutePath,
                    sockFile.absolutePath
                )
                UciLogger.log("AI_CHIP_INIT $res")
                Log.i(TAG, "nativeInit -> $res")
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
