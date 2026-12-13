# HEAVEN EDITOR STUDIO — Development Rules

These rules govern every build, code modification, UI refinement, and release deliverable for **HEAVEN EDITOR STUDIO**.

---

## Rule 1 — Always Place the Latest Build in `outputs/release/`

1. **Mandatory Release Output Path:** Every release build produced after any feature, fix, or UI update **must** place the latest signed Release APK (`app-release.apk`) and `output-metadata.json` directly into `outputs/release/`.
2. **No Stale Release Artifacts:** Never leave an outdated `app-release.apk` in `outputs/release/` after modifying application source code, resources, manifests, native C++ files, or build configuration.
3. **Canonical Gradle Sync:** Build and sync release artifacts via Gradle (`./gradlew :app:copyReleaseApkToOutputs` or `./gradlew :app:assembleRelease`, which automatically triggers output synchronization to `outputs/release/`).
4. **Signature Verification:** Confirm every updated `outputs/release/app-release.apk` passes `apksigner verify` and uses the production release certificate (never `debug.keystore`).
5. **Optional Debug Output Mirror:** When producing standalone debug APKs for verification, sync them to `outputs/debug/` via `./gradlew :app:copyDebugApkToOutputs`.

---

## Rule 2 — Official Application Identity, Package Structure & Versioning

Maintain the permanent identity across `app/build.gradle.kts`, `AndroidManifest.xml`, `strings.xml`, `metadata.json`, `settings.gradle.kts`, `core/config/AppIdentity.hpp`, `core_jni_bridge.cpp`, and `SettingsScreen.kt`:

- **Permanent App Name:** `HEAVEN EDITOR STUDIO`
- **Device Launcher Label (`launcher_app_name`):** `HEAVEN ES`
- **Package Name & `applicationId`:** `com.heaven.editor.studio.android`
- **App Slug:** `heaven-editor-studio`
- **Publisher / Company:** `HEAVEN`
- **Owner / Author:** `Tushar Kanti Das`
- **Release Channel:** `Alpha`
- **Current Version:** Keep `versionName` (`1.000.2-alpha` or later sequential version) and `versionCode` (`10002` or strictly increasing integer) synchronized across all builds; never regress `versionCode`.
- **Single Package Hierarchy:** Keep all Kotlin/Java sources (`main`, `test`, `androidTest`) under `com/heaven/editor/studio/android/` and JNI symbols under `Java_com_heaven_editor_studio_android_*`. Never reintroduce mixed or legacy package namespaces.
- **Modular C++23 Core Separation:** Keep `/core/` and `/modules/` in standard C++23 completely free of Android SDK, JNI, and Kotlin dependencies; bridge via `/platform/android/bridge/` only.
- **Platform Metadata Sync:** Always keep `name` in `metadata.json` synchronized with `app_name` in `strings.xml`, and preserve `MAJOR_CAPABILITY_SERVER_SIDE_GEMINI_API` in `metadata.json`.

---

## Rule 3 — Release Keystore, Signing & Secrets Hygiene

1. **Never Overwrite Existing Production Keys:** Before generating or initializing a release keystore, check whether `my-upload-key.jks` (or `KEYSTORE_PATH`) already exists. Never replace or overwrite an existing release keystore.
2. **Keep Secrets Out of Source Control:** Never hardcode keystore passwords, key passwords, or API keys in Kotlin, C++, XML, `build.gradle.kts`, or tracked files. Provide release credentials solely via environment variables (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`) or untracked `.release-signing.env` (`chmod 600`), covered by `.gitignore`.
3. **Protect Template Signing Blocks:** Never modify or delete `debug.keystore`, `debug.keystore.base64`, `signingConfigs`, or `buildTypes.*.signingConfig` in `app/build.gradle.kts`.
4. **No `local.properties`:** Never create, commit, or depend on a `local.properties` file inside the cloud/container build environment.
5. **Keystore Backup & Recovery Procedure:**
   - Immediately back up `my-upload-key.jks` and `.release-signing.env` to at least two encrypted offline vaults / hardware password managers outside the repository (losing this key prevents direct APK updates for the same installed app ID outside Play App Signing).
   - Verify backup integrity regularly using `keytool -list -v -keystore my-upload-key.jks` and confirm the certificate SHA-256 matches the production upload fingerprint.
   - When restoring on a clean build machine or CI runner: copy `my-upload-key.jks` to the workspace root (or set `KEYSTORE_PATH`), provide `STORE_PASSWORD` and `KEY_PASSWORD` via encrypted CI/studio secrets (never in source control), and verify `outputs/release/app-release.apk` with `apksigner verify --print-certs`.
   - Note: A local Release Keystore signs your direct APK / Play upload bundle, **not** Google Play's Play App Signing distribution key. For Play distribution, enroll in Google Play App Signing and upload with the upload key (`heaven_design_studio` / `upload`), or follow Google Play Console's upload-key reset flow if compromised.

---

## Rule 4 — Build Configuration, NDK/C++ & Dependency Discipline

1. **Kotlin & Jetpack Compose Exclusively:** Write all Android app features and UI in Kotlin and Jetpack Compose (avoid XML views except required manifest/splash/launcher/system resources).
2. **Gradle DSL & Version Catalog Stability:** Use `gradle/libs.versions.toml` and dot-notation (`libs.*`) in `.gradle.kts`. Do not alter `compileSdk`, `targetSdk`, `minSdk`, AGP, Kotlin plugin versions, or product flavors unless explicitly required.
3. **NDK / OpenGL ES 3.0 Integrity:** Any changes interacting with `app/src/main/cpp/*` must compile cleanly across all 4 configured ABIs (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) with zero JNI signature mismatches.
4. **APK Size Hygiene:** Keep unused dependencies commented out in `app/build.gradle.kts`; only enable libraries actively used in production code.
5. **No Clean Churn:** Avoid `./gradlew clean` unless explicitly investigating a corrupted incremental cache.

---

## Rule 5 — Architecture, State Management & Performance

1. **MVVM & Unidirectional State:** Manage screen and workspace state through `ViewModel`, `StateFlow` / `MutableStateFlow`, and `collectAsStateWithLifecycle()`.
2. **Thread-Safe Coroutines & Caching:** Keep heavy 2D/3D geometry, file I/O, shader graph compilation, and rendering work off the main UI thread using structured Coroutines (`Dispatchers.Default` / `Dispatchers.IO`).
3. **Strict Recomposition Isolation:** Read rapidly mutating animation/camera/drag flows in leaf DrawScopes or narrow composables; prefer `remember` and `derivedStateOf` to prevent full-workspace recompositions.
4. **Offline-First Durability:** Keep local project storage reliable in Room (`HeavenStudioDatabase`) + JSON codecs (`ProjectJsonCodec`, `AnimationJsonCodec`) and preferences in DataStore (`SettingsRepository`).
5. **Modular Files:** Keep source files cleanly scoped (ideally under ~500 lines for new modules) and group domain engines, I/O codecs, ViewModels, and UI panels separately.

---

## Rule 6 — UI/UX Consistency, Theme & Ergonomics

1. **3D Workspace as Visual Standard:** Use `Workspace3DContent.kt`, `Workspace3DPanels.kt`, and `StudioCommonComponents.kt` as the canonical design reference across all workspace surfaces.
2. **Centralized Studio Tokens:** Always style screens, panels, borders, buttons, sliders, and typography using `LocalStudioColors.current`, `MaterialTheme.typography`, `StudioMonoTextStyle`, and `Theme.kt` tokens—never hardcode raw colors or `FontFamily.Monospace`. Both Light and Dark themes must maintain crisp text/icon contrast.
3. **Full-Screen Landscape Immersive Flow:** Enforce `enableEdgeToEdge()`, proper `WindowInsets` (`displayCutout`, `navigationBars`, `ime`), and persistent immersive system bar behavior across workspace transitions so navigation bars do not unexpectedly pop up on control taps.
4. **Clean, Uncluttered Layouts:** Eliminate duplicate titles, overflowing header labels, truncated panel tabs, oversized sliders, and overlapping HUD/floating bars. Use single concise `StudioOnOffToggle` switches rather than duplicate Enter/Exit buttons.
5. **Accessibility & UI Testability:**
   - Minimum `48.dp` interactive touch targets (`minimumInteractiveComponentSize` / standard icon buttons; compact circular `40.dp` only where aligned in dense toolbars).
   - Non-null `contentDescription` on every interactive `IconButton` / meaningful `Image`.
   - Unique `snake_case` `Modifier.testTag(...)` on all primary interactive elements and preserved across UI refactors.
   - User-facing strings centralized in `res/values/strings.xml`.
   - Custom adaptive launcher icon (`ic_hds_launcher_fg`) and custom splash screen (`heaven.png` + `HEAVEN` lockup)—never ship default placeholder launcher assets.

---

## Rule 7 — Verification, Testing & Honest Reporting

1. **Zero Broken Compiles:** Run compilation verification (`compile_applet`) after completing code changes.
2. **Mandatory Offline Unit & Robolectric Regression Pass:** Run the full test suite (`./gradlew :app:testDebugUnitTest --no-configuration-cache -Drobolectric.offline=true ...`) after functional or UI changes and verify 0 failures across all unit, Room, engine, UI, and screenshot tests.
3. **Visual Landscape Inspection:** Inspect generated landscape screenshots (`outputs/screenshots/`) whenever changing Home, 2D Workspace, 3D Workspace, or Settings UI to verify alignment, contrast, zero overlap, and zero text clipping.
4. **Honesty & Anti-Mock Policy:**
   - Never fabricate test results, benchmarks, or runtime capabilities.
   - Never substitute requested tools, codecs, or exporters with fake stubs or dummy data; unsupported external formats must fail/inspect honestly.
   - Clearly distinguish CPU/Robolectric-verified behavior from physical-GPU shader execution not run in headless environments.
   - Keep `features.md` strictly synchronized with verified code and executed test results.

---

## Rule 8 — Permissions, Privacy & Google Play Compliance

1. **Least-Privilege Permissions:** Request only permissions strictly required by implemented features. Never request `READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, or `READ_MEDIA_VIDEO` for user file/media picking; use Android Photo Picker (`PickVisualMedia`) / Storage Access Framework (`OpenDocument` / `CreateDocument`).
2. **No Dynamic Code Loading:** Never download or execute external `.dex`, `.jar`, or `.so` binaries at runtime.
3. **Policy-Clean Metadata:** Keep launcher/app titles concise (<= 30 characters), free of promotional buzzwords, emojis, or misleading claims.
