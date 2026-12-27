package com.chess.overlay

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Engine files, brain files and a phone's folders for the tests of the store and the installer. */
class Phone(val root: File, private val step: (String) -> Unit = {}) {
    val engines = File(root, "files/engine")
    val brain = File(root, "files/allie")
    val ownZip = File(root, "libmfpy_engine.so")
    var space = Long.MAX_VALUE
    val tried = ArrayList<EngineEntry>()
    var trialResult = TrialResult(true)

    init {
        root.mkdirs()
        ownZip.writeBytes(zip(mapOf("BUILD.json" to "{\"commit\": \"own0000\", \"at\": 1000, \"native\": \"n\"}".toByteArray())))
    }

    val store = EngineStore(engines, brain, ownZip, step)
    val installer = EngineInstaller(store, { tried.add(it); trialResult }, { space }, { 42L }, step)

    fun give(bytes: ByteArray): File = File(root, "download.bin").apply { writeBytes(bytes) }

    fun install(bytes: ByteArray, way: EngineInstaller.Way = EngineInstaller.Way.BUTTON, ask: (EngineInstaller.Offer) -> Boolean = { false }) =
        installer.install(way, give(bytes), ask = ask)

    fun pushBrain() {
        brain.mkdirs()
        listOf("model.safetensors", "look.safetensors", "strength.json").forEach { File(brain, it).writeText("pushed $it") }
    }

    companion object {
        fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

        fun zip(entries: Map<String, ByteArray>): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z ->
                for ((name, bytes) in entries) {
                    z.putNextEntry(ZipEntry(name))
                    z.write(bytes)
                    z.closeEntry()
                }
            }
            return out.toByteArray()
        }

        private fun listing(files: Map<String, ByteArray>) =
            files.entries.joinToString(",") { "\"${it.key}\": [${it.value.size}, \"${sha(it.value)}\"]" }

        /**
         * An engine file. [files] besides engine.zip; [listed] is what the manifest names (by default what is in it);
         * [appJson] goes into engine.zip.
         */
        fun engine(
            commit: String, at: Long, files: Map<String, ByteArray> = emptyMap(), brain: String? = null, app: Int = 1, format: Int = 1,
            appJson: String? = null, listed: Map<String, ByteArray>? = null
        ): ByteArray {
            val inner = LinkedHashMap<String, ByteArray>()
            inner["BUILD.json"] = "{\"commit\": \"$commit\", \"at\": $at, \"native\": \"n\"}".toByteArray()
            if (appJson != null) inner["APP.json"] = appJson.toByteArray()
            val all = LinkedHashMap<String, ByteArray>()
            all["engine.zip"] = zip(inner)
            all.putAll(files)
            val manifest = "{\"moodfish\": \"engine\", \"format\": $format, \"app\": $app, \"commit\": \"$commit\", \"at\": $at, " +
                "\"name\": \"Moodfish $commit\", \"news\": [\"news\"], " + (if (brain != null) "\"brain\": \"$brain\", " else "") +
                "\"files\": {${listing(listed ?: all)}}}"
            return zip(linkedMapOf(Manifest.FILE to manifest.toByteArray()) + all)
        }

        fun brainFile(id: String, weights: String): ByteArray {
            val files = linkedMapOf(
                "model.safetensors" to weights.toByteArray(), "look.safetensors" to "look".toByteArray(), "strength.json" to "{}".toByteArray()
            )
            val manifest = "{\"moodfish\": \"brain\", \"format\": 1, \"id\": \"$id\", \"name\": \"Brain $id\", \"files\": {${listing(files)}}}"
            return zip(linkedMapOf(Manifest.FILE to manifest.toByteArray()) + files)
        }
    }
}
