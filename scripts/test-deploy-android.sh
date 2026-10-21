#!/usr/bin/env bash
# Deterministic contract checks for the repo-level Android deployment wrapper.
# The OTA publisher is replaced with a local fake; no network, build,
# publication, or device installation occurs. A sentinel ADB binary proves the
# publication wrapper never inspects or mutates connected devices.

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TMP_DIR="$(mktemp -d)"
FAKE_BIN="$TMP_DIR/bin"
mkdir -p "$FAKE_BIN"
trap 'rm -rf "$TMP_DIR"' EXIT

cat > "$FAKE_BIN/bash" <<'FAKE_BASH'
#!/bin/bash
set -euo pipefail
if [[ "${1:-}" == */android_app/deploy/ota/sync-vps.sh ]]; then
  printf '%s\n' "${MOA_VPS_SSH:-}" > "$FAKE_SYNC_TARGET_RECEIPT"
  exit "${FAKE_SYNC_STATUS:-0}"
fi
if [[ "${1:-}" == */android_app/deploy/ota/build-ota-artifact.sh ]]; then
  printf '%s\n' "${GITHUB_SHA:-missing}" > "$FAKE_BUILD_SHA_RECEIPT"
  exit "${FAKE_BUILD_STATUS:-0}"
fi
if [[ "${1:-}" == */scripts/release/local-release.sh ]]; then
  printf '%s\n' "${2:-missing}" > "$FAKE_LOCAL_RELEASE_RECEIPT"
  exit "${FAKE_LOCAL_RELEASE_STATUS:-0}"
fi
exec /bin/bash "$@"
FAKE_BASH

cat > "$FAKE_BIN/ssh" <<'FAKE_SSH'
#!/bin/bash
set -euo pipefail
if [ "${FAKE_STABLE_AUTHORITY_STATUS:-0}" -ne 0 ]; then exit "$FAKE_STABLE_AUTHORITY_STATUS"; fi
printf '%s' "${FAKE_STABLE_SHA:-}"
FAKE_SSH

cat > "$FAKE_BIN/adb" <<'FAKE_ADB'
#!/bin/bash
set -euo pipefail
printf 'called\n' > "$FAKE_ADB_CALL_RECEIPT"
exit 97
FAKE_ADB

cat > "$FAKE_BIN/curl" <<'FAKE_CURL'
#!/bin/bash
exit 1
FAKE_CURL
chmod +x "$FAKE_BIN/bash" "$FAKE_BIN/adb" "$FAKE_BIN/curl" "$FAKE_BIN/ssh"

run_deploy() {
  local case_dir="$1"
  shift
  mkdir -p "$case_dir/state"
  env \
    PATH="$FAKE_BIN:$PATH" \
    MOA_DEPLOY_STATE_DIR="$case_dir/state" \
    FAKE_SYNC_TARGET_RECEIPT="$case_dir/sync-target" \
    FAKE_BUILD_SHA_RECEIPT="$case_dir/build-sha" \
    FAKE_LOCAL_RELEASE_RECEIPT="$case_dir/local-release" \
    FAKE_ADB_CALL_RECEIPT="$case_dir/adb-called" \
    FAKE_STABLE_SHA="${FAKE_STABLE_SHA-$(git -C "$ROOT_DIR" rev-parse HEAD)}" \
    GATEWAY_URL="http://127.0.0.1:1" \
    "$@" \
    /bin/bash "$ROOT_DIR/scripts/deploy.sh" android \
      --direct-deploy --target chief-moa-production >"$case_dir/output" 2>&1
}

case_dir="$TMP_DIR/local-only"
mkdir -p "$case_dir/state"
printf '{"production":{"identity":"chief-moa-production","vps_ssh":"qa@canonical.example","public_gateway_url":"https://api.example"}}\n' \
  > "$case_dir/targets.json"
env PATH="$FAKE_BIN:$PATH" \
  MOA_DEPLOY_STATE_DIR="$case_dir/state" \
  MOA_DEPLOY_TARGETS_FILE="$case_dir/targets.json" \
  FAKE_LOCAL_RELEASE_RECEIPT="$case_dir/local-release" \
  FAKE_SYNC_TARGET_RECEIPT="$case_dir/sync-target" \
  /bin/bash "$ROOT_DIR/scripts/deploy.sh" android >"$case_dir/output" 2>&1
[ "$(cat "$case_dir/local-release")" = android ]
[ ! -e "$case_dir/sync-target" ]
[ ! -e "$case_dir/state/android.sha" ]

case_dir="$TMP_DIR/wrong-target"
mkdir -p "$case_dir/state"
printf '{"production":{"identity":"chief-moa-production","vps_ssh":"qa@canonical.example","public_gateway_url":"https://api.example"}}\n' \
  > "$case_dir/targets.json"
if env PATH="$FAKE_BIN:$PATH" \
  MOA_DEPLOY_STATE_DIR="$case_dir/state" \
  MOA_DEPLOY_TARGETS_FILE="$case_dir/targets.json" \
  FAKE_LOCAL_RELEASE_RECEIPT="$case_dir/local-release" \
  /bin/bash "$ROOT_DIR/scripts/deploy.sh" android \
    --direct-deploy --target wrong-production >"$case_dir/output" 2>&1; then exit 1; fi
[ ! -e "$case_dir/local-release" ]
grep -Fq 'target identity mismatch' "$case_dir/output"

case_dir="$TMP_DIR/canonical-target"
mkdir -p "$case_dir"
printf '{"production":{"identity":"chief-moa-production","vps_ssh":"qa@canonical.example","public_gateway_url":"https://api.example"}}\n' \
  > "$case_dir/targets.json"
run_deploy "$case_dir"
[ "$(cat "$case_dir/sync-target")" = root@10.147.17.179 ]
[ -f "$case_dir/state/android.sha" ]
grep -Fq 'publication receipt verified' "$case_dir/output"
grep -Fq 'installation remains Android/user-owned through OTA' "$case_dir/output"
[ "$(cat "$case_dir/local-release")" = android ]
[ ! -e "$case_dir/adb-called" ]

case_dir="$TMP_DIR/env-override"
mkdir -p "$case_dir"
printf '{"production":{"identity":"chief-moa-production","vps_ssh":"qa@canonical.example","public_gateway_url":"https://api.example"}}\n' \
  > "$case_dir/targets.json"
run_deploy "$case_dir" MOA_VPS_SSH=qa@override.example
[ "$(cat "$case_dir/sync-target")" = root@10.147.17.179 ]

case_dir="$TMP_DIR/verification-failure"
mkdir -p "$case_dir"
printf '{"production":{"identity":"chief-moa-production","vps_ssh":"qa@canonical.example","public_gateway_url":"https://api.example"}}\n' \
  > "$case_dir/targets.json"
if run_deploy "$case_dir" FAKE_SYNC_STATUS=1; then exit 1; fi
[ ! -e "$case_dir/state/android.sha" ]
grep -Fq 'not marking Android deployed' "$case_dir/output"

case_dir="$TMP_DIR/missing-stable-authority"
mkdir -p "$case_dir"
printf '{"production":{"identity":"chief-moa-production","vps_ssh":"qa@canonical.example","public_gateway_url":"https://api.example"}}\n' \
  > "$case_dir/targets.json"
if FAKE_STABLE_SHA= run_deploy "$case_dir"; then exit 1; fi
[ ! -e "$case_dir/build-sha" ]
[ ! -e "$case_dir/state/android.sha" ]
grep -Fq 'deployed stable Git authority is missing or invalid' "$case_dir/output"

case_dir="$TMP_DIR/unresolvable-stable-authority"
mkdir -p "$case_dir"
printf '{"production":{"identity":"chief-moa-production","vps_ssh":"qa@canonical.example","public_gateway_url":"https://api.example"}}\n' \
  > "$case_dir/targets.json"
if FAKE_STABLE_SHA=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa run_deploy "$case_dir"; then exit 1; fi
[ ! -e "$case_dir/build-sha" ]
[ ! -e "$case_dir/state/android.sha" ]
grep -Fq 'not uniquely resolvable' "$case_dir/output"

# Execute the actual container-side reader against isolated stores. The SSH fake
# above intentionally cannot catch a stale hard-coded path in that reader.
node - "$ROOT_DIR" "$TMP_DIR" <<'NODE'
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const [root, temporary] = process.argv.slice(2);
const source = fs.readFileSync(path.join(root, 'scripts/deploy.sh'), 'utf8');
const remote = source.match(/<<'REMOTE_STABLE_SHA'\n([\s\S]*?)\nREMOTE_STABLE_SHA/)[1];
const reader = remote.match(/<<'NODE'\n([\s\S]*?)\nNODE/)[1];
const oldSha = 'a'.repeat(40);
const newSha = 'b'.repeat(40);
function store(name, sha) {
  const dir = path.join(temporary, name);
  fs.mkdirSync(path.join(dir, 'releases', 'current-release'), { recursive: true });
  fs.symlinkSync('releases/current-release', path.join(dir, 'current'));
  fs.writeFileSync(path.join(dir, 'latest.json'), JSON.stringify({ git_sha: sha }));
  return dir;
}
const legacy = store('legacy-reader', oldSha);
const primary = store('primary-reader', newSha);
const empty = path.join(temporary, 'empty-reader');
function read(primaryDir, legacyDir) {
  return spawnSync(process.execPath, ['-'], {
    cwd: path.join(root, 'gateway'), input: reader, encoding: 'utf8',
    env: { ...process.env, ANDROID_OTA_DIR: primaryDir, ANDROID_OTA_LEGACY_DIR: legacyDir },
  });
}
assert.equal(read(primary, legacy).stdout, newSha, 'populated primary overrides stale legacy');
assert.equal(read(empty, legacy).stdout, oldSha, 'legacy remains authoritative before cutover');
assert.equal(read(primary, empty).stdout, newSha, 'legacy removal does not break releases');
assert.notEqual(read(empty, empty).status, 0, 'missing authority blocks publication');
fs.writeFileSync(path.join(primary, 'latest.json'), JSON.stringify({ git_sha: 'invalid' }));
assert.notEqual(read(primary, legacy).status, 0, 'invalid primary never falls back to stale legacy');
console.log('Android stable authority reader passed (5 store cutover cases).');
NODE

echo "Android deploy wrapper contract passed (local-only default, explicit verified target, lineage authority, immutable full-SHA candidate, OTA-only publication)."
