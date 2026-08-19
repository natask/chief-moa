# Voice Context-Preflight Latency Evidence — 2026-08-18

## Decision

Remove the serial context-management model preflight from cascaded voice when
the deterministic resolver returns one of its closed safe action/source pairs.
Keep exact client actions authoritative, retain explicit new/fork/incognito
phrases, and fall back to preflight for an unknown pair. Do not change chat.

## Production evidence

The read-only cohort contained 178 completed cascaded turns from the preceding
30 days. The active production path was Chirp 3 STT, `gemini-3.5-flash`
reasoning, and `gemini-3.1-flash-tts-preview`, with streaming and content-free
provider prewarm enabled.

The provider pipeline's post-STT timing fields showed:

| Metric | Samples | p50 | p95 |
| --- | ---: | ---: | ---: |
| First audio after the reply pipeline started | 174 | 9,320 ms | 14,962 ms |
| Reasoning stage | 178 | 7,446 ms | 15,220 ms |
| Overlapping TTS stage total | 178 | 16,415 ms | 36,480 ms |

The TTS total is not an isolated synthesis duration. Its clock starts before
the reasoning stage and ends after all synthesized chunks, so it overlaps the
model wait. The session-level first-audio clock is also not suitable for this
decision because it begins at `session_start` and includes the user's recording
duration.

The existing three-word context-preflight fast path supplied the comparison:

| Transcript word cohort | Turns | Reasoning p50 | First-audio p50 |
| --- | ---: | ---: | ---: |
| 1–3 words, preflight skipped | 20 | 2,280 ms | 4,459 ms |
| 4–8 words, preflight retained | 36 | 7,373 ms | 9,247 ms |
| 9–20 words, preflight retained | 49 | 7,396 ms | 9,483 ms |
| 21+ words, preflight retained | 69 | 8,211 ms | 9,667 ms |

This makes the redundant model round-trip the largest removable wait. The
expected median first-audio improvement for ordinary turns is about 4.8–5.1
seconds, bringing the current cohort near the existing 4.5-second fast-path
median. The remaining roughly two seconds includes first-answer-token,
microbatching, hosted synthesis, and gateway delivery and needs separate
provider evidence before another change.

## Boundaries

- No transcript, audio, identity, or secret content was retained in this note.
- This evidence does not select a different TTS or native-live provider.
- Production confirmation requires a new post-promotion cohort and the normal
  guarded preview, drain, rollback, compatibility, and smoke checks.
