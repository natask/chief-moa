package ag.companion;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Local, durable record of each spoken thought. Audio is written to disk while
 * the user talks, so a crash, a dropped socket, or a failed model call never
 * loses what was said. Nothing here is ever deleted automatically.
 */
final class AgThoughtStore {
    static final String PENDING = "pending";
    static final String PROCESSING = "processing";
    static final String DONE = "done";
    static final String NEEDS_RETRY = "needs_retry";

    private static final int WAV_HEADER_BYTES = 44;
    private final File dir;

    AgThoughtStore(File baseDir) {
        dir = new File(baseDir, "thoughts");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("cannot create thoughts directory");
        }
    }

    static final class Thought {
        String id = "";
        long createdAt;
        long durationMs;
        String status = PENDING;
        String sessionId = "";
        String turnId = "";
        String raw = "";
        String cleaned = "";
        String summary = "";
        String error = "";

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("id", id).put("created_at", createdAt).put("duration_ms", durationMs)
                    .put("status", status).put("session_id", sessionId).put("turn_id", turnId)
                    .put("raw", raw).put("cleaned", cleaned).put("summary", summary).put("error", error);
        }

        static Thought fromJson(JSONObject json) {
            Thought t = new Thought();
            t.id = json.optString("id", "");
            t.createdAt = json.optLong("created_at", 0);
            t.durationMs = json.optLong("duration_ms", 0);
            t.status = json.optString("status", PENDING);
            t.sessionId = json.optString("session_id", "");
            t.turnId = json.optString("turn_id", "");
            t.raw = json.optString("raw", "");
            t.cleaned = json.optString("cleaned", "");
            t.summary = json.optString("summary", "");
            t.error = json.optString("error", "");
            return t;
        }

        boolean needsWork() {
            return !DONE.equals(status);
        }
    }

    Thought create(long now) {
        Thought t = new Thought();
        t.id = "th_" + now + "_" + UUID.randomUUID().toString().substring(0, 8);
        t.createdAt = now;
        return t;
    }

    synchronized void save(Thought thought) throws IOException {
        try {
            File target = new File(dir, thought.id + ".json");
            File tmp = new File(dir, thought.id + ".json.tmp");
            Files.write(tmp.toPath(), thought.toJson().toString().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(target)) throw new IOException("could not save thought");
        } catch (JSONException error) {
            throw new IOException(error);
        }
    }

    synchronized List<Thought> list() {
        List<Thought> result = new ArrayList<>();
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null) return result;
        for (File file : files) {
            try {
                String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                result.add(Thought.fromJson(new JSONObject(text)));
            } catch (IOException | JSONException ignored) {
                // A damaged record keeps its audio file; skip only the metadata.
            }
        }
        Collections.sort(result, (a, b) -> Long.compare(b.createdAt, a.createdAt));
        return result;
    }

    File audioFile(String id) {
        return new File(dir, id + ".wav");
    }

    /** Streams PCM16 mono 16 kHz audio into a WAV file as it arrives. */
    final class AudioWriter {
        private final File file;
        private FileOutputStream out;
        private long pcmBytes;

        AudioWriter(String id) throws IOException {
            file = audioFile(id);
            out = new FileOutputStream(file);
            out.write(wavHeader(0));
        }

        synchronized void write(byte[] pcm) {
            if (out == null || pcm == null) return;
            try {
                out.write(pcm);
                pcmBytes += pcm.length;
            } catch (IOException ignored) {
                // Keep capturing; the gateway also archives this audio.
            }
        }

        synchronized long close() {
            if (out == null) return durationMs(pcmBytes);
            try {
                out.close();
            } catch (IOException ignored) {
            }
            out = null;
            fixWavHeader(file);
            return durationMs(pcmBytes);
        }
    }

    AudioWriter openAudio(String id) throws IOException {
        return new AudioWriter(id);
    }

    /** Repairs WAV headers left at zero length by an interrupted recording. */
    void recoverAudio() {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".wav"));
        if (files == null) return;
        for (File file : files) fixWavHeader(file);
    }

    static long durationMs(long pcmBytes) {
        return pcmBytes * 1000L / (16000L * 2L);
    }

    static void fixWavHeader(File file) {
        long length = file.length();
        if (length < WAV_HEADER_BYTES) return;
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            raf.seek(0);
            raf.write(wavHeader(length - WAV_HEADER_BYTES));
        } catch (IOException ignored) {
        }
    }

    static byte[] wavHeader(long pcmBytes) {
        int sampleRate = 16000;
        int byteRate = sampleRate * 2;
        long riffSize = 36 + pcmBytes;
        byte[] h = new byte[WAV_HEADER_BYTES];
        putAscii(h, 0, "RIFF");
        putInt(h, 4, (int) riffSize);
        putAscii(h, 8, "WAVE");
        putAscii(h, 12, "fmt ");
        putInt(h, 16, 16);
        putShort(h, 20, 1);
        putShort(h, 22, 1);
        putInt(h, 24, sampleRate);
        putInt(h, 28, byteRate);
        putShort(h, 32, 2);
        putShort(h, 34, 16);
        putAscii(h, 36, "data");
        putInt(h, 40, (int) pcmBytes);
        return h;
    }

    private static void putAscii(byte[] b, int at, String s) {
        byte[] bytes = s.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(bytes, 0, b, at, bytes.length);
    }

    private static void putInt(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >> 8);
        b[at + 2] = (byte) (v >> 16);
        b[at + 3] = (byte) (v >> 24);
    }

    private static void putShort(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >> 8);
    }
}
