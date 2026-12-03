"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const { effectiveProfileForSession } = require("../lib/voice-session-server");
const { buildChirpTranscriptionPrompt } = require("../lib/chirp-transcription-prompt");

test("a session override replaces speaker context for that session only", () => {
  const base = { speaker_context: "Bias toward technical words.", voice: "x" };
  const next = effectiveProfileForSession(base, { profile_override: { speaker_context: "Everyday personal notes.\nPlain words." } });
  assert.equal(next.speaker_context, "Everyday personal notes. Plain words.");
  assert.equal(base.speaker_context, "Bias toward technical words.");
  assert.match(buildChirpTranscriptionPrompt(["en-US"], next), /Everyday personal notes/);
});

test("no override keeps the stored speaker context", () => {
  const next = effectiveProfileForSession({ speaker_context: "Stored." }, {});
  assert.equal(next.speaker_context, "Stored.");
});

test("the default context no longer forces technical senses", () => {
  const source = require("node:fs").readFileSync(require.resolve("../lib/agent-profile"), "utf8");
  assert.doesNotMatch(source, /Bias recognition toward technical terminology/);
});
