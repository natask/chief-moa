## 0. Unblock Production (done in this change)

- [x] 0.1 Make OTA directory creation best-effort at gateway boot.
      `gateway/lib/android-ota.js` exports `ensurePublisherOwnedDir`, which
      returns `{dir, ready, reason}` and rethrows anything that is not
      EACCES/EPERM. `gateway/server.js` uses it for `ANDROID_OTA_DIR` and every
      channel directory.
      Acceptance: a channel directory the gateway user cannot traverse leaves
      the gateway serving and logs the reason; a non-permission failure still
      throws. Covered in `gateway/test/android-ota.test.js`.
- [x] 0.2 Release a deployment claim on lease expiry **or** matching claimant
      identity. `gateway/lib/deployment-claims.js` holds
      `currentDeploymentClaim`, `isClaimExpired` and `isClaimHeldByOther`;
      `assertDeploymentOperationClaimable` takes the claimant and
      `claimDeploymentRequest` passes it.
      Acceptance: the same worker re-presenting the same claim id is admitted;
      a different worker or claim id is rejected; an expired lease is
      reclaimable by anyone; an anonymous claimant is still treated as
      contention. Covered in `gateway/test/deployment-claims.test.js`.

## 1. Stop The Surfaces Sharing A Filesystem

- [x] 1.1 Give the Android OTA store its own Docker volume
      (`moa-ota-data` at `/srv/android-ota`) and resolve the serving directory
      between it and the legacy path, so the copy, the publisher cutover, and a
      gateway rollback are each reversible. `resolveStoreDir` in
      `gateway/lib/android-ota.js`, wired in `gateway/server.js`; volume and
      env in `docker-compose.yml` and `gateway/Dockerfile`.
      Acceptance: an empty new volume still serves the legacy store; a
      populated one takes over; neither strands the update endpoint. Covered in
      `gateway/test/android-ota.test.js`.
- [x] 1.3 Make `android_app/deploy/ota/sync-vps.sh` chown everything it creates
      to the gateway's uid (`MOA_VPS_OTA_OWNER_UID`, default 1000).
      Acceptance: after a publish, no path under the OTA store is unreadable by
      the gateway user. Covered by `test-sync-vps.sh`'s finalize path.
- [ ] 1.2 Execute the staged cutover on the droplet: copy the release bytes to
      the new volume, confirm the gateway serves from it, point the publisher at
      it, confirm one publish and one real phone install, then remove the legacy
      store.
      Acceptance: `/health` and the container log name the primary store, a
      publish succeeds against it, and a phone reports the installed version
      before anything legacy is removed.
- [ ] 1.4 Exclude the OTA store from the gateway DATA_DIR backup once step 1.2
      completes, and back it up on its own schedule.
      Acceptance: a gateway backup no longer contains `android-ota/` and drops
      by ~292 MB; the OTA store still has a restorable copy.
- [ ] 1.5 Report OTA store ownership drift at `/health`.
      Acceptance: a store containing a path the gateway cannot read is visible
      without reading container logs.

## 1b. Promotion Scheduling

- [x] 1a.1 Resolve Android stable lineage authority from the gateway's serving
      OTA store instead of the retired hard-coded legacy path. Reuse
      `resolveStoreDir` and its primary/legacy environment settings.
      Acceptance: the deployment wrapper reads the primary SHA after cutover,
      falls back before cutover, works after legacy removal, and blocks missing
      or invalid authority without consulting a stale predecessor. Covered by
      five isolated reader cases in `scripts/test-deploy-android.sh`.

- [x] 1b.1 Make promotion polling completion-relative and immune to its own
      trigger. `OnUnitInactiveSec=120` starts only after the one-shot worker
      exits, and the installer removes the retired activation-relative 1800s
      drop-in.
      Acceptance: a generated timer has no `OnUnitActiveSec`, carries the
      completion-relative trigger, removes the legacy override, and is covered
      by an isolated installer test.
- [x] 1b.2 Stop using a paid GitHub-hosted runner as the long-lived production
      observer. GitHub verifies and publishes the exact `vps-deploy` ref;
      `scripts/release/push-master.sh` waits for that exact SHA at public health
      from the operator machine, and same-ref CI runs cancel stale work.
      Acceptance: the workflow has no 40-minute observation job, the local
      observer rejects a different SHA, and the protected release command does
      not report completion until the active SHA matches.

## 2. Keep Deployment Identity Through Rollback

- [ ] 2.1 Pass `MOA_BUILD_SHA`, `MOA_BUILD_REF` and `MOA_BUILD_TIME` in
      `rollback_gateway()` at `scripts/vps/update.sh:53`, matching the forward
      path at lines 181-184.
      Acceptance: after a forced rollback in the update-rollback test,
      `/health` reports the restored commit and not `unknown`.
- [ ] 2.2 Extend `scripts/vps/test-update-rollback.sh` to assert the reported
      build sha after rollback.
      Acceptance: the test fails against the current rollback path and passes
      after 2.1.

## 3. Retention

- [x] 3.0 Remove deployment-time and scheduled full-state copies. Promotion
      preserves the existing Postgres and named data volumes and rolls code
      back to the predecessor on failure. The VPS backup timers and local pull
      agent are disabled; no promotion writes a `/data` archive.
      Acceptance: promotion scripts contain no backup or restore-check call,
      and the live timer units are disabled.

- [x] 3.2 Superseded by 3.0. The earlier tagged-backup retention implementation
      was removed with the full-state backup path.
- [x] 3.1 Superseded by 3.0; scheduled full-state backup automation is removed.
      Previous plan: move scheduled backups from count-based to age-based: all
      for 7 days, daily for 30, monthly off-host. Tagging (3.2) already stops
      promotion churn from evicting history; this bounds the window by time
      rather than by count.
      Acceptance: a quiet week and a busy week retain the same span of history.
- [x] 3.3 Superseded by 3.0. Refuse to prune a backup that the off-host mirror has not taken.
      Acceptance: pruning with no mirror record leaves the backup in place and
      logs why.
- [x] 3.4 Superseded by 3.0; all same-droplet snapshots were removed. Delete the unrestorable `20260706T084805Z` backup (0-byte dump) and
      make the prune report incomplete backups instead of skipping them
      silently.
      Acceptance: incomplete backups are named in the prune output.
- [ ] 3.5 Prune gateway images, preview worktrees and evidence JSON to the
      running version plus one predecessor after a successful promotion.
      Acceptance: after two promotions, at most two gateway images and one
      preview directory remain; evidence rows in Postgres are untouched.
- [x] 3.6 Prune Android releases and publish snapshots to `current` plus one,
      in the acknowledgement step that runs only after public verification has
      passed, ordering releases by the same `published_at` the gateway uses.
      Acceptance: `releases/` holds two entries after a publish, the rollback
      target still resolves, unreadable metadata keeps a release, and the live
      release and `current` pointer are re-checked afterwards. Covered in
      `android_app/deploy/ota/test-sync-vps.sh`.
- [x] 3.7 Make the 24-hour GCS blob spool janitor verify each exact remote
      object immediately before reclaiming its local durability copy. The
      in-memory upload marker is only a scheduling hint; reclamation requires a
      fresh object metadata read and a matching byte size and MD5 digest for an
      unchanged local inode. Missing, corrupt, or unverifiable objects remain
      local and are queued for repair.
      Acceptance: replacing an uploaded GCS object with same-size corrupt bytes
      cannot make the janitor delete the good local spool; the object is
      repaired, freshly re-verified, and only then reclaimed. Covered in
      `gateway/test/blob-store.test.js`.

## 4. The Plane

- [ ] 4.1 Add the `surface_version` event stream and projection to the
      release-control database.
      Acceptance: state transitions are appended as events and the current row
      is rebuildable from the log alone.
- [ ] 4.2 Record `rolling_out` on apply and `active` once post-apply health
      holds, for the gateway.
      Acceptance: a promotion leaves exactly one `active` gateway row naming
      the applied commit.
- [ ] 4.3 Report Android `rolling_out` on publish and `active` when the phone
      reports the new version, preserving the published-vs-installed
      distinction.
      Acceptance: a publish with no phone connected leaves the version
      `rolling_out`, never `active`.
- [ ] 4.4 Report extension `rolling_out` on package and `active` when the
      loaded extension polls the new version.
      Acceptance: an unverified reload leaves the version `rolling_out`.
- [ ] 4.5 Expose one read endpoint returning every surface's state.
      Acceptance: one call answers running, confirmed, rolling out, and failed
      for all three surfaces.

## 5. Confirmation And Complaints

- [ ] 5.1 Count qualifying interactions per active version, excluding health
      checks, CI probes and preview traffic.
      Acceptance: preview and health traffic move no counter.
- [ ] 5.2 Promote `active` to `confirmed` only on time, use and silence
      together.
      Acceptance: a version with 24 hours and silence but no use stays
      `active`.
- [ ] 5.3 Classify a turn as a complaint about the agent's own behaviour, mark
      the active version `suspect`, and record the turn id.
      Acceptance: frustration not aimed at the agent records nothing; a
      recorded complaint names the turn that caused it.
- [ ] 5.4 Mark a version `suspect` automatically on crash loop or error-rate
      spike.
      Acceptance: a container restarting repeatedly marks its version
      `suspect` within a minute.
- [ ] 5.5 Resolve rollback to the newest `confirmed` version, refusing when
      none exists.
      Acceptance: with no confirmed version, rollback refuses and states why
      instead of using the previous version.
- [ ] 5.6 Shorten the promotion claim lease from 24 hours to minutes in
      `scripts/vps/create-promotion-evidence.js`.
      Acceptance: a lease outlives a normal promotion and expires well inside
      the retry cadence.

## 6. Documentation

- [x] 6.1 Remove or correct `deploy_gateway()` at `scripts/deploy.sh:151-170`,
      which targets the decommissioned main machine.
      Acceptance: no document lists a gateway promotion command that cannot
      promote the gateway.
- [ ] 6.2 Update `DEPLOYMENT.md` and `AGENTS.md` with the plane, the two
      retention policies, and the confirmed-version model.
      Acceptance: the retention rules for artifacts and for backups are stated
      separately and cannot be confused.
