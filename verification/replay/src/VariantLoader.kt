package replay

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Loads one version of the app's classes. Each version gets its own statics (logger, preferences), and its class files are
 * patched on the way in so that System, Dispatchers and ProcessBuilder are the replay's own. The source stays untouched.
 */
class VariantLoader(private val dir: File, parent: ClassLoader) : ClassLoader(parent) {
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (!name.startsWith("com.chess.overlay.")) return super.loadClass(name, resolve)
        synchronized(getClassLoadingLock(name)) {
            findLoadedClass(name)?.let { return it }
            val f = File(dir, name.replace('.', '/') + ".class")
            if (!f.exists()) throw ClassNotFoundException("$name in $dir")
            val b = patch(f.readBytes())
            return defineClass(name, b, 0, b.size)
        }
    }

    private fun swap(s: String): String = when (s) {
        "java/lang/System" -> "replay/SimSystem"
        "kotlinx/coroutines/Dispatchers" -> "replay/SimDispatchers"
        "java/lang/ProcessBuilder" -> "replay/SimProcessBuilder"
        else -> s.replace("Ljava/lang/ProcessBuilder;", "Lreplay/SimProcessBuilder;")
    }

    private fun patch(src: ByteArray): ByteArray {
        val din = DataInputStream(src.inputStream())
        val bos = ByteArrayOutputStream(src.size + 256)
        val out = DataOutputStream(bos)
        out.writeInt(din.readInt())
        out.writeInt(din.readInt())
        val n = din.readUnsignedShort()
        out.writeShort(n)
        var i = 1
        while (i < n) {
            val tag = din.readUnsignedByte()
            out.writeByte(tag)
            when (tag) {
                1 -> out.writeUTF(swap(din.readUTF()))
                3, 4, 9, 10, 11, 12, 17, 18 -> out.writeInt(din.readInt())
                5, 6 -> { out.writeLong(din.readLong()); i++ }
                7, 8, 16, 19, 20 -> out.writeShort(din.readUnsignedShort())
                15 -> { out.writeByte(din.readUnsignedByte()); out.writeShort(din.readUnsignedShort()) }
                else -> error("constant pool tag $tag")
            }
            i++
        }
        din.copyTo(out)
        return bos.toByteArray()
    }
}
