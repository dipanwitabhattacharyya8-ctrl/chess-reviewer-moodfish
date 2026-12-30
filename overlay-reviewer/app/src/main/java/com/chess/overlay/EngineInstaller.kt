package com.chess.overlay

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Installs an engine file or a brain file (LAST-APP.md section 4, "Installing"): the same for the button, a shared file
 * and the PC's in.zip. Takes long, so not on the main thread; one at a time. Every refusal is one plain sentence.
 */
class EngineInstaller(
    private val store: EngineStore,
    private val trial: (EngineEntry) -> TrialResult,
    private val freeSpace: (File) -> Long = { it.usableSpace },
    private val now: () -> Long = System::currentTimeMillis,
    private val step: (String) -> Unit = {}
) {
    enum class Way { BUTTON, SHARED, PC }

    /** What a file is about to install, for the question to the user. [at] is 0 for a brain. */
    data class Offer(val name: String, val at: Long, val news: List<String>, val brain: Boolean, val older: Boolean)

    /** [sentence] is for the screen; [detail] only for the log. */
    data class Outcome(val ok: Boolean, val sentence: String, val detail: String = "")

    private class Refused(val sentence: String, val detail: String = "") : Exception(sentence)

    companion object {
        const val STOP_FIRST = "Stop the overlay first."
        const val NOT_OURS = "This isn't a Moodfish file."
        const val DAMAGED = "This file is damaged or incomplete, so download it again."
        const val TOO_NEW = "This file needs a newer Moodfish app than this one."
        const val ODD = "This file contains things it shouldn't, so it wasn't installed."
        const val NO_BRAIN = "This engine needs a brain that isn't on this phone, so install its brain file first."
        const val NO_SPACE = "There isn't enough free space on this phone for this file."
        const val ALREADY = "This is already on the phone."
        const val OLDER = "This is older than what is on the phone, so nothing was changed."
        const val NOT_WANTED = "Nothing was changed."
        const val FAILED_TRIAL = "This engine didn't work in a test on this phone, so the one before stays."
        const val UNREADABLE = "The file couldn't be read, so nothing was changed."
        const val READY = "Moodfish is set up on this phone."
        const val NO_SPACE_OWN = "This phone needs more free space for Moodfish's better brain. Until then a smaller one plays."
        const val DAMAGED_OWN = "A part of this app is damaged, so install it again. Until then a smaller brain plays."

        private const val MAX_FILES = 64
        private const val MAX_ENGINE_BYTES = 2L shl 30
        private const val MAX_BRAIN_BYTES = 4L shl 30
        private const val SPARE = 100L shl 20

        private val PLAIN = Regex("[A-Za-z0-9_+-][A-Za-z0-9._+-]{0,99}")
    }

    private val part get() = File(store.root, "in.part")
    private val inZip get() = File(store.root, "in.zip")

    /** The file the PC put there, if any. */
    fun waiting(): File? = inZip.takeIf { it.isFile }

    /** The PC's way: null when there is no in.zip. It is gone afterwards, whatever came of it. */
    fun installFromPc(progress: (Float) -> Unit = {}): Outcome? {
        val file = waiting() ?: return null
        return run(Way.PC, { file.inputStream() }, file.length(), progress = progress, fromPc = file)
    }

    fun install(
        way: Way, file: File, overlayRunning: () -> Boolean = { false }, ask: (Offer) -> Boolean = { false },
        progress: (Float) -> Unit = {}
    ): Outcome = run(way, { file.inputStream() }, file.length(), overlayRunning, ask, progress)

    fun install(
        way: Way, stream: InputStream, size: Long = -1L, overlayRunning: () -> Boolean = { false },
        ask: (Offer) -> Boolean = { false }, progress: (Float) -> Unit = {}
    ): Outcome = run(way, { stream }, size, overlayRunning, ask, progress)

    private fun run(
        way: Way, open: () -> InputStream, size: Long, overlayRunning: () -> Boolean = { false },
        ask: (Offer) -> Boolean = { false }, progress: (Float) -> Unit = {}, fromPc: File? = null
    ): Outcome = synchronized(EngineStore.installLock) {
        if (way != Way.PC && overlayRunning()) return Outcome(false, STOP_FIRST)
        var what = ""
        val outcome = try {
            store.root.mkdirs()
            store.cleanUp()
            // in.zip only has to change its name, which needs no space.
            if (fromPc == null || !fromPc.renameTo(part)) copy(open, size, progress)
            step("copied")
            unpackAndSwitch(way, ask, progress) { what = it }
        } catch (e: Refused) {
            Outcome(false, e.sentence, e.detail)
        } catch (e: java.util.zip.ZipException) {
            Outcome(false, DAMAGED, e.toString())
        } catch (e: java.io.EOFException) { // what a damaged part of a zip gives as often
            Outcome(false, DAMAGED, e.toString())
        } catch (e: Exception) {
            Outcome(false, if (freeSpace(store.root) < SPARE) NO_SPACE else UNREADABLE, e.toString())
        } finally {
            fromPc?.delete()
            part.delete()
            // Whatever wasn't committed.
            store.root.listFiles().orEmpty().filter { it.name.endsWith(".part") }.forEach { it.deleteRecursively() }
            store.recoverBrain()
        }
        store.setLast(LastInstall(now(), what, outcome.ok, outcome.sentence))
        progress(1f)
        outcome
    }

    private fun copy(open: () -> InputStream, size: Long, progress: (Float) -> Unit) {
        if (size > 0 && freeSpace(store.root) < size + SPARE) throw Refused(NO_SPACE)
        open().use { from ->
            FileOutputStream(part).use { to ->
                val buffer = ByteArray(1 shl 16)
                var total = 0L
                var looked = 0L
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BRAIN_BYTES) throw Refused(NOT_OURS, "too large")
                    if (total - looked >= (8L shl 20)) {
                        looked = total
                        if (freeSpace(store.root) < SPARE) throw Refused(NO_SPACE)
                    }
                    to.write(buffer, 0, n)
                    if (size > 0) progress(0.4f * (total.toFloat() / size).coerceAtMost(1f))
                }
            }
        }
    }

    /**
     * Puts the brain that came inside the app in place on a phone that has none, so that one download is all there is.
     * [open] gives a file of the app's `assets/brain`, null when it isn't there. Null when there is nothing to do.
     * The files are checked while they are copied, straight to their place: there is never a second copy of them.
     */
    fun installOwnBrain(open: (String) -> InputStream?, progress: (Float) -> Unit = {}): Outcome? = synchronized(EngineStore.installLock) {
        store.recoverBrain()
        if (store.brainId() != null) return null
        val home = store.brainDir.absoluteFile.parentFile!!
        val target = File(store.brainDir.path + ".part")
        val outcome = try {
            val bytes = (open(Manifest.FILE) ?: return null).use { atMost(it, Manifest.MAX_BYTES) } ?: throw Refused(DAMAGED_OWN, "manifest too large")
            val m = Manifest.parse(String(bytes, Charsets.UTF_8))
                ?.takeIf { it.kind == "brain" && !it.id.isNullOrEmpty() && it.files.isNotEmpty() && it.files.keys.all { f -> plain(f, false) } }
                ?: throw Refused(DAMAGED_OWN, "manifest unreadable")
            val total = m.files.values.sumOf { it.first }
            home.mkdirs()
            if (freeSpace(home) < total + SPARE) throw Refused(NO_SPACE_OWN)
            if (!target.mkdirs()) throw IOException("can't make ${target.name}")
            var done = 0L
            for ((name, of) in m.files) {
                val from = open(name) ?: throw Refused(DAMAGED_OWN, "missing: $name")
                copyChecked(from, name, File(target, name), of) {
                    done += it
                    progress(0.79f * done / total.coerceAtLeast(1))
                }
                step("own brain: $name")
            }
            write(File(target, Manifest.FILE), bytes)
            step("own brain whole")
            switchBrain(target)
            Outcome(true, READY)
        } catch (e: Refused) {
            Outcome(false, if (e.sentence == DAMAGED) DAMAGED_OWN else e.sentence, e.detail)
        } catch (e: Exception) {
            Outcome(false, if (freeSpace(home) < SPARE) NO_SPACE_OWN else DAMAGED_OWN, e.toString())
        } finally {
            target.deleteRecursively()
        }
        progress(1f)
        outcome
    }

    private fun looksLikeZip(file: File): Boolean = try {
        file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
    } catch (_: Exception) {
        false
    }

    private fun unpackAndSwitch(way: Way, ask: (Offer) -> Boolean, progress: (Float) -> Unit, named: (String) -> Unit): Outcome {
        val zip = try {
            ZipFile(part)
        } catch (e: Exception) {
            throw Refused(if (looksLikeZip(part)) DAMAGED else NOT_OURS, e.toString())
        }
        zip.use { z ->
            val entries = LinkedHashMap<String, ZipEntry>()
            var count = 0
            for (e in z.entries()) {
                if (++count > MAX_FILES) throw Refused(NOT_OURS, "too many files")
                if (e.isDirectory && (e.name == "bin/" || e.name == "data/")) continue
                if (entries.put(e.name, e) != null) throw Refused(ODD, "twice: ${e.name}")
            }
            val entry = entries.remove(Manifest.FILE) ?: throw Refused(NOT_OURS, "no manifest")
            val manifestBytes = z.getInputStream(entry).use { atMost(it, Manifest.MAX_BYTES) } ?: throw Refused(NOT_OURS, "manifest too large")
            // The other files have their checksums in here; this one has only the zip's own.
            if (entry.crc != -1L && CRC32().apply { update(manifestBytes) }.value != entry.crc) throw Refused(DAMAGED, "checksum: ${Manifest.FILE}")
            val m = Manifest.parse(String(manifestBytes, Charsets.UTF_8)) ?: throw Refused(NOT_OURS, "manifest unreadable")
            val engine = m.kind == "engine"
            named(m.name)
            if (m.format > 1 || m.app > AppContract.VERSION) throw Refused(TOO_NEW)
            (m.files.keys + entries.keys).firstOrNull { !plain(it, engine) }?.let { throw Refused(ODD, "name: $it") }
            if (engine) {
                if ("engine.zip" !in m.files) throw Refused(NOT_OURS, "no engine.zip")
                if (!m.commit.matches(Regex("[A-Za-z0-9+]{1,40}")) || m.at <= 0) throw Refused(NOT_OURS, "no commit or time")
            } else if (m.id.isNullOrEmpty() || m.files.isEmpty()) {
                throw Refused(NOT_OURS, "brain without id or files")
            }
            entries.keys.firstOrNull { it !in m.files }?.let { throw Refused(DAMAGED, "not in the manifest: $it") }
            m.files.keys.firstOrNull { it !in entries }?.let { throw Refused(DAMAGED, "missing: $it") }
            val cap = if (engine) MAX_ENGINE_BYTES else MAX_BRAIN_BYTES
            var total = 0L
            for ((name, of) in m.files) {
                if (of.first < 0 || of.first > cap) throw Refused(NOT_OURS, "size of $name")
                total += of.first
                if (total > cap) throw Refused(NOT_OURS, "too large")
                val says = entries.getValue(name).size
                if (says >= 0 && says != of.first) throw Refused(DAMAGED, "size of $name")
            }
            if (engine && m.brain != null && m.brain != store.brainId()) throw Refused(NO_BRAIN, "needs ${m.brain}")

            val current = if (engine) store.currentName() else null
            val inUse = current?.let { store.entry(it) }
            // A file that brings no data/ takes over that of the engine in use.
            val takenOver = if (engine && m.files.keys.none { it.startsWith("data/") })
                inUse?.dir?.let { File(it, "data").listFiles() }.orEmpty().filter { it.isFile } else emptyList()
            if (freeSpace(store.root) < total + takenOver.sumOf { it.length() } + SPARE) throw Refused(NO_SPACE)

            val id = if (engine) "${m.at}-${m.commit}-${hex(MessageDigest.getInstance("SHA-256").digest(manifestBytes)).take(6)}" else ""
            val target = if (engine) File(store.root, "$id.part") else File(store.brainDir.path + ".part")
            target.deleteRecursively()
            if (!target.mkdirs()) throw IOException("can't make ${target.name}")
            var done = 0L
            for ((name, of) in m.files) {
                unpack(z, entries.getValue(name), File(target, name), of) {
                    done += it
                    progress(0.4f + 0.4f * done / total.coerceAtLeast(1))
                }
                step("unpacked $name")
            }
            write(File(target, Manifest.FILE), manifestBytes)

            // The same files as now?
            val sameEngine = engine && (inUse?.dir?.let { Manifest.read(File(it, Manifest.FILE))?.files == m.files }
                ?: (current == EngineStore.OWN && m.files.keys == setOf("engine.zip") && m.commit == store.own().commit && m.at == store.own().at))
            val sameBrain = !engine && store.brainId() != null && store.brainManifest()?.files == m.files
            if (sameEngine || sameBrain) throw Refused(ALREADY)
            val older = engine && inUse != null && m.at < inUse.at
            if (older && way == Way.PC) throw Refused(OLDER)
            if (way != Way.PC && (older || way == Way.SHARED)) {
                val offer = Offer(m.name.ifEmpty { "Moodfish" }, if (engine) m.at else 0L, m.news, !engine, older)
                if (!ask(offer)) throw Refused(if (older) OLDER else NOT_WANTED)
            }

            if (!engine) {
                switchBrain(target)
                return Outcome(true, "${m.name.ifEmpty { "The new brain" }} is installed.")
            }

            for (file in takenOver) {
                val to = File(target, "data/${file.name}")
                to.parentFile?.mkdirs()
                file.inputStream().use { from -> FileOutputStream(to).use { from.copyTo(it); it.fd.sync() } }
                to.setReadOnly()
            }
            step("data taken over")
            val folder = File(store.root, id)
            // The same manifest is already there, whole (the engine from before, chosen again): keep that folder.
            val whole = store.entry(id) != null && m.files.all { (name, of) -> sha256(File(folder, name)) == of.second }
            // A trial that fails must not take away the engine from before.
            val keep = whole && (id == current || id == store.previousName())
            if (whole) {
                target.deleteRecursively()
            } else {
                folder.deleteRecursively()
                if (!target.renameTo(folder)) throw IOException("can't rename to $id")
            }
            step("renamed")
            progress(0.8f)
            val installed = store.entry(id) ?: throw Refused(DAMAGED, "not whole after unpacking")
            val result = try { trial(installed) } catch (e: Exception) { TrialResult(false, e.toString()) }
            if (!result.ok) {
                if (!keep) folder.deleteRecursively()
                throw Refused(FAILED_TRIAL, result.why)
            }
            step("tried")
            // A folder that was kept gets a new chance, but only once it has passed: a refused one keeps its strikes.
            File(folder, "strikes").delete()
            File(folder, "aside").delete()
            store.commit(id)
            return Outcome(true, "${installed.title} is installed and plays from the next start.")
        }
    }

    /** Only `engine.zip`, `bin/<name>` and `data/<name>` in an engine file, only plain files in a brain file. */
    private fun plain(name: String, engine: Boolean): Boolean {
        if (!engine) return PLAIN.matches(name) && name != Manifest.FILE
        if (name == "engine.zip") return true
        val folder = name.substringBefore('/', "")
        return (folder == "bin" || folder == "data") && PLAIN.matches(name.substringAfter('/'))
    }

    private fun atMost(from: InputStream, max: Int): ByteArray? {
        val buffer = ByteArray(max + 1)
        var n = 0
        while (n < buffer.size) {
            val got = from.read(buffer, n, buffer.size - n)
            if (got < 0) return buffer.copyOf(n)
            n += got
        }
        return null
    }

    private fun unpack(zip: ZipFile, entry: ZipEntry, to: File, of: Pair<Long, String>, wrote: (Int) -> Unit) =
        copyChecked(zip.getInputStream(entry), entry.name, to, of, wrote)

    /** Never writes more than the manifest's size, whatever [source] holds, and closes it. */
    private fun copyChecked(source: InputStream, name: String, to: File, of: Pair<Long, String>, wrote: (Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        var left = of.first
        source.use { from ->
            to.parentFile?.mkdirs()
            FileOutputStream(to).use { out ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    if (n > left) throw Refused(DAMAGED, "longer than said: $name")
                    left -= n
                    out.write(buffer, 0, n)
                    digest.update(buffer, 0, n)
                    wrote(n)
                }
                out.fd.sync()
            }
        }
        if (left != 0L || hex(digest.digest()) != of.second) throw Refused(DAMAGED, "checksum: $name")
        to.setReadOnly()
    }

    private fun write(file: File, bytes: ByteArray) {
        FileOutputStream(file).use {
            it.write(bytes)
            it.fd.sync()
        }
    }

    private fun switchBrain(new: File) {
        val dir = store.brainDir
        val old = File(dir.path + ".old")
        old.deleteRecursively()
        if (dir.exists() && !dir.renameTo(old)) throw IOException("can't set the old brain aside")
        step("old brain aside")
        if (!new.renameTo(dir)) {
            old.renameTo(dir)
            throw IOException("can't put the new brain in place")
        }
        step("new brain in place")
        old.deleteRecursively()
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use {
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = it.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return hex(digest.digest())
    }
}
