"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { STYLE_DIGEST, STYLE_ID, STYLE_VERSION } = require("../lib/writing-style-rewrite");

test("Android Thoughts pins the gateway writing-style contract", () => {
  const source = fs.readFileSync(path.join(__dirname, "../../android_app/app/src/main/java/ag/companion/AgThoughtProcessor.java"), "utf8");
  assert.ok(source.includes(`"${STYLE_DIGEST}"`), "STYLE_DIGEST drifted; update AgThoughtProcessor.STYLE_DIGEST");
  assert.ok(source.includes(`STYLE_ID = "${STYLE_ID}"`));
  assert.ok(source.includes(`STYLE_VERSION = "${STYLE_VERSION}"`));
});
