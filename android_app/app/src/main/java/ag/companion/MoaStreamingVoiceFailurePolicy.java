package ag.companion;

/** Decides whether a failed streaming turn may reconnect without user review. */
final class MoaStreamingVoiceFailurePolicy {
    enum Action {
        SILENT_RETRY,
        SHOW_RECOVERY
    }

    private MoaStreamingVoiceFailurePolicy() {
    }

    static Action decide(boolean commitRequested, boolean audioCaptured,
            String transcript, boolean alreadyRetried) {
        boolean emptyTranscript = transcript == null || transcript.trim().isEmpty();
        return !commitRequested && !audioCaptured && emptyTranscript && !alreadyRetried
                ? Action.SILENT_RETRY
                : Action.SHOW_RECOVERY;
    }
}
