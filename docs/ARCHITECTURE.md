# Ack Architecture & Upstream Alignment Blueprint

This document defines how **Ack** inherits [`egdels/makeacopy`](https://github.com/egdels/makeacopy) while matching MakeACopy's exact **language (Java 21)**, **modularity (single `:app` Gradle module + layered/feature packages)**, **DI/UI stack**, and **compliance gates**.

---

## 1. How MakeACopy Is Structured (Baseline We Adhere To)

1. **Single-Module Gradle Build (`:app`)**:
   - `settings.gradle` includes only `:app` (`com.android.application`, `compileSdk = 36`, `minSdk = 29`, `targetSdk = 36`, `JavaVersion.VERSION_21`).
   - Built with AGP `8.12.0`, NDK `28.0.13004108`, Hilt `2.56.2` (Java `annotationProcessor`), Room `2.8.4` (Java `annotationProcessor`), Lombok `1.18.46`, CameraX `1.6.1`, Material 3, Navigation `2.9.8`, ViewBinding, Spotless (`googleJavaFormat("1.17.0")`), and Error Prone.
   - **No Kotlin, no Jetpack Compose, no `kapt`/`ksp`.**
2. **Package-by-Layer + Feature-Sliced Modularity** (`de.schliweb.makeacopy`):
   - `di/` — `DatabaseModule`, `MLModule`, `OcrModule` (`@InstallIn(SingletonComponent.class)`)
   - `data/` — `DocumentSession`, `DocumentSessionRepository`, `CompletedScansRegistry`, `data/library/` (Room `AppDatabase`, DAOs, `ScansRepository`, `CollectionsRepository`)
   - `ml/` — `corners/`, `docquad/`
   - `framing/`, `jobs/`, `services/`, `settings/`
   - `ui/` — `camera/`, `crop/`, `ocr/`, `export/`, `library/`, `options/`, `views/`, `BaseViewModel`, `DocumentActivity`
   - `utils/` — `docs/`, `export/`, `geom/`, `image/`, `infra/`, `ocr/`, `ui/`
3. **UI & Navigation**:
   - Single-Activity (`MainActivity`) hosting `NavHostFragment` with `mobile_navigation.xml`.
   - XML layouts (`fragment_*.xml`), Material 3 (`Theme.MakeACopy`, `DynamicColors`), `ViewModel`/`BaseViewModel` with `LiveData`.

---

## 2. Ack Structural Layout (Flavor SourceSet Isolation)

Instead of breaking MakeACopy's single-module Gradle build into multi-module Gradle (which would force extracting `:core` out of `:app` and create constant merge conflicts with `upstream/main`), Ack keeps `:app` as a single Gradle module and isolates Ack in the **`ack` product flavor sourceSet (`app/src/ack/`)**:

```text
Ack/
├── AGENTS.md                                  # Cross-agent contract
├── GEMINI.md                                  # Antigravity workspace entry rule
├── .agents/skills/                            # extend-makeacopy & upstream-sync runbooks
├── docs/
│   ├── ARCHITECTURE.md                        # This blueprint (plus Ack feature design)
│   └── UPSTREAM_TOUCHES.md                    # Audit ledger for any Zone 1 / Zone 2 diffs
├── app/
│   ├── build.gradle                           # [Zone 2] Adds minimal `ack` / `upstream` productFlavor block
│   ├── src/
│   │   ├── main/                              # [Zone 1] Upstream MakeACopy (untouched by default)
│   │   ├── upstream/                          # [Zone 2] Default no-op bindings if a seam requires flavor binding
│   │   └── ack/                               # [Zone 3] ALL Ack code, resources & manifest overlay
│   │       ├── AndroidManifest.xml            # Ack manifest overrides/additions
│   │       ├── res/
│   │       │   ├── layout/                    # Ack XML layouts (ViewBinding)
│   │       │   ├── navigation/ack_navigation.xml
│   │       │   └── values/                    # Ack app_name, themes, strings
│   │       └── java/de/schliweb/makeacopy/ack/
│   │           ├── di/                        # AckDatabaseModule, AckFeatureModule
│   │           ├── data/                      # AckDatabase (separate from AppDatabase!), DAOs, Repositories
│   │           ├── jobs/                      # Background workers/executors
│   │           ├── services/                  # Ack services
│   │           ├── settings/                  # Ack preferences (ack_prefs)
│   │           ├── ui/<feature>/              # @AndroidEntryPoint Fragments + ViewModels (LiveData)
│   │           └── utils/                     # Ack domain helpers
├── external/ncnn/                             # [Zone 1] NCNN submodule built from source
└── scripts/                                   # [Zone 1] build_ncnn_android.sh
```

---

## 3. Why `app/src/ack/` Flavor Isolation > Multi-Module `:ack` Here

1. **Direct Access to Upstream Hilt/Room/Utils Without Refactoring `:app`**:
   - In Gradle, if `:app` depended on a separate `:ack` library module, `:ack` could **not** import `ScansRepository`, `CollectionsRepository`, `OCRHelper`, `DocQuadRunner`, or `UIUtils` from `:app` without splitting `:app` into `:core` + `:app`.
   - With `app/src/ack/` inside `:app`, Ack Java 21 classes can directly `@Inject` upstream repositories/services while **100% of Ack files stay physically outside `app/src/main/`**.
2. **Zero Room Migration Conflicts**:
   - Ack defines its own `AckDatabase` (`@Database`) in `app/src/ack/.../data/` and links to MakeACopy scans via `scanId` string/UUID—never modifying MakeACopy's `AppDatabase.java` or `ScanEntity.java`.
3. **Zero SharedPreferences Collisions**:
   - Ack stores its own settings in dedicated `ack_prefs` rather than editing MakeACopy's preference keys.
4. **Identical Tooling**:
   - Extending Spotless in `app/build.gradle` to `target("src/main/java/de/schliweb/**/*.java", "src/ack/java/de/schliweb/**/*.java")` ensures Ack code passes the exact same `googleJavaFormat("1.17.0")`, Apache-2.0 `HEADER`, and Error Prone checks.

---

## 4. Upstream Attribution & License Compliance

MakeACopy is licensed under the **Apache License, Version 2.0** (`Copyright 2025/2026 Christian Kierdorf`).
- Keep `LICENSE`, `HEADER`, `NOTICE`, `third_party_licenses/`, and `OPEN-SOURCE-LICENSES.md` intact.
- Document any Ack additions clearly without removing upstream copyright or attribution notices.
