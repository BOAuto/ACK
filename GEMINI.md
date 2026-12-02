# Antigravity Workspace Instructions (Ack)

Read and follow [AGENTS.md](./AGENTS.md) as the canonical engineering contract for this repository.

## Antigravity-Specific Workflow Rules

1. **Match MakeACopy's exact stack & modularity.**
   - Write all Ack code in **Java 21** (no Kotlin, no Jetpack Compose) inside `app/src/ack/`, following MakeACopy's single-module `:app` structure and layered/feature package layout (`di/`, `data/`, `jobs/`, `services/`, `settings/`, `ui/<feature>/`, `utils/`).
2. **Always check the zone before editing.**
   - Before modifying any file under `app/src/main/**`, `external/ncnn/**`, or `scripts/**`, verify whether the requirement can be implemented inside `app/src/ack/**` instead.
   - If an upstream edit is truly unavoidable, log it in `docs/UPSTREAM_TOUCHES.md` in the same task.
3. **Use the project skills for recurring workflows.**
   - Activate `extend-makeacopy` (`.agents/skills/extend-makeacopy/SKILL.md`) before designing or adding Ack features, screens, repositories, DI bindings, or branding overrides.
   - Activate `upstream-sync` (`.agents/skills/upstream-sync/SKILL.md`) before bootstrapping, fetching, merging, or rebasing changes from `egdels/makeacopy`.
4. **Plan before touching shared boundaries.**
   - Any change that adds a new upstream extension seam, modifies `app/build.gradle`, changes manifest permissions, or adds a dependency in `gradle/libs.versions.toml` requires a design/plan review before editing.
5. **Never guess upstream symbols.**
   - Verify actual class names, Hilt modules (`di/DatabaseModule.java`, `di/MLModule.java`, `di/OcrModule.java`), navigation IDs (`mobile_navigation.xml`), and feature flags (`BuildConfig.FEATURE_*`) in the workspace before referencing or wiring them.
