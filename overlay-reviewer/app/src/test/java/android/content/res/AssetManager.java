// Test stand-in, not the real Android class. See app/src/test/README.md.
package android.content.res;
public final class AssetManager {
    private final java.io.File dir;
    public AssetManager(java.io.File dir) { this.dir = dir; }
    public java.io.InputStream open(String name) throws java.io.IOException {
        if (dir == null) throw new java.io.FileNotFoundException(name);
        return new java.io.FileInputStream(new java.io.File(dir, name));
    }
}
