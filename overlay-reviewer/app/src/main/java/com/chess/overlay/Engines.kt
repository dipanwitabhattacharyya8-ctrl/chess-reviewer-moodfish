package com.chess.overlay

import android.content.Context
import android.content.res.AssetManager
import java.io.File
import java.io.FileNotFoundException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The engines on this phone, with the user's settings: what the start, the trial of a new engine and the screen share. */
object Engines {
    /** What the engine subtracts from its wait for the hand and the reading: median from the user's own games (119 moves). */
    const val BOARD_DELAY_MS = 2300

    fun store(context: Context): EngineStore = EngineStore.of(context)

    fun nativeDir(context: Context): File = File(context.applicationInfo.nativeLibraryDir)

    // An engine's folder never changes, so its APP.json is read once. The status is drawn several times a second.
    private val seen = HashMap<String, EngineEntry>()

    /** The engine the next start plays with. */
    fun inUse(context: Context): EngineEntry {
        val store = store(context)
        val key = "${store.root.path}|${store.currentName()}|${store.brainId()}"
        return synchronized(seen) { seen.getOrPut(key) { store.inUse() } }
    }

    fun forgetSeen() = synchronized(seen) { seen.clear() }

    /** The new brain's weights are there, and the program that plays with them. */
    fun brainThere(context: Context, entry: EngineEntry = inUse(context)): Boolean =
        store(context).brainId() != null && helperThere(context, entry)

    private fun helperThere(context: Context, entry: EngineEntry): Boolean =
        listOfNotNull(entry.dir?.let { File(it, "bin/${NewBrain.HELPER}") }, File(nativeDir(context), NewBrain.HELPER)).any { it.isFile }

    fun values(context: Context, config: EngineConfig, entry: EngineEntry = inUse(context)): Map<String, AppContract.Value> =
        AppContract.values(entry.spec, config.settings, brainThere(context, entry))

    /** What the screen and the list of games call the way a level is played. */
    fun playStyle(context: Context, config: EngineConfig): String {
        val values = values(context, config)
        if (!config.fullPower && values["Brain"]?.value == "Allie") return NewBrain.LABEL
        return values["Mode"]?.value ?: config.mode
    }

    fun date(atSeconds: Long): String =
        if (atSeconds <= 0L) "" else SimpleDateFormat("d MMMM yyyy", Locale.US).format(Date(atSeconds * 1000))

    fun title(entry: EngineEntry): String = listOf(entry.title, date(entry.at)).filter { it.isNotEmpty() }.joinToString(", ")

    /** For dumpsys and the fault files. */
    fun label(entry: EngineEntry): String = "${title(entry)}, ${entry.commit.ifEmpty { "unknown" }}, ${entry.name}"

    /** Command and environment of a start. The home folder is made here. */
    fun launch(context: Context, entry: EngineEntry, maiaSock: String? = null, tasksetMask: String? = null): EngineLaunch.Command {
        val home = File(context.filesDir, "moodfish_home")
        File(home, "data").mkdirs()
        return EngineLaunch.of(nativeDir(context), home, entry.dir, NewBrain.dir(context).takeIf { brainThere(context, entry) }, maiaSock, tasksetMask)
    }

    fun options(context: Context, entry: EngineEntry, config: EngineConfig, advertised: Set<String>): List<String> =
        AppContract.setOptions(entry.spec, values(context, config, entry), advertised, config.elo, config.fullPower, BOARD_DELAY_MS)

    /** Tries a new engine as a real start would run it. */
    fun installer(context: Context): EngineInstaller {
        val app = context.applicationContext
        return EngineInstaller(store(app), trial = { entry ->
            // At a level: with full power the new brain isn't even started, and a broken one would pass.
            val config = PreferencesManager.getPendingConfig(app).copy(fullPower = false)
            val limits = entry.spec.limits   // the same as at a real start
            EngineTrial(EngineTrial.Timing(startMs = limits.startS * 1000L, readyMs = limits.readyS * 1000L)).run(
                launch(app, entry), entry.commit,
                options = { offered -> options(app, entry, config, offered) },
                // An engine from before APP.json never says whether the brain plays.
                needsBrain = { offered -> entry.spec.speaksApp && AppContract.sendsBrainValue(entry.spec, values(app, config, entry), offered) }
            )
        })
    }

    /** The file the PC put there; null when there is none. Takes long: not on the main thread. */
    fun installWaiting(context: Context, progress: (Float) -> Unit = {}): EngineInstaller.Outcome? {
        val installer = installer(context)
        if (installer.waiting() == null) return null
        return installer.installFromPc(progress).also { forgetSeen() }
    }

    private const val OWN_BRAIN = "brain"

    /** This phone has no brain, and the app brought one. */
    fun ownBrainWaits(context: Context): Boolean =
        store(context).brainId() == null && context.applicationContext.assets.list(OWN_BRAIN).orEmpty().contains(Manifest.FILE)

    /** Null when there is nothing to do. Takes long: not on the main thread. */
    fun installOwnBrain(context: Context, progress: (Float) -> Unit = {}): EngineInstaller.Outcome? {
        val assets = context.applicationContext.assets
        val open = { name: String ->
            try { assets.open("$OWN_BRAIN/$name", AssetManager.ACCESS_STREAMING) } catch (_: FileNotFoundException) { null }
        }
        return installer(context).installOwnBrain(open, progress).also { forgetSeen() }
    }
}
