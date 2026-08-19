package ag.companion;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public final class MoaStreamingVoiceFailurePolicyTest {
    @Test
    public void capturedAudioWithoutPartialSurfacesRecoveryAndPreservesTurnIdentity() {
        assertEquals(MoaStreamingVoiceFailurePolicy.Action.SHOW_RECOVERY,
                MoaStreamingVoiceFailurePolicy.decide(false, true, "", false));

        MoaVoiceFailureDraft draft = new MoaVoiceFailureDraft();
        draft.begin("turn_pcm_before_socket_failure");
        MoaVoiceFailureDraft.Snapshot failed = draft.fail(
                "turn_pcm_before_socket_failure", "", "socket closed", true);

        assertEquals("turn_pcm_before_socket_failure", failed.requestId);
        assertTrue(failed.capturedAudioWithoutTranscript);
        assertTrue(draft.hasFailedDraft());
        assertEquals(failed.requestId, draft.snapshot().requestId);
    }

    @Test
    public void onlyTrulyEmptyFirstFailureMayRetrySilently() {
        assertEquals(MoaStreamingVoiceFailurePolicy.Action.SILENT_RETRY,
                MoaStreamingVoiceFailurePolicy.decide(false, false, "", false));
        assertEquals(MoaStreamingVoiceFailurePolicy.Action.SHOW_RECOVERY,
                MoaStreamingVoiceFailurePolicy.decide(true, false, "", false));
        assertEquals(MoaStreamingVoiceFailurePolicy.Action.SHOW_RECOVERY,
                MoaStreamingVoiceFailurePolicy.decide(false, false, "partial", false));
        assertEquals(MoaStreamingVoiceFailurePolicy.Action.SHOW_RECOVERY,
                MoaStreamingVoiceFailurePolicy.decide(false, false, "", true));
    }
}
