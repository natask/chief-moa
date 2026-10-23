package ag.companion;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public final class MoaStreamingVoiceTerminalSocketPolicyTest {
    @Test
    public void retainsOnlyRecoverableCompletedTtsDeliveries() throws Exception {
        assertTrue(MoaStreamingVoiceSessionController.retainsSocketForTtsRetry(
                "completed", new JSONObject().put("tts_delivery", "partial")));
        assertTrue(MoaStreamingVoiceSessionController.retainsSocketForTtsRetry(
                "completed", new JSONObject().put("tts_delivery", "failed")));
    }

    @Test
    public void releasesSocketForTerminalOutcomesWithoutRetryAuthority() throws Exception {
        assertFalse(MoaStreamingVoiceSessionController.retainsSocketForTtsRetry(
                "completed", new JSONObject().put("tts_delivery", "complete")));
        assertFalse(MoaStreamingVoiceSessionController.retainsSocketForTtsRetry(
                "completed", new JSONObject().put("tts_delivery", "not_requested")));
        assertFalse(MoaStreamingVoiceSessionController.retainsSocketForTtsRetry(
                "error", new JSONObject().put("tts_delivery", "failed")));
        assertFalse(MoaStreamingVoiceSessionController.retainsSocketForTtsRetry(
                "no_speech", new JSONObject()));
        assertFalse(MoaStreamingVoiceSessionController.retainsSocketForTtsRetry(
                "completed", null));
    }
}
