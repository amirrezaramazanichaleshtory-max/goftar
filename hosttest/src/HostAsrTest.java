import app.goftar.asr.TinyAsrNative;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

/** Loads libgoftar_jni (built for the host), recognizes a 16 kHz mono 16-bit WAV with the streaming session API
 *  (feeding 100 ms chunks like the app) and with the file API, and prints the events and final text. Exit 1 on empty text. */
public class HostAsrTest {
    static float[] readWav(Path p) throws IOException {
        byte[] b = Files.readAllBytes(p);
        ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        int pos = 12, dataOff = -1, dataLen = 0, rate = 0, ch = 0, bits = 0;
        while (pos + 8 <= b.length) {
            String id = new String(b, pos, 4, StandardCharsets.US_ASCII);
            int len = bb.getInt(pos + 4);
            if (id.equals("fmt ")) { ch = bb.getShort(pos + 10); rate = bb.getInt(pos + 12); bits = bb.getShort(pos + 22); }
            if (id.equals("data")) { dataOff = pos + 8; dataLen = Math.min(len, b.length - dataOff); break; }
            pos += 8 + len + (len & 1);
        }
        if (rate != 16000 || ch != 1 || bits != 16 || dataOff < 0) throw new IOException("need 16 kHz mono s16 wav, got " + rate + "/" + ch + "/" + bits);
        float[] out = new float[dataLen / 2];
        for (int i = 0; i < out.length; i++) out[i] = bb.getShort(dataOff + 2 * i) / 32768f;
        return out;
    }

    static String s(byte[] b) { return b == null ? null : new String(b, StandardCharsets.UTF_8); }

    public static void main(String[] a) throws Exception {
        String lib = a[0], models = a[1], lang = a[3];
        System.load(new File(lib).getAbsolutePath());
        float[] pcm = readWav(Paths.get(a[2]));
        System.out.println("tinyasr_version=" + TinyAsrNative.version());
        String[] err = new String[1];
        long m = TinyAsrNative.load(models + "/en-fa.tzf", models + "/silero_vad.onnx", err);
        if (m == 0) { System.out.println("load failed: " + err[0]); System.exit(1); }
        System.out.println("threads=" + TinyAsrNative.pinAndSetThreads(m, 4) + " chunk_ms=" + TinyAsrNative.chunkMs(m)
            + " langs=" + String.join(",", TinyAsrNative.langs(m)));
        boolean ok = TinyAsrNative.setPara(m, models + "/tinypar.tpar", err);
        System.out.println("tinypar=" + ok + (ok ? "" : " " + err[0]));

        // Bad language must fail cleanly with a reason.
        long bad = TinyAsrNative.sessionNew(m, "en,fa", 0, false, err);
        System.out.println("list-lang rejected=" + (bad == 0) + " reason=" + err[0]);

        long sess = TinyAsrNative.sessionNew(m, lang, 0, false, err);
        if (sess == 0) { System.out.println("session failed: " + err[0]); System.exit(1); }
        if (a.length > 4) TinyAsrNative.sessionSetContext(sess, a[4], null, null, 0f);
        int chunk = 1600; long t0 = System.nanoTime();
        StringBuilder events = new StringBuilder();
        for (int off = 0; off < pcm.length; off += chunk) {
            int n = Math.min(chunk, pcm.length - off);
            float[] c = new float[n]; System.arraycopy(pcm, off, c, 0, n);
            String ev = s(TinyAsrNative.sessionPush(sess, c, n));
            if (ev != null && !ev.equals("[]")) events.append("push@").append(off / 16).append("ms ").append(ev).append('\n');
        }
        // Trailing silence so the end-of-turn head can fire, as after the user stops talking.
        float[] sil = new float[chunk];
        for (int i = 0; i < 10; i++) { String ev = s(TinyAsrNative.sessionPush(sess, sil, chunk)); if (ev != null && !ev.equals("[]")) events.append("sil ").append(ev).append('\n'); }
        String fin = s(TinyAsrNative.sessionFinish(sess));
        events.append("finish ").append(fin).append('\n');
        double secs = (System.nanoTime() - t0) / 1e9;
        TinyAsrNative.sessionFree(sess);
        System.out.print(events);
        System.out.printf("streaming: %.2fs audio in %.2fs%n", pcm.length / 16000.0, secs);

        long f = TinyAsrNative.fileNew(m, lang, 4, err);
        TinyAsrNative.filePush(f, pcm, pcm.length);
        TinyAsrNative.fileFinish(f);
        StringBuilder words = new StringBuilder(); String piece;
        while ((piece = s(TinyAsrNative.fileNext(f))) != null) words.append(piece);
        TinyAsrNative.fileFree(f);
        System.out.println("file: " + words);
        TinyAsrNative.free(m);
        if (!fin.contains("\"text\"") && !events.toString().contains("commit")) System.exit(1);
        if (!words.toString().contains("\"text\"")) System.exit(1);
    }
}
