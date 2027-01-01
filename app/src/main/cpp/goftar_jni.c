/* JNI bridge between Goftar (Kotlin, app.goftar.asr.TinyAsrNative) and tinyasr's C API (include/tinyasr.h at the
 * pinned commit). Only functions declared in that header are called.
 *
 * Rules kept here:
 *  - Every JSON string tinyasr returns is owned by its object and valid only until the next call on it, so it is
 *    copied at once into a Java byte[] (UTF-8, never through NewStringUTF, which expects modified UTF-8).
 *  - Handles are plain pointers carried as jlong. Kotlin keeps all calls on one dedicated thread.
 */
#define _GNU_SOURCE
#include <jni.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include "tinyasr.h"

#define ERR_LEN 512

static jbyteArray to_bytes(JNIEnv *env, const char *s) {
    if (s == NULL) return NULL;
    size_t n = strlen(s);
    jbyteArray arr = (*env)->NewByteArray(env, (jsize)n);
    if (arr == NULL) return NULL; /* OutOfMemoryError pending */
    (*env)->SetByteArrayRegion(env, arr, 0, (jsize)n, (const jbyte *)s);
    return arr;
}

/* Java String -> malloc'd UTF-8 (standard UTF-8 via String.getBytes("UTF-8")). NULL for a null string. */
static char *utf8(JNIEnv *env, jstring js) {
    if (js == NULL) return NULL;
    jclass cls = (*env)->GetObjectClass(env, js);
    jmethodID get_bytes = (*env)->GetMethodID(env, cls, "getBytes", "(Ljava/lang/String;)[B");
    jstring charset = (*env)->NewStringUTF(env, "UTF-8");
    jbyteArray bytes = (jbyteArray)(*env)->CallObjectMethod(env, js, get_bytes, charset);
    (*env)->DeleteLocalRef(env, charset);
    (*env)->DeleteLocalRef(env, cls);
    if (bytes == NULL || (*env)->ExceptionCheck(env)) return NULL;
    jsize n = (*env)->GetArrayLength(env, bytes);
    char *out = (char *)malloc((size_t)n + 1);
    if (out != NULL) {
        (*env)->GetByteArrayRegion(env, bytes, 0, n, (jbyte *)out);
        out[n] = 0;
    }
    (*env)->DeleteLocalRef(env, bytes);
    return out;
}

static void put_err(JNIEnv *env, jobjectArray errOut, const char *err) {
    if (errOut == NULL || (*env)->GetArrayLength(env, errOut) < 1) return;
    jbyteArray b = to_bytes(env, err);
    if (b == NULL) return;
    /* err is UTF-8 from Rust: decode on the Java side with new String(bytes, UTF_8). */
    jclass str_cls = (*env)->FindClass(env, "java/lang/String");
    jmethodID ctor = (*env)->GetMethodID(env, str_cls, "<init>", "([BLjava/lang/String;)V");
    jstring charset = (*env)->NewStringUTF(env, "UTF-8");
    jobject s = (*env)->NewObject(env, str_cls, ctor, b, charset);
    if (s != NULL) (*env)->SetObjectArrayElement(env, errOut, 0, s);
}

static double mono_clock(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double)ts.tv_sec + (double)ts.tv_nsec / 1e9;
}

/* From the tinyasr.h guidance: pin the calling thread to the big cores, return how many (0: unknown). */
static int pin_to_big_cores(void) {
#ifdef __linux__
    int cap[CPU_SETSIZE], n = 0, max = 0, big = 0;
    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++)
        if (max > 0 && cap[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    if (big > 0) sched_setaffinity(0, sizeof set, &set);
    return big;
#else
    return 0;
#endif
}

#define FN(name) Java_app_goftar_asr_TinyAsrNative_##name

JNIEXPORT jint JNICALL FN(version)(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    return (jint)tinyasr_version();
}

JNIEXPORT jlong JNICALL FN(load)(JNIEnv *env, jclass cls, jstring asrPath, jstring vadPath, jobjectArray errOut) {
    (void)cls;
    char err[ERR_LEN] = {0};
    char *asr = utf8(env, asrPath), *vad = utf8(env, vadPath);
    tinyasr_models *m = NULL;
    if (asr != NULL && vad != NULL) m = tinyasr_load_file(asr, vad, err, sizeof err);
    else snprintf(err, sizeof err, "missing model path");
    free(asr);
    free(vad);
    if (m == NULL) put_err(env, errOut, err[0] ? err : "tinyasr_load_file failed");
    return (jlong)(intptr_t)m;
}

JNIEXPORT jboolean JNICALL FN(setPara)(JNIEnv *env, jclass cls, jlong models, jstring parPath, jobjectArray errOut) {
    (void)cls;
    char err[ERR_LEN] = {0};
    char *p = utf8(env, parPath);
    int ok = p != NULL && tinyasr_set_para_file((tinyasr_models *)(intptr_t)models, p, err, sizeof err) == 1;
    free(p);
    if (!ok) put_err(env, errOut, err[0] ? err : "tinyasr_set_para_file failed");
    return ok ? JNI_TRUE : JNI_FALSE;
}

/* Must run on the engine thread, before the first session: pins it to the big cores and sets that many threads. */
JNIEXPORT jint JNICALL FN(pinAndSetThreads)(JNIEnv *env, jclass cls, jlong models, jint maxThreads) {
    (void)env; (void)cls;
    int big = pin_to_big_cores();
    int n = big > 0 ? big : 1;
    /* Leave one big core free for the UI and the audio thread, or the bubble stutters while decoding. */
    if (n >= 3) n -= 1;
    if (maxThreads > 0 && n > maxThreads) n = maxThreads;
    tinyasr_set_threads((tinyasr_models *)(intptr_t)models, (uint32_t)n);
    return n;
}

JNIEXPORT void JNICALL FN(free)(JNIEnv *env, jclass cls, jlong models) {
    (void)env; (void)cls;
    tinyasr_free((tinyasr_models *)(intptr_t)models);
}

JNIEXPORT jint JNICALL FN(chunkMs)(JNIEnv *env, jclass cls, jlong models) {
    (void)env; (void)cls;
    return (jint)tinyasr_chunk_ms((const tinyasr_models *)(intptr_t)models);
}

JNIEXPORT jobjectArray JNICALL FN(langs)(JNIEnv *env, jclass cls, jlong models) {
    (void)cls;
    const tinyasr_models *m = (const tinyasr_models *)(intptr_t)models;
    uint32_t n = tinyasr_lang_count(m);
    jclass str_cls = (*env)->FindClass(env, "java/lang/String");
    jobjectArray arr = (*env)->NewObjectArray(env, (jsize)n, str_cls, NULL);
    for (uint32_t i = 0; arr != NULL && i < n; i++) {
        const char *code = tinyasr_lang(m, i); /* ASCII language codes */
        jstring s = (*env)->NewStringUTF(env, code ? code : "");
        (*env)->SetObjectArrayElement(env, arr, (jsize)i, s);
        (*env)->DeleteLocalRef(env, s);
    }
    return arr;
}

/* ---- live sessions ---- */

JNIEXPORT jlong JNICALL FN(sessionNew)(JNIEnv *env, jclass cls, jlong models, jstring lang, jint beam, jboolean lowCpu,
                                       jobjectArray errOut) {
    (void)cls;
    char err[ERR_LEN] = {0};
    char *l = utf8(env, lang);
    tinyasr_session *s = tinyasr_session_new((const tinyasr_models *)(intptr_t)models, l, mono_clock, (uint32_t)beam,
                                             lowCpu ? 1 : 0, err, sizeof err);
    free(l);
    if (s == NULL) put_err(env, errOut, err[0] ? err : "tinyasr_session_new failed");
    return (jlong)(intptr_t)s;
}

JNIEXPORT void JNICALL FN(sessionSetContext)(JNIEnv *env, jclass cls, jlong session, jstring title, jstring description,
                                             jstring caption, jfloat score) {
    (void)cls;
    char *t = utf8(env, title), *d = utf8(env, description), *c = utf8(env, caption);
    tinyasr_session_set_context((tinyasr_session *)(intptr_t)session, t, d, c, score);
    free(t);
    free(d);
    free(c);
}

JNIEXPORT jbyteArray JNICALL FN(sessionPush)(JNIEnv *env, jclass cls, jlong session, jfloatArray pcm, jint n) {
    (void)cls;
    jsize len = (*env)->GetArrayLength(env, pcm);
    if (n < 0 || n > len) n = len;
    float *buf = (float *)(*env)->GetPrimitiveArrayCritical(env, pcm, NULL);
    if (buf == NULL) return NULL;
    /* tinyasr copies what it needs; it does not call back into Java, so a critical region is safe here. */
    const char *json = tinyasr_session_push((tinyasr_session *)(intptr_t)session, buf, (size_t)n);
    /* Copy out before releasing anything else (json is owned by the session). */
    size_t jl = json ? strlen(json) : 0;
    char *copy = json ? (char *)malloc(jl + 1) : NULL;
    if (copy) memcpy(copy, json, jl + 1);
    (*env)->ReleasePrimitiveArrayCritical(env, pcm, buf, JNI_ABORT);
    jbyteArray out = to_bytes(env, copy);
    free(copy);
    return out;
}

JNIEXPORT jbyteArray JNICALL FN(sessionFinish)(JNIEnv *env, jclass cls, jlong session) {
    (void)cls;
    return to_bytes(env, tinyasr_session_finish((tinyasr_session *)(intptr_t)session));
}

JNIEXPORT void JNICALL FN(sessionFree)(JNIEnv *env, jclass cls, jlong session) {
    (void)env; (void)cls;
    tinyasr_session_free((tinyasr_session *)(intptr_t)session);
}

/* ---- whole recordings (used by the experimental dual pass and the self-test) ---- */

JNIEXPORT jlong JNICALL FN(fileNew)(JNIEnv *env, jclass cls, jlong models, jstring lang, jint beam, jobjectArray errOut) {
    (void)cls;
    char err[ERR_LEN] = {0};
    char *l = utf8(env, lang);
    tinyasr_file *f = tinyasr_file_new((const tinyasr_models *)(intptr_t)models, l, (uint32_t)beam, err, sizeof err);
    free(l);
    if (f == NULL) put_err(env, errOut, err[0] ? err : "tinyasr_file_new failed");
    return (jlong)(intptr_t)f;
}

JNIEXPORT void JNICALL FN(fileSetContext)(JNIEnv *env, jclass cls, jlong file, jstring title, jstring description,
                                          jstring caption, jfloat score) {
    (void)cls;
    char *t = utf8(env, title), *d = utf8(env, description), *c = utf8(env, caption);
    tinyasr_file_set_context((tinyasr_file *)(intptr_t)file, t, d, c, score);
    free(t);
    free(d);
    free(c);
}

JNIEXPORT void JNICALL FN(filePush)(JNIEnv *env, jclass cls, jlong file, jfloatArray pcm, jint n) {
    (void)cls;
    jsize len = (*env)->GetArrayLength(env, pcm);
    if (n < 0 || n > len) n = len;
    float *buf = (float *)(*env)->GetPrimitiveArrayCritical(env, pcm, NULL);
    if (buf == NULL) return;
    tinyasr_file_push((tinyasr_file *)(intptr_t)file, buf, (size_t)n);
    (*env)->ReleasePrimitiveArrayCritical(env, pcm, buf, JNI_ABORT);
}

JNIEXPORT void JNICALL FN(fileFinish)(JNIEnv *env, jclass cls, jlong file) {
    (void)env; (void)cls;
    tinyasr_file_finish((tinyasr_file *)(intptr_t)file);
}

JNIEXPORT jbyteArray JNICALL FN(fileNext)(JNIEnv *env, jclass cls, jlong file) {
    (void)cls;
    return to_bytes(env, tinyasr_file_next((tinyasr_file *)(intptr_t)file));
}

JNIEXPORT void JNICALL FN(fileFree)(JNIEnv *env, jclass cls, jlong file) {
    (void)env; (void)cls;
    tinyasr_file_free((tinyasr_file *)(intptr_t)file);
}
