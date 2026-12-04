# Upstream Touches Ledger

Every intentional modification to **Zone 1 (Upstream-Owned)** files (`app/src/main/**`, `app/src/test/**`, `app/src/androidTest/**`, `scripts/**`, `external/ncnn/**`) MUST be recorded in this file in the same commit.

**Rule:** If a file is NOT listed here, `upstream/main` is the source of truth during merges.

## Active Upstream Modifications

| File Path | Seam / Change Summary | Rationale | Upstream PR Candidate? | Added In |
| :--- | :--- | :--- | :--- | :--- |
| `app/src/main/java/de/schliweb/makeacopy/utils/export/ExportCompletionHook.java` | Added minimal SPI interface `ExportCompletionHook` | Allows `ack` flavor to attach exported PDF/image + OCR text to a pending delivery task without altering export business logic | Yes | BOS v1 |
| `app/src/main/java/de/schliweb/makeacopy/ui/export/ExportFragment.java` | Injected `@Inject ExportCompletionHook` and invoked `onExportCompleted(...)` inside `indexScanLibraryAsync(...)` | Single-line hook on PDF/JPEG export completion for Driver Document Upload flow | Yes | BOS v1 |
| `app/src/main/java/de/schliweb/makeacopy/utils/ocr/OcrCompletionHook.java` | Added minimal SPI interface `OcrCompletionHook` | Allows `ack` flavor to intercept OCR text/words for Warehouse form auto-fill without opening Export or saving a file | Yes | BOS v2 |
| `app/src/main/java/de/schliweb/makeacopy/ui/ocr/OCRFragment.java` | Injected `@Inject OcrCompletionHook` and checked `onOcrCompleted(...)` inside `navigateToExport()` | Intercepts OCR completion during Warehouse Scan Inv / Scan DC flow | Yes | BOS v2 |
| `app/src/test/java/de/schliweb/makeacopy/settings/SettingsCatalogTest.java` | Excluded `ack` sourceSet from upstream `SettingsCatalog` key scan | Keeps Ack's `ack_prefs` separate from upstream `SettingsCatalog` per `AGENTS.md` | No | BOS v1 |

## Shared Boundary Notes (Zone 2: `app/build.gradle`, `gradle/libs.versions.toml`)

Track minimal Ack wiring additions here (e.g., `ack` / `upstream` productFlavors, Spotless `src/ack/java` target, Ack-only dependencies):

| File Path | Section / Block | Rationale |
| :--- | :--- | :--- |
| `app/build.gradle` | `flavorDimensions += "distro"` + `productFlavors` (`upstream`, `ack` with `proguardFile 'src/ack/proguard-rules.pro'` and optional `BOS_SYNC_URL`/`BOS_APP_SECRET` `buildConfigField`s), flavored `merge.*(Debug\|Release)Assets` matcher, Spotless target including `src/ack/java` & `src/upstream/java` | Isolates all BOS / Ack code, ProGuard rules, Drive sync config placeholders, resources, and branding from `app/src/main/` |
| `app/src/upstream/java/de/schliweb/makeacopy/di/UpstreamExportHookModule.java` | Default no-op Hilt binding for `ExportCompletionHook` | Keeps `upstream` flavor identical in runtime behavior to `egdels/makeacopy` |
| `.github/workflows/build-ack.yml` | Scoped `ack` verification + APK workflow with optional `BOS_SYNC_URL` / `BOS_APP_SECRET` secrets | Automates Spotless, asset checksums, `testAckDebugUnitTest`, `testUpstreamDebugUnitTest`, Debug+Release APKs, and release asset purity check |
| `.github/workflows/build-release.yml` | Scoped `on:` triggers to `tags: ['v*']` and `workflow_dispatch` | Prevents flavorless upstream task failures on `main` pushes handled by `build-ack.yml` |
