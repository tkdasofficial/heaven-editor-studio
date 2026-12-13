# HEAVEN EDITOR STUDIO — Android UI & Modular Platform Boundary

## Directory Responsibilities

- `/core/` — Shared C++23 application core (`AppIdentity`, `EngineRegistry`, `ProjectValidator`, `ProjectManager`, `ProjectImporter`, `StringUtils`). Zero Android SDK, NDK, JNI, or Kotlin dependencies.
- `/modules/` — Pure C++23 interfaces for future editing engines (`modules/image/IImageEngine.hpp`, `modules/video/IVideoEngine.hpp`).
- `/shaders/` — Cross-platform GLSL shader utilities (`shaders/studio_common.glsl`).
- `/platform/android/bridge/` — JNI communication layer (`core_jni_bridge.cpp`) connecting `heaven_core` to Kotlin (`com.heaven.editor.studio.android.bridge.NativeCoreBridge`).
- `/platform/android/native/` — Android-specific native adapters (`AndroidNativeAdapter.hpp`).
- `/app/src/main/java/com/heaven/editor/studio/android/ui/` — Canonical Android Jetpack Compose UI layer (kept inside the Gradle `:app` source set so AGP, Compose Compiler, KSP/Room, and `outputs/` artifacts stay standard without duplicating source files).
- Future platform directories (`/platform/windows/`, `/platform/macos/`, `/platform/ios/`) remain strictly independent of Android implementation and link directly against `/core/` and `/modules/`.
