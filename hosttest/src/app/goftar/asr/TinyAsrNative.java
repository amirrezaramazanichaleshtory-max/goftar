package app.goftar.asr;

/** Host (desktop JVM) mirror of app/src/main/java/app/goftar/asr/TinyAsrNative.kt: same JNI names and signatures,
 *  so the real goftar_jni.c can be loaded and exercised without a phone. Keep the two in sync. */
public final class TinyAsrNative {
    public static native int version();
    public static native long load(String asrPath, String vadPath, String[] errOut);
    public static native boolean setPara(long models, String parPath, String[] errOut);
    public static native int pinAndSetThreads(long models, int maxThreads);
    public static native void free(long models);
    public static native int chunkMs(long models);
    public static native String[] langs(long models);
    public static native long sessionNew(long models, String lang, int beam, boolean lowCpu, String[] errOut);
    public static native void sessionSetContext(long s, String title, String description, String caption, float score);
    public static native byte[] sessionPush(long s, float[] pcm, int n);
    public static native byte[] sessionFinish(long s);
    public static native void sessionFree(long s);
    public static native long fileNew(long models, String lang, int beam, String[] errOut);
    public static native void fileSetContext(long f, String title, String description, String caption, float score);
    public static native void filePush(long f, float[] pcm, int n);
    public static native void fileFinish(long f);
    public static native byte[] fileNext(long f);
    public static native void fileFree(long f);
}
