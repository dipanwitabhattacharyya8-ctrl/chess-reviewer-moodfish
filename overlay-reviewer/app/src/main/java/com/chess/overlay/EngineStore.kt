package com.chess.overlay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

/** What manifest.json of an engine file or a brain file says. */
data class Manifest(
    val kind: String,                       // "engine" or "brain"
    val format: Int,
    val app: Int,
    val commit: String,
    val at: Long,                           // seconds; the later engine is the newer one
    val name: String,
    val news: List<String>,
    val brain: String?,                     // the brain an engine needs
    val id: String?,                        // a brain's id
    val files: Map<String, Pair<Long, String>>   // name in the zip -> size, SHA-256
) {
    companion object {
        const val FILE = "manifest.json"
        const val MAX_BYTES = 65_536

        /** Null when it isn't a readable Moodfish manifest. Numbers above what this app knows are kept, to be refused with the right words. */
        fun parse(text: String): Manifest? = try {
            val o = JSONObject(text)
            val kind = o.opt("moodfish") as? String
            val listed = o.opt("files") as? JSONObject
            if ((kind != "engine" && kind != "brain") || listed == null) null else {
                val files = LinkedHashMap<String, Pair<Long, String>>()
                val keys = listed.keys()
                while (keys.hasNext()) {
                    val key = keys.next() as String
                    val v = listed.opt(key) as JSONArray
                    files[key] = (v.get(0) as Number).toLong() to (v.get(1) as String).lowercase()
                }
                val news = o.opt("news") as? JSONArray
                Manifest(
                    kind, version(o.opt("format")), version(o.opt("app")),
                    o.opt("commit") as? String ?: "", (o.opt("at") as? Number)?.toLong() ?: 0L, o.opt("name") as? String ?: "",
                    (0 until (news?.length() ?: 0)).mapNotNull { news!!.get(it) as? String },
                    (o.opt("brain") as? String)?.takeIf { it.isNotEmpty() }, o.opt("id") as? String, files
                )
            }
        } catch (_: Exception) {
            null
        } catch (_: StackOverflowError) {
            null
        }

        /** Missing is 1; a whole number an Int holds is itself; anything else counts as newer than this app. */
        private fun version(v: Any?): Int = if (v == null) 1
            else (v as? Number)?.toDouble()?.takeIf { it % 1.0 == 0.0 && it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }?.toInt() ?: Int.MAX_VALUE

        fun read(file: File): Manifest? = try {
            if (file.length() > MAX_BYTES) null else parse(file.readText())
        } catch (_: Exception) {
            null
        }
    }
}

/** An engine the app can start: one installed into files/engine, or the APK's [EngineStore.OWN] ([dir] null). */
data class EngineEntry(
    val name: String,          // the folder's name, or "own"
    val title: String,
    val commit: String,        // what the engine has to name at its start; empty if nobody knows
    val at: Long,              // seconds
    val brain: String?,
    val news: List<String>,
    val dir: File?,
    val spec: AppContract.Spec
)

/** The last installation. */
data class LastInstall(val atMs: Long, val what: String, val ok: Boolean, val why: String)

/**
 * The engines on the phone (LAST-APP.md section 4). In [root] (files/engine): one folder per engine, `current` and
 * `previous` (a folder's name or `own`), `last.json`. A damaged or missing file never stops a game: `own` plays then.
 * Changes survive the app being killed at any moment. [step] is told between two changes on disk, for the tests.
 */
class EngineStore(
    val root: File,
    val brainDir: File,
    private val ownZip: File,
    private val step: (String) -> Unit = {}
) {
    companion object {
        const val OWN = "own"
        const val STRIKES_OUT = 3
        /** push_brain.py puts these there without a manifest. */
        const val PUSHED_BRAIN = "allie-2.2"
        private val PUSHED_FILES = listOf("model.safetensors", "look.safetensors", "strength.json")

        /** Held by an installation from start to end, and by the clean-up, so they never run into each other. */
        val installLock = Any()
        private val stateLock = Any()

        fun of(context: Context): EngineStore = EngineStore(
            File(context.filesDir, "engine"), File(context.filesDir, "allie"),
            File(context.applicationInfo.nativeLibraryDir, "libmfpy_engine.so")
        )

        /** Written whole or not at all. */
        fun writeAtomically(file: File, text: String) {
            val tmp = File(file.parentFile, file.name + ".tmp")
            FileOutputStream(tmp).use {
                it.write(text.toByteArray())
                it.fd.sync()
            }
            if (!tmp.renameTo(file)) throw java.io.IOException("can't write ${file.name}")
        }
    }

    private val currentFile = File(root, "current")
    private val previousFile = File(root, "previous")
    private val nextFile = File(root, "next")
    private val lastFile = File(root, "last.json")

    // ----- current and previous ---------------------------------------------------------------------------------

    private fun line(file: File): String? = try {
        file.readText().trim().takeIf { it == OWN || isFolderName(it) }
    } catch (_: Exception) {
        null
    }

    private fun isFolderName(name: String) = name.matches(Regex("[A-Za-z0-9_+-][A-Za-z0-9._+-]{0,99}")) && !name.endsWith(".part")

    /**
     * The two names change together: both go into `next` first, which counts from the moment it is there. Whoever reads
     * finishes a change that was cut off.
     */
    private fun set(current: String, previous: String?) = synchronized(stateLock) {
        root.mkdirs()
        writeAtomically(nextFile, "$current\n${previous.orEmpty()}\n")
        step("next written")
        finish()
    }

    private fun finish() {
        if (!nextFile.exists()) return
        val lines = try { nextFile.readLines() } catch (_: Exception) { return }
        val current = lines.getOrNull(0)?.takeIf { it == OWN || isFolderName(it) } ?: OWN
        val previous = lines.getOrNull(1)?.takeIf { it == OWN || isFolderName(it) }
        writeAtomically(currentFile, "$current\n")
        step("current written")
        if (previous == null) previousFile.delete() else writeAtomically(previousFile, "$previous\n")
        step("previous written")
        nextFile.delete()
    }

    private fun names(): Pair<String, String?> = synchronized(stateLock) {
        try { finish() } catch (_: Exception) {}
        if (nextFile.exists()) {   // it couldn't be finished (no space): it counts all the same
            val lines = try { nextFile.readLines() } catch (_: Exception) { emptyList() }
            val current = lines.getOrNull(0)?.takeIf { it == OWN || isFolderName(it) }
            if (current != null) return current to lines.getOrNull(1)?.takeIf { it == OWN || isFolderName(it) }
        }
        (line(currentFile) ?: OWN) to line(previousFile)
    }

    fun currentName(): String = names().first
    fun previousName(): String? = names().second

    // ----- the engines --------------------------------------------------------------------------------------------

    private fun zipText(zip: File, name: String): String? = try {
        ZipFile(zip).use { z ->
            z.getEntry(name)?.let { e ->
                z.getInputStream(e).use { s ->
                    val buffer = ByteArray(Manifest.MAX_BYTES)
                    var n = 0
                    while (n < buffer.size) {
                        val got = s.read(buffer, n, buffer.size - n)
                        if (got < 0) break
                        n += got
                    }
                    String(buffer, 0, n, Charsets.UTF_8)
                }
            }
        }
    } catch (_: Exception) {
        null
    }

    /** The APK's engine. */
    fun own(): EngineEntry {
        val build = try { zipText(ownZip, "BUILD.json")?.let { JSONObject(it) } } catch (_: Exception) { null }
        val spec = AppContract.parse(zipText(ownZip, "APP.json"))
        return EngineEntry(OWN, spec.name ?: "Moodfish", build?.opt("commit") as? String ?: "", (build?.opt("at") as? Number)?.toLong() ?: 0L,
            null, emptyList(), null, spec)
    }

    /** The installed engine in this folder; null when it isn't whole. */
    fun entry(name: String): EngineEntry? {
        if (name == OWN) return own()
        if (!isFolderName(name)) return null
        val dir = File(root, name)
        val m = Manifest.read(File(dir, Manifest.FILE))?.takeIf { it.kind == "engine" } ?: return null
        if (m.files.any { (file, of) -> File(dir, file).let { !it.isFile || it.length() != of.first } }) return null
        val spec = AppContract.parse(zipText(File(dir, "engine.zip"), "APP.json"))
        return EngineEntry(name, m.name.ifEmpty { spec.name ?: "Moodfish" }, m.commit, m.at, m.brain, m.news, dir, spec)
    }

    fun isAside(name: String): Boolean = name != OWN && File(File(root, name), "aside").exists()

    /** Whole, not put aside, and its brain is there. */
    private fun playable(name: String, brain: String?): EngineEntry? =
        entry(name)?.takeIf { !isAside(name) && (it.brain == null || it.brain == brain) }

    /** The engine the next start plays with. */
    fun inUse(): EngineEntry = line().first()

    /** What "Go back" would give: the previous one, `own` when there is none or it can't play; null if that is the current one. */
    fun previous(): EngineEntry? {
        val (current, previous) = names()
        val back = previous?.let { playable(it, brainId()) } ?: own()
        return back.takeIf { it.name != current }
    }

    /**
     * The engines one turn may try, in order: the current one, the same again, the previous one, `own`. Those [lost] for
     * this run are left out; `own` is always there at the end.
     */
    fun line(lost: Set<String> = emptySet()): List<EngineEntry> {
        val (current, previous) = names()
        val brain = brainId()
        val usable = listOfNotNull(current, previous, OWN).distinct().filter { it !in lost }
            .mapNotNull { playable(it, brain) }.ifEmpty { listOf(own()) }
        val rest = usable.drop(1)
        return listOf(usable[0], usable[0]) + rest + (if (usable.none { it.name == OWN } ) listOf(own()) else emptyList())
    }

    // ----- going back ------------------------------------------------------------------------------------------

    /** The button: the two change places (no previous: `own`), so a second tap undoes it. */
    fun swap() = synchronized(installLock) {
        val current = currentName()
        previous()?.let { set(it.name, current) }
    }

    fun strikes(name: String): Int = try {
        File(File(root, name), "strikes").readText().trim().toInt().coerceAtLeast(0)
    } catch (_: Exception) {
        0
    }

    /** One more failed run for an installed engine; the third puts it aside for good. `own` gets none. Returns the count. */
    fun strike(name: String): Int = synchronized(installLock) {
        val dir = File(root, name)
        if (name == OWN || !isFolderName(name) || !dir.isDirectory) return 0
        val count = strikes(name) + 1
        try { writeAtomically(File(dir, "strikes"), "$count") } catch (_: Exception) {}
        step("strike written")
        if (count >= STRIKES_OUT) {
            try { writeAtomically(File(dir, "aside"), "$count strikes\n") } catch (_: Exception) {}
            step("put aside")
            val (current, previous) = names()
            try {
                if (current == name) set(previous?.takeIf { it != name } ?: OWN, null) else if (previous == name) set(current, null)
            } catch (_: Exception) {   // no space: a game is on, and it goes on; cleanUp makes up for it
            }
        }
        count
    }

    fun clearStrikes(name: String) {
        if (name != OWN && isFolderName(name)) File(File(root, name), "strikes").delete()
    }

    // ----- installing and cleaning up ----------------------------------------------------------------------------

    /** A new engine is whole in folder [name]: it becomes the current one, the one before stays, the others go. */
    fun commit(name: String) = synchronized(installLock) {
        val current = currentName()
        fun usable(n: String) = n == OWN || (entry(n) != null && !isAside(n))
        // A damaged current one never played: the previous one did, and stays then.
        val before = if (current == name) previousName()
            else current.takeIf { usable(it) } ?: previousName()?.takeIf { it != name && usable(it) } ?: OWN
        set(name, before)
        deleteOthers()
    }

    private fun deleteOthers() {
        val (current, previous) = names()
        root.listFiles().orEmpty().filter { it.isDirectory && it.name != current && it.name != previous }.forEach {
            it.deleteRecursively()
            step("folder deleted")
        }
    }

    /**
     * At the app's start: what an installation that was cut off left behind, and 1.6's engine.zip and strikes.
     * `in.zip` stays, it is still to be installed.
     */
    fun cleanUp() = synchronized(installLock) {
        recoverBrain()
        if (!root.isDirectory) return@synchronized
        names()
        listOf("engine.zip", "engine.zip.bad", "strikes").forEach { File(root, it).delete() }
        root.listFiles().orEmpty().filter { it.name.endsWith(".part") || it.name.endsWith(".tmp") }.forEach { it.deleteRecursively() }
        // The third strike was cut off, or had no space, before the change of engines: one put aside is never the current one.
        val (current, previous) = names()
        try { if (isAside(current)) set(previous?.takeIf { it != current } ?: OWN, null) } catch (_: Exception) {}
        // With a damaged `current` nothing says which folders are wanted, so none is deleted then.
        if (!currentFile.exists() || line(currentFile) != null) deleteOthers()
    }

    // ----- the brain ------------------------------------------------------------------------------------------

    /** A brain is exchanged by two renames: cut off between them, the old one comes back. */
    fun recoverBrain() {
        val old = File(brainDir.path + ".old")
        if (old.isDirectory) {
            if (brainDir.exists()) old.deleteRecursively() else old.renameTo(brainDir)
        }
        File(brainDir.path + ".part").deleteRecursively()
    }

    fun brainManifest(): Manifest? = Manifest.read(File(brainDir, Manifest.FILE))?.takeIf { it.kind == "brain" }

    /** The id of the whole brain on the phone, or null. */
    fun brainId(): String? {
        val dir = if (brainDir.isDirectory) brainDir else File(brainDir.path + ".old")
        if (!File(dir, Manifest.FILE).exists()) {
            return PUSHED_BRAIN.takeIf { PUSHED_FILES.all { f -> File(dir, f).let { it.isFile && it.length() > 0 } } }
        }
        val m = Manifest.read(File(dir, Manifest.FILE))?.takeIf { it.kind == "brain" } ?: return null
        return m.id?.takeIf { m.files.all { (file, of) -> File(dir, file).let { it.isFile && it.length() == of.first } } }
    }

    // ----- the last installation -------------------------------------------------------------------------------

    fun setLast(last: LastInstall) {
        try {
            root.mkdirs()
            writeAtomically(lastFile, JSONObject().put("at", last.atMs).put("what", last.what).put("ok", last.ok).put("why", last.why).toString())
        } catch (_: Exception) {
        }
    }

    fun last(): LastInstall? = try {
        val o = JSONObject(lastFile.readText())
        LastInstall((o.opt("at") as Number).toLong(), o.opt("what") as String, o.opt("ok") as Boolean, o.opt("why") as String)
    } catch (_: Exception) {
        null
    }
}

/**
 * What one run of the overlay knows about failures, in memory only. Two failures of an engine within [WINDOW] moves:
 * it is lost for this run and the next one in the line plays.
 */
class RunFailures {
    companion object {
        const val WINDOW = 20
    }

    private var moves = 0
    private val failedAt = HashMap<String, Int>()
    private val goodInARow = HashMap<String, Int>()
    private val gone = HashSet<String>()

    val lost: Set<String>
        @Synchronized get() = HashSet(gone)

    /** A failed start or move. True when this one makes the engine lost for this run: then it gets its strike. */
    @Synchronized
    fun failed(name: String): Boolean {
        goodInARow[name] = 0
        val before = failedAt.put(name, moves)
        return before != null && moves - before < WINDOW && gone.add(name)
    }

    /** A move that came as it should. True at every [WINDOW]th in a row: then the engine's strikes are cleared. */
    @Synchronized
    fun moved(name: String): Boolean {
        moves++
        val n = (goodInARow[name] ?: 0) + 1
        goodInARow[name] = n % WINDOW
        return n == WINDOW
    }
}
