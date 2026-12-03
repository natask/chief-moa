package ag.companion;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class AgThoughtProcessorTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private static final class FakeGateway implements AgThoughtProcessor.Gateway {
        final List<String> calls = new ArrayList<>();
        boolean failRewrite;
        String retranscript = "";
        JSONObject lastRewrite;
        JSONObject lastChat;

        @Override public JSONObject rewrite(JSONObject body) throws Exception {
            calls.add("rewrite");
            lastRewrite = body;
            if (failRewrite) throw new IllegalStateException("HTTP 503 busy");
            return new JSONObject().put("text", "Clean words.");
        }

        @Override public JSONObject chat(JSONObject body) throws Exception {
            calls.add("chat");
            lastChat = body;
            return new JSONObject().put("text", "Headline\n- idea");
        }

        @Override public JSONObject retranscribe(String sessionId, String turnId) throws Exception {
            calls.add("retranscribe:" + sessionId + "/" + turnId);
            return new JSONObject().put("transcript", retranscript);
        }
    }

    private static AgThoughtStore.Thought thought(String raw) {
        AgThoughtStore.Thought t = new AgThoughtStore.Thought();
        t.id = "th_1_abc";
        t.sessionId = "sess";
        t.turnId = "turn_1";
        t.raw = raw;
        return t;
    }

    @Test public void cleansAndSummarizesRawWords() throws Exception {
        FakeGateway gateway = new FakeGateway();
        AgThoughtStore.Thought t = thought("um so I think we should ship the thing");
        new AgThoughtProcessor(gateway, "android_x").process(t);
        assertEquals(AgThoughtStore.DONE, t.status);
        assertEquals("Clean words.", t.cleaned);
        assertEquals("Headline\n- idea", t.summary);
        assertEquals(AgThoughtProcessor.sha256(t.raw),
                gateway.lastRewrite.getJSONObject("binding").getString("source_sha256"));
        assertEquals(AgThoughtProcessor.STYLE_DIGEST, gateway.lastRewrite.getString("style_digest"));
        assertEquals("incognito", gateway.lastChat.getString("context_action"));
        assertEquals("android_x", gateway.lastChat.getString("device_id"));
        assertEquals(AgThoughtProcessor.SUMMARY_INSTRUCTION,
                gateway.lastChat.getJSONObject("profile_overrides").getString("system_prompt"));
    }

    @Test public void failureKeepsRawAndAsksForRetry() {
        FakeGateway gateway = new FakeGateway();
        gateway.failRewrite = true;
        AgThoughtStore.Thought t = thought("keep these words");
        new AgThoughtProcessor(gateway, "").process(t);
        assertEquals(AgThoughtStore.NEEDS_RETRY, t.status);
        assertEquals("keep these words", t.raw);
        assertTrue(t.error.contains("503"));
    }

    @Test public void retryOnlyRunsMissingSteps() {
        FakeGateway gateway = new FakeGateway();
        AgThoughtStore.Thought t = thought("words");
        t.cleaned = "Already clean.";
        new AgThoughtProcessor(gateway, "").process(t);
        assertEquals(List.of("chat"), gateway.calls);
        assertEquals(AgThoughtStore.DONE, t.status);
    }

    @Test public void recoversWordsFromServerAudioWhenTranscriptIsMissing() {
        FakeGateway gateway = new FakeGateway();
        gateway.retranscript = "recovered words";
        AgThoughtStore.Thought t = thought("");
        new AgThoughtProcessor(gateway, "").process(t);
        assertEquals("retranscribe:sess/turn_1", gateway.calls.get(0));
        assertEquals("recovered words", t.raw);
        assertEquals(AgThoughtStore.DONE, t.status);
    }

    @Test public void requestIdMatchesGatewayPattern() throws Exception {
        JSONObject body = AgThoughtProcessor.rewriteBody("x", "th_1/../bad id", "turn 1");
        String requestId = body.getJSONObject("binding").getString("request_id");
        assertTrue(requestId.matches("^[a-zA-Z0-9._:-]+$"));
        assertEquals("turn1", body.getJSONObject("binding").getString("source_turn_id"));
    }

    @Test public void briefHeadlineIsBoldAndLevelIsBounded() {
        assertEquals(0f, AgThoughtsActivity.rms(new byte[0]), 0f);
        assertTrue(AgThoughtsActivity.rms(new byte[] {(byte) 0xff, 0x7f}) > 0.9f);
        assertEquals("15s", AgThoughtsActivity.formatDuration(15_400));
        assertEquals(0f, AgThoughtsActivity.meterFraction(0f), 0f);
        assertEquals(0.6f, AgThoughtsActivity.meterFraction(0.1f), 0.01f);
        assertEquals(1f, AgThoughtsActivity.meterFraction(1f), 0f);
        assertEquals("1:05", AgThoughtsActivity.formatDuration(65_000));
    }

    @Test public void storeSavesListsAndRepairsAudio() throws Exception {
        File base = folder.newFolder();
        AgThoughtStore store = new AgThoughtStore(base);
        AgThoughtStore.Thought t = store.create(1000);
        t.raw = "hello";
        store.save(t);
        AgThoughtStore.AudioWriter writer = store.openAudio(t.id);
        writer.write(new byte[32000]);
        // Simulate a crash: data written, header never fixed.
        File wav = store.audioFile(t.id);
        assertEquals(1000L, writer.close());
        Files.write(wav.toPath(), AgThoughtStore.wavHeader(0), java.nio.file.StandardOpenOption.WRITE);
        store.recoverAudio();
        byte[] header = Files.readAllBytes(wav.toPath());
        int dataSize = (header[40] & 0xff) | (header[41] & 0xff) << 8 | (header[42] & 0xff) << 16;
        assertEquals(32000, dataSize);
        assertEquals("hello", store.list().get(0).raw);
    }
}
