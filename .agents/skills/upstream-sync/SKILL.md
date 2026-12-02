---
name: upstream-sync
description: >-
  Use this skill when bootstrapping the Ack repository from egdels/makeacopy or
  when fetching, merging, or rebasing upstream MakeACopy updates without losing
  Ack extensions or breaking NCNN/model integrity.
---

# Syncing Ack with Upstream MakeACopy

Follow this runbook to initialize from or stay aligned with `https://github.com/egdels/makeacopy`.

## Mode A: First-Time Bootstrap (Empty or Unlinked Repo)

If `app/` and `upstream` remote do not exist yet:

1. Verify git status and ensure existing Ack docs (`AGENTS.md`, `GEMINI.md`, `.agents/`, `docs/`) are preserved.
2. Add `upstream` and fetch upstream `main`:
   ```bash
   git init
   git remote add upstream https://github.com/egdels/makeacopy.git
   git fetch upstream
   ```
3. Create the base branch from `upstream/main` (or merge with `--allow-unrelated-histories` if Ack docs are already committed on `main`), keeping `AGENTS.md`, `GEMINI.md`, `.agents/`, `docs/ARCHITECTURE.md`, and `docs/UPSTREAM_TOUCHES.md` intact.
4. Initialize submodules for NCNN:
   ```bash
   git submodule update --init --recursive
   ```
5. Add the minimal `ack` product flavor block in `app/build.gradle` (delimited with `// --- ACK EXTENSION ---` and logged in `docs/UPSTREAM_TOUCHES.md`), extending Spotless to also check `src/ack/java/**/*.java`.

## Mode B: Ongoing Upstream Sync

1. **Check workspace cleanliness & ledger**
   - Ensure `git status` is clean.
   - Read [docs/UPSTREAM_TOUCHES.md](../../../docs/UPSTREAM_TOUCHES.md) so you know every intentional upstream modification that must survive the merge.
2. **Fetch and inspect upstream changes**
   ```bash
   git fetch upstream
   git log --oneline HEAD..upstream/main
   ```
   - Pay special attention to changes in `app/build.gradle`, `gradle/libs.versions.toml`, `app/src/main/AndroidManifest.xml`, `external/ncnn`, `scripts/build_ncnn_android.sh`, and `assets/*/SHA256SUMS`.
3. **Merge on a dedicated sync branch**
   ```bash
   git checkout -b chore/sync-upstream-$(date +%Y%m%d)
   git merge upstream/main
   ```
   - Resolve conflicts conservatively:
     - For **Zone 1** files not in `docs/UPSTREAM_TOUCHES.md`, prefer `upstream/main` (`--theirs`) unless Ack intentionally added a seam.
     - For **Zone 1** files listed in `docs/UPSTREAM_TOUCHES.md`, re-apply the minimal Ack seam cleanly on top of upstream's new code and update the ledger if line numbers/symbols changed.
     - Check whether `external/ncnn` commit pointer changed; if so, run `git submodule update --init --recursive`.
4. **Update licenses & attributions**
   - If upstream updated `NOTICE`, `OPEN-SOURCE-LICENSES.md`, or `third_party_licenses/`, keep upstream's attributions intact alongside any Ack additions.
5. **Verify the merged build**
   - If `external/ncnn` or `scripts/build_ncnn_android.sh` changed, rebuild NCNN native libraries (`scripts/build_ncnn_android.sh`) using NDK `28.0.13004108` and CMake `3.31.6`.
   - Run full Gradle checks:
     ```bash
     ./gradlew spotlessCheck :app:verifyModelAssetSha256 :app:testAckDebugUnitTest :app:assembleAckRelease :app:verifyNoTestDataInApk
     ```
   - Confirm every item in `docs/UPSTREAM_TOUCHES.md` still works and tests pass before merging the sync branch.
