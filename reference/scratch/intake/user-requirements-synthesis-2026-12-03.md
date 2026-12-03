# Ag requirements synthesis

Date: 2026-12-03.

This file merges what the owner has asked Ag (Chief Moa) to do across past chats. Sources:

- `__LOG__.md` in this repo (2026-06-27 to 2026-07-14).
- Claude Code and Codex sessions that mention Chief Moa, Ag, or agee (2026-08-07 to 2026-12-03).
- Switchboard intents for the `chiefmoa` project.
- The Nati & Eldi messenger sessions (`projs/voicesms`). On 2026-12-03 the owner asked Ag to copy how that app handles voice.
- `CORE_PRODUCT_INTENT.md` for current status.

Status values come from the 2026-07-29 verified state in `CORE_PRODUCT_INTENT.md`, unless a line says otherwise. "Unknown" means no evidence was found.

## 1. Product shape

The owner said these again and again. Each later section depends on them.

| Requirement | Owner's words, paraphrased | Status |
| --- | --- | --- |
| One agent, one session history, one pipeline, many surfaces | "multiple surfaces, single agent, single sessions chat history single pipeline" | Partial. Shared history works on Android and browser. |
| Surfaces: Android, browser, Mac, Windows, iPhone | "deployment across all machines, iphone android mac browser and windows" | Android and browser partial. Mac menu-bar app exists. Windows is a scaffold. iPhone is missing. |
| The owner owns it: open source, self-hostable, runs on the owner's VPS | "building something that you own" | Partial. The gateway runs on the owner's DigitalOcean VPS. |
| Built for the owner first, then for people like the owner | "function stuff that I actually end up using" | Ongoing. |
| Reuse existing tools before building new ones | "build on what other people have built" | Ongoing. |

## 2. Never lose what I said

| Requirement | Status |
| --- | --- |
| Store every spoken input as audio on the device and on the server | Server archive done. Device copy added in Thoughts on 2026-12-03 (commit 37e57b18). |
| Play back anything I said | Partial. Thoughts plays its local copy. |
| Re-transcribe from stored audio when the transcript is wrong or empty | Gateway endpoint done. Thoughts uses it on retry. |
| History and search over everything I said | Partial. History is done. Search is unknown. |
| Show clearly when it is recording, with review and delete | Missing. |

## 3. Voice pipeline

| Requirement | Status |
| --- | --- |
| Works every time: no lost first words, no "voice captured" or "done" with no reply, no "Failed to fetch" | Partial. Production uses streaming Chirp 3. Physical-phone QA is still open. |
| English and Amharic only. I choose. Never Hindi or other languages. | Unknown for Ag. Done in Nati & Eldi. |
| Show the language it hears and the language it speaks | Unknown. |
| If I say speak Amharic, it speaks only Amharic | Unknown. |
| Low latency: stream the reply into speech in chunks | Partial. Streaming exists. The end-to-end metric is open. |
| Knows where I interrupted it, and "continue" resumes from that spot | Unknown. |
| Can keep talking past one reply's token limit | Unknown. |
| "Shut up" or "stop" stops speech at once, on its own fast path | Unknown. |
| Always-on mode I can keep talking to | Unknown. |
| Tap once: talk in this session. Tap twice: new session. Hold: push to talk. A clear cancel. | Partial. Defined in the product contract. |
| Tests and evals for audio stored, transcript, model call, and reply | Partial. Voice eval scripts exist. |

## 4. Thoughts: capture, clean up, summarize

Asked on 2026-12-03, and earlier in the 2026-11-29 note about dictating thoughts. The owner also asked Ag to copy how Nati & Eldi handles voice notes.

| Requirement | Status |
| --- | --- |
| Press my own app icon, talk, and get my thoughts summarized | Built in Thoughts (37e57b18). Installed on the phone, but blocked by the missing gateway token. |
| Clean up and uplevel what I said | Built in Thoughts. Uses the gateway writing-style rewrite. |
| Keep the audio, and recover the words if transcription fails | Built in Thoughts. |
| Brief first, in the language I spoke. Full words fold under it. | Partial. Thoughts shows the summary first. The language rule is untested. |
| Regenerate button when I don't like the result | Partial. Retry exists only for failed steps. |
| Brief points carry time ranges. Tap one to hear that part. | Missing in Ag. Done in Nati & Eldi. |
| Waveform that spans the whole recording, with drag to scrub and 1x, 1.5x, and 2x speeds | Missing in Ag. Done in Nati & Eldi. |
| Edit a thought by voice and splice thoughts together | Missing. |
| Send a thought for review, with comments on a word, line, or paragraph | Missing. |
| Star or pin a thought to find it later | Missing. |

## 5. Change the agent by talking to it

| Requirement | Status |
| --- | --- |
| Change by voice: hearing language, speaking language, voice (female, male, and others), and name | Unknown. Profile overrides exist. |
| Change the voice, then hear the last reply again in the new voice | Unknown. |
| Every change can be undone by voice and can never break the app | Unknown. |
| Keep my identity rules. Asked "who created you", it names me, not Google. | Reported broken on 2026-07-13. |
| A separate agent does customization and tool calls. The talking agent stays responsive. | Unknown. |

## 6. Companion, mascot, and UI

| Requirement | Status |
| --- | --- |
| A pet-like mascot as the main interface. It returns to where I placed it and moves when told. | Partial. A pet-sharing API exists. |
| Animated and live, like Gemini Live: mouth moves when it speaks, 2D or 3D | Missing. |
| Skins and characters I can download, share, and build. Each has its own voice, with optional voice cloning. | Missing. |
| The Android overlay must not cover what I'm doing, and must look clean | Reported broken on 2026-07-13. |
| Messages don't vanish while I read. Swipe to dismiss a message and everything above it. | Unknown. |
| The full app holds history, settings, and approvals. The overlay stays small and fast. | Partial. |
| Android: open from the assistant gesture. Desktop: tray app with a shortcut. | Android assist path done. Mac menu-bar app exists. |

## 7. Intents and background work

| Requirement | Status |
| --- | --- |
| Each distinct thing I say becomes a durable intent | Partial. Switchboard stores intents. The Chief Moa capture handoff is being verified. |
| Agents work on each intent in the background until done | Partial. Switchboard launches owners. Several Chief Moa intents are blocked. |
| Agents ping me when done or when they need me | Partial. |
| Many tasks at once, from one chat | Partial. |
| Voice is how I start, check, and steer tasks. The agent opens the right view for me. | Missing. |
| Hosted runners on my VPS so agents don't need my whole machine | Partial. A worker-pull mode exists. |

## 8. Browser

| Requirement | Status |
| --- | --- |
| Read the page and answer questions about it | Done. |
| Open, close, and organize tabs | Partial. |
| Change the page by asking: CSS and JS tweaks saved per site, from the agee and Tweeks idea | Partial. A scoped userscript runtime exists. Agent delivery is open. |
| Do work in the background, notify me, and let me review and comment | Partial. |
| Anchored UI and annotations on the page | Missing. |
| Approval before any purchase or payment | Missing. |

## 9. Desktop context

| Requirement | Status |
| --- | --- |
| Mac look-and-ask: it knows what I'm doing on screen, cheaply | Missing. Next in the work order. |
| Capture what matters to my projects, not a raw screen recording | Missing. |
| Windows companion | Scaffold only. |

## 10. Accounts, hosting, and release

| Requirement | Status |
| --- | --- |
| Sign in with Google through Better Auth, with per-device sign-in | Being verified. Production still uses one shared token. |
| One-click self-host, or tell the agent "self-host this for me" | Partial. |
| A credential keeper that refreshes logins and pings me when one expires | Missing. |
| Local build and deploy with no GitHub runners. OTA updates to my phone. | Done. Local gates, push-master, and the OTA publisher exist. |
| Fast, exact releases | Blocked (`int_d0b8d142c5c9`). |
| Reliable production storage, OTA, and backup | Blocked (`int_2a5f50a1ffe5`). |
| Privacy policy and retention controls before other users join | Missing. |

## 11. Operating rule from 2026-12-03

- Existing Ag features, the overlay above all, must keep working while new ones land.
- Thoughts opens as part of Ag, from its own icon.
- "Done" means working on my real phone and my machines, not only in tests.
- Go surface by surface: Android first, then browser, then Mac, then Windows and iPhone.

## Suggested next steps

1. Restore Ag on the phone by publishing the production OTA build that carries the gateway token. Then test the overlay and Thoughts with real speech.
2. Close the voice basics in section 3 on Android: English and Amharic only, visible languages, instant stop, and the interruption point.
3. Finish Thoughts with the Nati & Eldi voice features in section 4: timed brief, waveform scrub, regenerate, and star.
4. Add voice customization with undo (section 5) and fix the identity rule.
5. Rework the overlay and mascot UI (section 6).
6. Unblock the release and storage intents, then move on to browser, Mac, Windows, and iPhone.
