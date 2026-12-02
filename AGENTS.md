# Ack — Agentic Engineering Contract & Upstream Alignment Rules

This project (**Ack**) inherits [`egdels/makeacopy`](https://github.com/egdels/makeacopy) (Apache-2.0) as its core offline document scanning, edge-detection, and OCR engine.

**Prime Directive:** Keep Ack completely aligned with upstream MakeACopy in **language, modularity, architecture, and build tooling**, while isolating Ack code so upstream updates merge with near-zero conflicts.

---

## 1. Repository Territory Map

Ack preserves MakeACopy's **single-module Gradle structure (`:app`)** and separates Ack from upstream using a Gradle flavor sourceSet (`app/src/ack/`) rather than splitting `:app` or mixing Ack classes into `app/src/main/`.

| Zone | Paths | Ownership | Agent Rule |
| :--- | :--- | :--- | :--- |
| **Zone 1: Upstream Core** | `app/src/main/**`, `app/src/androidTest/**`, `app/src/test/**`, `external/ncnn/**`, `scripts/**`, `docs/**` (upstream docs), `help/**`, `third_party_licenses/**`, `HEADER`, `NOTICE`, `OPEN-SOURCE-LICENSES.md` | **Upstream (`egdels/makeacopy`)** | **Read-mostly.** Do NOT edit, reformat, or refactor unless introducing a minimal, documented extension seam. |
| **Zone 2: Shared Build Boundary** | `app/build.gradle` (Ack `productFlavors` + Spotless target block only), `gradle/libs.versions.toml` (Ack-only dependencies, if any) | **Shared Boundary** | Keep diffs minimal, localized, and clearly delimited with `// --- ACK EXTENSION ---` comments. |
| **Zone 3: Ack Application** | `app/src/ack/**` (Ack Java 21 code, XML layouts, navigation, resources, manifest overlay), `app/src/testAck/**`, `app/src/androidTestAck/**`, `.agents/**`, `AGENTS.md`, `GEMINI.md`, `docs/ARCHITECTURE.md`, `docs/UPSTREAM_TOUCHES.md` | **Ack-Owned** | Build all Ack features, screens, ViewModels, repositories, Hilt bindings, and tests here, mirroring MakeACopy's exact stack and package modularity. |

---

## 2. Structural & Language Parity Rules (Mandatory)

All new Ack code in `app/src/ack/` **must match upstream MakeACopy's exact language, patterns, and modularity**:

1. **Language: Pure Java 21 Only**
   - Upstream uses **Java 21** (`JavaVersion.VERSION_21`) with **Lombok** (`compileOnly` / `annotationProcessor`) and Java `annotationProcessor` for Hilt and Room.
   - **Do NOT introduce Kotlin, Jetpack Compose, `kapt`, or `ksp`** unless explicitly authorized by the project owner.
2. **UI & MVVM Pattern**
   - Follow MakeACopy's **Single-Activity (`MainActivity`) + Jetpack `Fragment` + XML Layouts + ViewBinding + Material 3 (`Theme.Material3.DayNight.NoActionBar` / `DynamicColors`)** pattern.
   - ViewModels extend `ViewModel` or `BaseViewModel` and expose state via **`LiveData` / `MutableLiveData`**.
   - Navigation uses **Jetpack Navigation XML** (`ack_navigation.xml` included/linked from a minimal seam).
3. **Mirrored Package Modularity**
   - Mirror MakeACopy's exact layered + feature-sliced package layout inside `app/src/ack/java/de/schliweb/makeacopy/ack/` (or the configured Ack namespace):
     - `di/` — Hilt `@Module`s (`@InstallIn(SingletonComponent.class)`)
     - `data/` — Ack's own Room `@Database` (`AckDatabase`), DAOs, and `*Repository` / `Default*Repository` classes (referencing upstream scans by `scanId` without altering `AppDatabase` or `ScanEntity`)
     - `jobs/` / `services/` — Background executors / Android services
     - `settings/` — Ack settings/preferences (`ack_prefs`, keeping MakeACopy prefs untouched)
     - `ui/<feature>/` — Feature-sliced Fragments (`@AndroidEntryPoint`), ViewModels, adapters, and helpers
     - `utils/` — Domain-grouped helpers
4. **Hilt & Room Conventions**
   - Inject repositories/services into `@AndroidEntryPoint` Fragments via `@Inject` fields or Hilt ViewModels, matching `ScansLibraryFragment` / `DatabaseModule` / `MLModule` / `OcrModule`.
   - Keep `AckDatabase` strictly separate from MakeACopy's `AppDatabase` so upstream Room migrations never conflict with Ack tables.

---

## 3. Zero-Conflict Rules (Mandatory)

1. **Never scatter Ack logic into upstream Java classes.**
   - Do not add Ack business logic inside `app/src/main/java/de/schliweb/makeacopy/**`.
   - Use `.agents/skills/extend-makeacopy/SKILL.md` to attach behavior via `app/src/ack/` overlays, Hilt DI bindings, or Navigation seams.
2. **Every upstream touch MUST be logged.**
   - If you cannot avoid modifying any file in **Zone 1** (for example, adding a tiny Java SPI interface + 1-line call site), record it immediately in `docs/UPSTREAM_TOUCHES.md`.
   - Never delete an entry from `docs/UPSTREAM_TOUCHES.md` unless the upstream change has been reverted or merged upstream.
3. **Never reformat upstream files.**
   - Only run formatting tools on files you created or legitimately modified.
4. **Use `app/src/ack/` overlays for branding & manifest tweaks.**
   - App name, launcher icons, theme overrides, `applicationId`, and Ack manifest declarations belong in `app/src/ack/`, never by overwriting `app/src/main/res/**` or `app/src/main/AndroidManifest.xml`.

---

## 4. Upstream Technical & Compliance Invariants

1. **Formatter & Static Analysis**
   - All Java files (both `app/src/main/` and `app/src/ack/`) MUST carry the Apache-2.0 `HEADER`, pass **Spotless** (`googleJavaFormat("1.17.0")`, no unused imports, trailing whitespace trimmed), and compile cleanly under **Error Prone** (`-Xlint:deprecation`, `-Xlint:unchecked`).
2. **Offline & Privacy Invariant (Default: Strict)**
   - Upstream MakeACopy is 100% offline: `app/src/main/AndroidManifest.xml` requests only `CAMERA` and `VIBRATE` and explicitly removes `ACCESS_NETWORK_STATE`.
   - **Do NOT add `INTERNET`, `ACCESS_NETWORK_STATE`, analytics, telemetry, or cloud SDKs** unless explicitly authorized in writing by the project owner (and even then, isolate strictly to `app/src/ack/AndroidManifest.xml`).
3. **Native NCNN & ML Model Integrity**
   - Never check prebuilt `.so` binaries or unverified model files into git (`external/ncnn` + `scripts/build_ncnn_android.sh`, NDK `28.0.13004108`, CMake `3.31.6`).
   - Never modify `app/src/main/assets/paddleocr/v5` or `app/src/main/assets/docquad` without updating `SHA256SUMS` (`verifyModelAssetSha256`).
4. **Release Purity & Licensing**
   - Never place test fixtures in `src/*/assets`; keep them in `androidTest/assets/` so `:app:verifyNoTestDataInApk` passes.
   - Preserve all upstream `Copyright Christian Kierdorf` Apache-2.0 headers, `NOTICE`, and `OPEN-SOURCE-LICENSES.md`.

---

## 5. Verification Commands

Once the Android project is initialized in this workspace, run from the repository root:

- Formatting & headers: `./gradlew spotlessCheck`
- Model asset hashes: `./gradlew :app:verifyModelAssetSha256`
- Unit tests: `./gradlew :app:testAckDebugUnitTest` (and `:app:testUpstreamDebugUnitTest` / `:app:testDebugUnitTest`)
- Debug APK build: `./gradlew :app:assembleAckDebug`
- Release leakage check (after release builds): `./gradlew :app:verifyNoTestDataInApk`
