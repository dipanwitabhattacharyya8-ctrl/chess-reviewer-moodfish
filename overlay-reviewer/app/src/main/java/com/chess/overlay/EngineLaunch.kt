package com.chess.overlay

import java.io.File

/** How an engine is started (LAST-APP.md section 4, "Start"). */
object EngineLaunch {
    const val LINKER = "/system/bin/linker64"
    const val TASKSET = "/system/bin/taskset"

    data class Command(val command: List<String>, val env: Map<String, String>)

    /**
     * [engineDir] is the installed engine's folder, null for the APK's own. [allieDir] is the brain's folder when there
     * is one, [maiaSock] the AI chip's server, [tasksetMask] only for tests on the phone.
     */
    fun of(
        nativeDir: File, homeDir: File, engineDir: File?, allieDir: File? = null, maiaSock: String? = null,
        tasksetMask: String? = null
    ): Command {
        // A bin/start replaces the app's launcher. Android lets an app run a file of its own storage only through the linker.
        val start = engineDir?.let { File(it, "bin/start") }?.takeIf { it.isFile }
        var command = if (start != null) listOf(LINKER, start.absolutePath) else listOf(File(nativeDir, "libstockfish.so").absolutePath)
        if (tasksetMask != null) command = listOf(TASKSET, tasksetMask) + command
        val env = LinkedHashMap<String, String>()
        env["HOME"] = homeDir.absolutePath
        env["XDG_DATA_HOME"] = File(homeDir, "data").absolutePath
        env["MOODFISH_APP"] = "1"
        env["MOODFISH_ENGINE_DIR"] = nativeDir.absolutePath
        if (engineDir != null) {
            env["MOODFISH_ENGINE_ZIP"] = File(engineDir, "engine.zip").absolutePath
            env["MOODFISH_UPDATE_DIR"] = engineDir.absolutePath
        }
        if (allieDir != null) env["MOODFISH_ALLIE_DIR"] = allieDir.absolutePath
        if (maiaSock != null) env["MOODFISH_MAIA_SOCK"] = maiaSock
        return Command(command, env)
    }
}
