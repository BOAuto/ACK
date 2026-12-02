# Upstream Touches Ledger

Every intentional modification to **Zone 1 (Upstream-Owned)** files (`app/src/main/**`, `app/src/test/**`, `app/src/androidTest/**`, `scripts/**`, `external/ncnn/**`) MUST be recorded in this file in the same commit.

**Rule:** If a file is NOT listed here, `upstream/main` is the source of truth during merges.

## Active Upstream Modifications

| File Path | Seam / Change Summary | Rationale | Upstream PR Candidate? | Added In |
| :--- | :--- | :--- | :--- | :--- |
| *(none yet)* | — | — | — | — |

## Shared Boundary Notes (Zone 2: `app/build.gradle`, `gradle/libs.versions.toml`)

Track minimal Ack wiring additions here (e.g., `ack` / `upstream` productFlavors, Spotless `src/ack/java` target, Ack-only dependencies):

| File Path | Section / Block | Rationale |
| :--- | :--- | :--- |
| *(none yet)* | — | — |
