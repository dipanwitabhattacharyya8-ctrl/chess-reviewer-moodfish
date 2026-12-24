/*
 * Stand-in for libmaia_qnn_jni.so, for the replay tool's fix tests only (never in the app). It answers MaiaQnnServer's
 * native calls the way the AI chip library does, without a chip:
 *   init: "ERR ..." when the graph file is missing or empty, or the context cache starts with 'B' (damaged);
 *         otherwise "OK ...", writing a good cache ("GOOD") when there is none.
 *   stop: noted.
 * Every call is written, one per line, to maia_stub.log next to the cache (the app's files folder).
 */
#include <jni.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>

static char logPath[4096];

static void note(const char *what, const char *detail) {
    if (!logPath[0]) return;
    FILE *f = fopen(logPath, "a");
    if (!f) return;
    fprintf(f, "%s %s\n", what, detail ? detail : "");
    fclose(f);
}

static jstring init(JNIEnv *env, jstring jcache, jstring jgraph, jstring jsock, const char *what) {
    const char *cache = (*env)->GetStringUTFChars(env, jcache, 0);
    const char *graph = (*env)->GetStringUTFChars(env, jgraph, 0);
    const char *sock = (*env)->GetStringUTFChars(env, jsock, 0);
    char dir[4096];
    const char *base = cache[0] ? cache : graph;
    strncpy(dir, base, sizeof dir - 1);
    dir[sizeof dir - 1] = 0;
    char *slash = strrchr(dir, '/');
    if (slash) *slash = 0;
    snprintf(logPath, sizeof logPath, "%s/maia_stub.log", dir);

    char answer[512];
    struct stat st;
    if (stat(graph, &st) != 0 || st.st_size == 0) {
        snprintf(answer, sizeof answer, "ERR no graph");
    } else if (cache[0] && stat(cache, &st) == 0) {
        FILE *f = fopen(cache, "r");
        int c = f ? fgetc(f) : EOF;
        if (f) fclose(f);
        snprintf(answer, sizeof answer, c == 'B' ? "ERR damaged cache" : "OK loaded cache");
    } else {
        if (cache[0]) {
            FILE *f = fopen(cache, "w");
            if (f) { fputs("GOOD", f); fclose(f); }
        }
        snprintf(answer, sizeof answer, "OK built cache");
    }
    char detail[1024];
    struct stat gs;
    snprintf(detail, sizeof detail, "graph_bytes=%lld answer=%s sock=%s", stat(graph, &gs) == 0 ? (long long) gs.st_size : -1LL, answer, sock);
    note(what, detail);
    (*env)->ReleaseStringUTFChars(env, jcache, cache);
    (*env)->ReleaseStringUTFChars(env, jgraph, graph);
    (*env)->ReleaseStringUTFChars(env, jsock, sock);
    return (*env)->NewStringUTF(env, answer);
}

JNIEXPORT jstring JNICALL Java_com_chess_overlay_MaiaQnnServer_nativeInitEx(JNIEnv *env, jobject thiz, jstring nativeDir, jstring ckpt,
    jstring model, jstring device, jstring cache, jstring graph, jstring sock, jstring extra) {
    return init(env, cache, graph, sock, "init");
}

JNIEXPORT jstring JNICALL Java_com_chess_overlay_MaiaQnnServer_nativeInitPonderEx(JNIEnv *env, jobject thiz, jstring nativeDir, jstring ckpt,
    jstring model, jstring device, jstring cache, jstring graph, jstring sock, jstring extra) {
    return init(env, cache, graph, sock, "init_ponder");
}

JNIEXPORT jstring JNICALL Java_com_chess_overlay_MaiaQnnServer_nativeInit(JNIEnv *env, jobject thiz, jstring nativeDir, jstring ckpt,
    jstring device, jstring cache, jstring graph, jstring sock) {
    return init(env, cache, graph, sock, "init_old");
}

JNIEXPORT void JNICALL Java_com_chess_overlay_MaiaQnnServer_nativeAcceptLoop(JNIEnv *env, jobject thiz) {}
JNIEXPORT void JNICALL Java_com_chess_overlay_MaiaQnnServer_nativeAcceptPonderLoop(JNIEnv *env, jobject thiz) {}
JNIEXPORT void JNICALL Java_com_chess_overlay_MaiaQnnServer_nativeStopServer(JNIEnv *env, jobject thiz) { note("stop", ""); }
JNIEXPORT void JNICALL Java_com_chess_overlay_MaiaQnnServer_nativeStopPonderServer(JNIEnv *env, jobject thiz) { note("stop_ponder", ""); }
