package com.chess.overlay

import android.content.Context
import android.content.Intent
import java.io.File

/**
 * Test hooks that start the AI chip's servers with any model, device, graph and cache, from extras on the intent that
 * opens the main screen (bench_gpu_server, bench_ponder_server, bench_*). The main screen is exported, so any app could
 * send them and replace the running AI chip server (CHECK-1.3 F18). The app we install is a debug build, so they are
 * off unless the hidden switch file files/bench_hooks exists (set it with run-as, as for the battery switches).
 */
object BenchHooks {
    const val SWITCH_FILE = "bench_hooks"

    /** Starts what the intent asks for, if allowed. True when it started something. */
    fun handle(context: Context, intent: Intent?): Boolean {
        val wantBenchGpu = intent?.getBooleanExtra("bench_gpu_server", false) == true
        val wantBenchPonder = intent?.getBooleanExtra("bench_ponder_server", false) == true
        if (!wantBenchGpu && !wantBenchPonder) return false
        UciLogger.init(context)
        if (!File(context.filesDir, SWITCH_FILE).exists()) {
            UciLogger.log("BENCH_HOOK_REFUSED gpu=$wantBenchGpu ponder=$wantBenchPonder (no files/$SWITCH_FILE)")
            return false
        }
        val bModel = intent!!.getStringExtra("bench_model") ?: "maia3-23m"
        val bDev = intent.getStringExtra("bench_dev") ?: "qnn-gpu"
        val bCkpt = intent.getStringExtra("bench_ckpt")
        val bGraph = intent.getStringExtra("bench_graph")
        val bCache = intent.getStringExtra("bench_cache")?.takeIf { it != "none" } ?: "maia_gpu_ctx.onnx"
        val bOpts = intent.getStringExtra("bench_opts") ?: ""
        val bpDev = intent.getStringExtra("bench_ponder_dev") ?: "qnn-htp-fp16"
        val bpGraph = intent.getStringExtra("bench_ponder_graph")
        val bpCache = intent.getStringExtra("bench_ponder_cache")?.takeIf { it != "none" } ?: "maia23_ponder_snp_htp_fp16.onnx"
        val bpOpts = intent.getStringExtra("bench_ponder_opts") ?: bOpts
        UciLogger.log("BENCH_HOOK_ALLOWED gpu=$wantBenchGpu ponder=$wantBenchPonder")
        Thread {
            if (wantBenchGpu) {
                val sock = MaiaQnnServer.startEx(
                    context,
                    modelName = bModel,
                    device = bDev,
                    ckptOverride = bCkpt,
                    graphOverride = bGraph,
                    cacheName = bCache,
                    extraOpts = bOpts
                )
                UciLogger.log("BENCH_GPU_SERVER model=$bModel dev=$bDev sock=${sock ?: "FAILED"}")
            }
            if (wantBenchPonder) {
                val pSock = MaiaQnnServer.startPonderEx(
                    context,
                    modelName = "maia3-23m-ponder",
                    device = bpDev,
                    ckptOverride = null,
                    graphOverride = bpGraph,
                    cacheName = bpCache,
                    extraOpts = bpOpts
                )
                UciLogger.log("BENCH_PONDER_SERVER model=maia3-23m-ponder dev=$bpDev sock=${pSock ?: "FAILED"}")
            }
        }.start()
        return true
    }
}
