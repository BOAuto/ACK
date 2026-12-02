---
name: extend-makeacopy
description: >-
  Use this skill whenever designing or implementing Ack features, screens,
  repositories, Hilt bindings, or branding on top of upstream MakeACopy in Java 21
  without causing needless merge conflicts in app/src/main.
---

# Extending MakeACopy Without Upstream Conflicts

Follow this procedure whenever building Ack functionality around `egdels/makeacopy`.

## Core Principle

Keep MakeACopy's **single-module `:app` Gradle layout** and **pure Java 21 + ViewBinding + Hilt + Room + Navigation XML + Material 3** stack, while isolating Ack files inside `app/src/ack/`. Treat `app/src/main/**` as upstream-owned.

## Step 1: Mirror MakeACopy's Package Modularity in `app/src/ack/`

Place new Ack Java classes under `app/src/ack/java/de/schliweb/makeacopy/ack/` using the exact same package structure as upstream:

- `di/` — Hilt `@Module`s (`@InstallIn(SingletonComponent.class)`), e.g., `AckDatabaseModule.java`
- `data/` — Separate Room `@Database` (`AckDatabase`), entities, DAOs, and `*Repository` / `Default*Repository` (reference MakeACopy scans by `scanId` string/UUID; do not alter `AppDatabase` or `ScanEntity`)
- `jobs/` / `services/` — Background executors / services
- `settings/` — Ack preferences (`ack_prefs`)
- `ui/<feature>/` — `@AndroidEntryPoint` `Fragment`s, XML layouts (`fragment_*.xml`), ViewBinding, `ViewModel` / `BaseViewModel` with `LiveData`, adapters
- `utils/` — Domain helpers

## Step 2: Choose the Least-Invasive Extension Seam

1. **Branding, App ID, Strings, Icons, Theme**
   - Override in `app/src/ack/res/**` and `app/src/ack/AndroidManifest.xml` via the `ack` Gradle product flavor rather than editing `app/src/main/res/**` or `app/src/main/AndroidManifest.xml`.
2. **Consuming Upstream Repositories, ML, or OCR**
   - Inject upstream Hilt singletons/providers directly in `app/src/ack/` (`ScansRepository`, `CollectionsRepository`, `DocQuadRunner`, `OCRHelper` from `de.schliweb.makeacopy.di.*`).
   - Do not duplicate Room DAOs or OCR/ML engines.
3. **Post-Scan / Post-OCR / Post-Export Hooks**
   - If MakeACopy does not expose a hook after `OCRFragment`, `ExportFragment`, or `CollectionsRepository` writes:
     - Define a tiny Java 21 callback/SPI interface in `de.schliweb.makeacopy` with a default no-op binding in `app/src/main/` (via `@BindsOptionalOf` or an `upstream` flavor binding) so upstream builds/tests stay green.
     - Provide Ack's real implementation and Hilt `@Module` in `app/src/ack/`.
     - Log the interface + 1-line call site in [docs/UPSTREAM_TOUCHES.md](../../../docs/UPSTREAM_TOUCHES.md).
4. **New UI Destinations & Navigation**
   - Upstream uses `MainActivity` + `app/src/main/res/navigation/mobile_navigation.xml`.
   - Define Ack destinations in `app/src/ack/res/navigation/ack_navigation.xml` and attach via `<include app:graph="@navigation/ack_navigation"/>` or an Ack navigation overlay rather than rewriting upstream fragments.

## Step 3: Enforce Language, Formatting & Privacy Rules

- **Pure Java 21 only**: No Kotlin, no Jetpack Compose, no `kapt`/`ksp`. Use Lombok and Java `annotationProcessor` consistently with `app/build.gradle`.
- **Spotless & Error Prone**: Every `.java` file must carry the Apache-2.0 `HEADER`, pass `googleJavaFormat("1.17.0")`, and compile cleanly under Error Prone (`-Xlint:deprecation`, `-Xlint:unchecked`).
- **Privacy check**: Do not add `INTERNET` or `ACCESS_NETWORK_STATE` unless explicitly authorized in writing.

## Step 4: Record & Verify

1. If any file in `app/src/main/**` was touched, record it in [docs/UPSTREAM_TOUCHES.md](../../../docs/UPSTREAM_TOUCHES.md).
2. Run verification:
   ```bash
   ./gradlew spotlessCheck :app:verifyModelAssetSha256 :app:testAckDebugUnitTest :app:assembleAckDebug
   ```
