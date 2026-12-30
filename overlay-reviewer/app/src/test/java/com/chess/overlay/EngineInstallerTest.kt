package com.chess.overlay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.io.path.createTempDirectory

class EngineInstallerTest {
    private val dirs = ArrayList<File>()
    private fun tmp() = createTempDirectory("install").toFile().also { dirs.add(it) }
    private val phone = Phone(tmp())
    private val store = phone.store

    @After
    fun end() {
        dirs.forEach { it.deleteRecursively() }
    }

    private val books = mapOf("data/libbook.so" to "book".toByteArray(), "bin/start" to "start".toByteArray())

    private fun nothingLeft() {
        assertFalse(File(phone.engines, "in.part").exists())
        assertTrue(phone.engines.list()!!.none { it.endsWith(".part") })
        assertFalse(File(phone.brain.path + ".part").exists())
    }

    private fun refused(sentence: String, bytes: ByteArray, way: EngineInstaller.Way = EngineInstaller.Way.BUTTON) {
        val before = store.currentName()
        val folders = phone.engines.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.sorted()
        val outcome = phone.install(bytes, way)
        assertFalse(outcome.ok)
        assertEquals(outcome.detail, sentence, outcome.sentence)
        assertEquals(before, store.currentName())
        assertEquals(folders, phone.engines.listFiles().orEmpty().filter { it.isDirectory }.map { it.name }.sorted())
        assertEquals(LastInstall(42, store.last()!!.what, false, sentence), store.last())
        nothingLeft()
    }

    @Test
    fun aGoodFileIsInstalledAndTried() {
        val bytes = Phone.engine("aaaaaaa", 2000, books)
        var last = 0f
        val outcome = phone.installer.install(EngineInstaller.Way.BUTTON, ByteArrayInputStream(bytes), progress = { assertTrue(it >= last); last = it })
        assertTrue(outcome.sentence, outcome.ok)
        assertEquals(1f, last)
        val name = store.currentName()
        assertTrue(name, name.matches(Regex("2000-aaaaaaa-[0-9a-f]{6}")))
        assertEquals("own", store.previousName())
        assertEquals(name, phone.tried.single().name)
        assertEquals("book", File(phone.engines, "$name/data/libbook.so").readText())
        assertFalse(File(phone.engines, "$name/engine.zip").canWrite())
        assertEquals(LastInstall(42, "Moodfish aaaaaaa", true, outcome.sentence), store.last())
        nothingLeft()
    }

    @Test
    fun cutOffChangedAndForeignFiles() {
        val good = Phone.engine("aaaaaaa", 2000, books)
        refused(EngineInstaller.DAMAGED, good.copyOf(good.size / 2))
        refused(EngineInstaller.NOT_OURS, "hello".toByteArray())
        refused(EngineInstaller.NOT_OURS, Phone.zip(mapOf("a.txt" to "a".toByteArray())))
        val other = "books".toByteArray()
        refused(EngineInstaller.DAMAGED, Phone.engine("aaaaaaa", 2000, mapOf("data/libbook.so" to "boOk".toByteArray()),
            listed = mapOf("engine.zip" to engineZip("aaaaaaa", 2000), "data/libbook.so" to "book".toByteArray())))
        refused(EngineInstaller.DAMAGED, Phone.engine("aaaaaaa", 2000, mapOf("data/libbook.so" to other),
            listed = mapOf("engine.zip" to engineZip("aaaaaaa", 2000))))
        refused(EngineInstaller.DAMAGED, Phone.engine("aaaaaaa", 2000,
            listed = mapOf("engine.zip" to engineZip("aaaaaaa", 2000), "data/libbook.so" to other)))
    }

    private fun engineZip(commit: String, at: Long) =
        Phone.zip(mapOf("BUILD.json" to "{\"commit\": \"$commit\", \"at\": $at, \"native\": \"n\"}".toByteArray()))

    @Test
    fun oneByteChangedAnywhere() {
        val good = Phone.engine("aaaaaaa", 2000)
        var at = 30
        while (at < good.size - 1) {
            val bad = good.copyOf().also { it[at] = (it[at].toInt() xor 1).toByte() }
            val outcome = phone.install(bad)
            // A byte of the zip's own bookkeeping may change without harm to any file.
            if (outcome.ok) assertEquals("aaaaaaa", store.inUse().commit)
            nothingLeft()
            phone.engines.deleteRecursively()
            at += 23
        }
    }

    @Test
    fun aNewerAppIsNeeded() {
        refused(EngineInstaller.TOO_NEW, Phone.engine("aaaaaaa", 2000, app = 2))
        refused(EngineInstaller.TOO_NEW, Phone.engine("aaaaaaa", 2000, format = 2))
    }

    @Test
    fun namesThatAreNotPlain() {
        for (name in listOf("../x", "/x", "data/../x", "bin/a/b", "other/x", "x", "data/.hidden")) {
            refused(EngineInstaller.ODD, Phone.engine("aaaaaaa", 2000, mapOf(name to "x".toByteArray())))
        }
        assertFalse(File(phone.root, "files/x").exists())
    }

    @Test
    fun moreThanTheManifestSaysIsNeverWritten() {
        refused(EngineInstaller.DAMAGED, Phone.engine("aaaaaaa", 2000, mapOf("data/big" to ByteArray(1 shl 20)),
            listed = mapOf("engine.zip" to engineZip("aaaaaaa", 2000), "data/big" to ByteArray(10))))
    }

    @Test
    fun noSpace() {
        phone.space = 1000
        refused(EngineInstaller.NO_SPACE, Phone.engine("aaaaaaa", 2000))
    }

    @Test
    fun aBrainThatIsNotThere() {
        refused(EngineInstaller.NO_BRAIN, Phone.engine("aaaaaaa", 2000, brain = "allie-2.2"))
        phone.pushBrain()
        assertTrue(phone.install(Phone.engine("aaaaaaa", 2000, brain = "allie-2.2")).ok)
    }

    @Test
    fun theSameAgain() {
        val file = Phone.engine("aaaaaaa", 2000, books)
        assertTrue(phone.install(file).ok)
        refused(EngineInstaller.ALREADY, file)
    }

    @Test
    fun anOlderOneIsAskedOnceAndRefusedFromThePc() {
        val old = Phone.engine("aaaaaaa", 2000)
        assertTrue(phone.install(Phone.engine("bbbbbbb", 3000)).ok)
        val b = store.currentName()
        refused(EngineInstaller.OLDER, old)
        refused(EngineInstaller.OLDER, old, EngineInstaller.Way.PC)
        val asked = ArrayList<EngineInstaller.Offer>()
        assertTrue(phone.install(old, ask = { asked.add(it); true }).ok)
        assertEquals(listOf(EngineInstaller.Offer("Moodfish aaaaaaa", 2000, listOf("news"), false, true)), asked)
        assertEquals("aaaaaaa", store.inUse().commit)
        assertEquals(b, store.previousName())
    }

    @Test
    fun aSharedFileAsksFirst() {
        val file = Phone.engine("aaaaaaa", 2000)
        assertEquals(EngineInstaller.NOT_WANTED, phone.install(file, EngineInstaller.Way.SHARED).sentence)
        assertTrue(phone.install(file, EngineInstaller.Way.SHARED) { true }.ok)
    }

    @Test
    fun notWhileTheOverlayRuns() {
        val outcome = phone.installer.install(EngineInstaller.Way.BUTTON, phone.give(Phone.engine("aaaaaaa", 2000)), overlayRunning = { true })
        assertEquals(EngineInstaller.STOP_FIRST, outcome.sentence)
        assertEquals("own", store.currentName())
    }

    @Test
    fun inZipIsGoneWhateverCameOfIt() {
        assertNull(phone.installer.installFromPc())
        phone.engines.mkdirs()
        File(phone.engines, "in.zip").writeText("rubbish")
        assertFalse(phone.installer.installFromPc()!!.ok)
        assertFalse(File(phone.engines, "in.zip").exists())
        assertNull("refused once", phone.installer.installFromPc())
        File(phone.engines, "in.zip").writeBytes(Phone.engine("aaaaaaa", 2000))
        assertTrue(phone.installer.installFromPc()!!.ok)
        assertFalse(File(phone.engines, "in.zip").exists())
        nothingLeft()
    }

    @Test
    fun aFailedTrialKeepsTheEngineBefore() {
        assertTrue(phone.install(Phone.engine("aaaaaaa", 2000)).ok)
        phone.trialResult = TrialResult(false, "silent")
        refused(EngineInstaller.FAILED_TRIAL, Phone.engine("bbbbbbb", 3000))
    }

    @Test
    fun dataIsTakenOverFromTheEngineInUse() {
        assertTrue(phone.install(Phone.engine("aaaaaaa", 2000, books)).ok)
        assertTrue(phone.install(Phone.engine("bbbbbbb", 3000)).ok)
        assertEquals("book", File(store.inUse().dir, "data/libbook.so").readText())
        assertFalse("programs aren't", File(store.inUse().dir, "bin").exists())
        assertTrue(phone.install(Phone.engine("ccccccc", 4000, mapOf("data/new" to "n".toByteArray()))).ok)
        assertEquals("its own data only", listOf("new"), File(store.inUse().dir, "data").list()!!.toList())
    }

    @Test
    fun onlyTheCurrentAndThePreviousStayAndTheOneBeforeCanBeChosenAgain() {
        val a = Phone.engine("aaaaaaa", 2000, books)
        assertTrue(phone.install(a).ok)
        val first = store.currentName()
        assertTrue(phone.install(Phone.engine("bbbbbbb", 3000)).ok)
        val second = store.currentName()
        assertTrue(phone.install(a) { true }.ok)
        assertEquals(first to second, store.currentName() to store.previousName())
        assertTrue(phone.install(Phone.engine("ccccccc", 4000)).ok)
        assertEquals(listOf(store.currentName(), first).sorted(), phone.engines.listFiles()!!.filter { it.isDirectory }.map { it.name }.sorted())
    }

    @Test
    fun anEngineWithoutAppJsonAndOneWith() {
        assertTrue(phone.install(Phone.engine("aaaaaaa", 2000)).ok)
        assertFalse(store.inUse().spec.speaksApp)
        assertTrue(phone.install(Phone.engine("bbbbbbb", 3000, appJson = "{\"app\": 1, \"options\": []}")).ok)
        assertTrue(store.inUse().spec.speaksApp)
    }

    @Test
    fun aBrainFile() {
        assertTrue(phone.install(Phone.brainFile("allie-2.2", "weights")).ok)
        assertEquals("allie-2.2", store.brainId())
        refused(EngineInstaller.ALREADY, Phone.brainFile("allie-2.2", "weights"))
        val bad = Phone.brainFile("allie-3", "newer weights")
        refused(EngineInstaller.DAMAGED, bad.copyOf(bad.size - 40))
        assertEquals("the old one is still there", "allie-2.2", store.brainId())
        assertTrue(phone.install(Phone.brainFile("allie-3", "newer weights")).ok)
        assertEquals("allie-3", store.brainId())
        assertFalse(File(phone.brain.path + ".old").exists())
        assertEquals("own", store.currentName())
    }

    // ----- killed between any two steps ------------------------------------------------------------------------------

    /** Copies the phone at every step of [change], as a kill would leave it. */
    private fun everyMoment(prepare: (Phone) -> Unit, change: (Phone) -> Unit): List<Pair<String, Phone>> {
        val root = tmp()
        var watching = false
        val copies = ArrayList<Pair<String, File>>()
        val live = Phone(root) { at ->
            if (watching) tmp().also { root.copyRecursively(it, overwrite = true); copies.add(at to it) }
        }
        prepare(live)
        watching = true
        change(live)
        return copies.map { it.first to Phone(it.second) }
    }

    private fun state(p: Phone) = Triple(p.store.currentName(), p.store.previousName(), p.store.brainId())

    private fun checkAll(prepare: (Phone) -> Unit, change: (Phone) -> Unit, least: Int) {
        val before = tmp().let { d -> Phone(d).also(prepare) }.let { state(it) }
        val after = tmp().let { d -> Phone(d).also(prepare).also(change) }.let { state(it) }
        val moments = everyMoment(prepare, change)
        assertTrue("${moments.size} moments", moments.size >= least)
        for ((at, p) in moments) {
            // Read as it is, then after the clean-up of the next start.
            for (cleaned in listOf(false, true)) {
                if (cleaned) p.store.cleanUp()
                val now = state(p)
                assertTrue("$at cleaned=$cleaned: $now is neither $before nor $after", now == before || now == after)
                for (name in listOfNotNull(now.first, now.second)) assertTrue("$at: $name isn't whole", p.store.entry(name) != null)
            }
            assertTrue("$at: left over", p.engines.list().orEmpty().none { it.endsWith(".part") || it.endsWith(".tmp") || it == "next" })
        }
    }

    @Test
    fun killedAtAnyMomentOfAnInstallation() {
        checkAll({
            it.install(Phone.engine("aaaaaaa", 2000, books))
            it.install(Phone.engine("bbbbbbb", 3000))
        }, { assertTrue(it.install(Phone.engine("ccccccc", 4000)).ok) }, 8)
        checkAll({}, { assertTrue(it.install(Phone.engine("aaaaaaa", 2000, books)).ok) }, 6)
    }

    @Test
    fun killedAtAnyMomentOfASwapOrTheThirdStrike() {
        val two: (Phone) -> Unit = {
            it.install(Phone.engine("aaaaaaa", 2000))
            it.install(Phone.engine("bbbbbbb", 3000))
        }
        checkAll(two, { it.store.swap() }, 3)
        checkAll({ p -> two(p); val b = p.store.currentName(); p.store.strike(b); p.store.strike(b) }, { it.store.strike(it.store.currentName()) }, 4)
    }

    @Test
    fun killedAtAnyMomentOfABrainExchange() {
        checkAll({ it.install(Phone.brainFile("allie-2.2", "weights")) }, { assertTrue(it.install(Phone.brainFile("allie-3", "new")).ok) }, 4)
    }

    // ----- the brain inside the app ------------------------------------------------------------------------------------

    /** What the app's `assets/brain` holds: the files of a brain file, unpacked. */
    private fun assets(id: String = "allie-2.2", weights: String = "weights"): MutableMap<String, ByteArray> {
        val files = LinkedHashMap<String, ByteArray>()
        java.util.zip.ZipInputStream(ByteArrayInputStream(Phone.brainFile(id, weights))).use { z ->
            while (true) files[(z.nextEntry ?: break).name] = z.readBytes()
        }
        return files
    }

    private fun own(p: Phone, files: Map<String, ByteArray>, progress: (Float) -> Unit = {}) =
        p.installer.installOwnBrain({ files[it]?.let(::ByteArrayInputStream) }, progress)

    @Test
    fun theAppsOwnBrainIsPutInPlaceOnce() {
        val seen = ArrayList<Float>()
        val outcome = own(phone, assets()) { seen.add(it) }!!
        assertTrue(outcome.detail, outcome.ok)
        assertEquals(EngineInstaller.READY, outcome.sentence)
        assertEquals("allie-2.2", store.brainId())
        assertEquals("weights", File(phone.brain, "model.safetensors").readText())
        assertFalse(File(phone.brain, "model.safetensors").canWrite())
        assertEquals(seen.sorted(), seen)
        assertEquals(1f, seen.last())
        assertEquals(EngineStore.OWN, store.currentName())
        assertFalse(File(phone.brain.path + ".part").exists())
        assertNull(phone.installer.installOwnBrain({ throw AssertionError("read again: $it") }))
        // The engine file of the same brain is now taken, too.
        assertTrue(phone.install(Phone.engine("ccccccc", 4000, brain = "allie-2.2")).ok)
    }

    @Test
    fun aBrainOnThePhoneStays() {
        phone.pushBrain()
        assertNull(phone.installer.installOwnBrain({ throw AssertionError("read: $it") }))
        assertEquals("pushed model.safetensors", File(phone.brain, "model.safetensors").readText())
        val newer = Phone(tmp())
        assertTrue(newer.install(Phone.brainFile("allie-3", "new")).ok)
        assertNull(own(newer, assets()))
        assertEquals("allie-3", newer.store.brainId())
    }

    @Test
    fun anAppWithoutABrainDoesNothing() {
        assertNull(own(phone, emptyMap()))
        assertNull(store.brainId())
    }

    @Test
    fun aDamagedOwnBrainIsNeverPutInPlace() {
        val good = assets()
        val bad = listOf(
            good - "model.safetensors", good - "strength.json",
            good + ("model.safetensors" to "weighty".toByteArray()), good + ("model.safetensors" to "weight".toByteArray()),
            good + ("model.safetensors" to "weights and more".toByteArray()), good + (Manifest.FILE to "{}".toByteArray()),
            good + (Manifest.FILE to ByteArray(Manifest.MAX_BYTES + 1)),
            good + (Manifest.FILE to String(good.getValue(Manifest.FILE)).replace("look.safetensors", "../look").toByteArray())
        )
        for ((n, files) in bad.withIndex()) {
            val outcome = own(phone, files)!!
            assertFalse("$n", outcome.ok)
            assertEquals("$n: ${outcome.detail}", EngineInstaller.DAMAGED_OWN, outcome.sentence)
            assertNull("$n", store.brainId())
            assertFalse("$n", File(phone.brain.path + ".part").exists())
        }
        assertTrue(own(phone, good)!!.ok)
    }

    @Test
    fun withoutRoomTheOwnBrainWaits() {
        phone.space = 50L shl 20
        val outcome = own(phone, assets())!!
        assertEquals(EngineInstaller.NO_SPACE_OWN, outcome.sentence)
        assertNull(store.brainId())
        assertFalse(File(phone.brain.path + ".part").exists())
        phone.space = Long.MAX_VALUE
        assertTrue(own(phone, assets())!!.ok)
    }

    @Test
    fun killedAtAnyMomentOfTheOwnBrain() {
        checkAll({}, { assertTrue(own(it, assets())!!.ok) }, 5)
        // Killed half way, the next look at the app puts it in place all the same.
        for ((at, p) in everyMoment({}, { own(it, assets()) })) {
            val again = own(p, assets())
            assertTrue(at, again?.ok ?: true)
            assertEquals(at, "allie-2.2", p.store.brainId())
        }
    }
}
