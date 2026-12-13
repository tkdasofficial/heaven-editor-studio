#include "common/Status.hpp"
#include "common/StringUtils.hpp"
#include "config/AppIdentity.hpp"
#include "engine/EngineRegistry.hpp"
#include "project/ProjectCoreTypes.hpp"
#include "project/ProjectImporter.hpp"
#include "project/ProjectManager.hpp"
#include "project/ProjectValidator.hpp"

#include <jni.h>
#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace {

std::string toStdString(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* utf = env->GetStringUTFChars(value, nullptr);
    if (!utf) return {};
    std::string out(utf);
    env->ReleaseStringUTFChars(value, utf);
    return out;
}

jstring toJString(JNIEnv* env, std::string_view sv) {
    std::string tmp(sv);
    return env->NewStringUTF(tmp.c_str());
}

std::vector<std::string> toStringVector(JNIEnv* env, jobjectArray arr) {
    std::vector<std::string> out;
    if (!arr) return out;
    const jsize len = env->GetArrayLength(arr);
    out.reserve(static_cast<std::size_t>(len));
    for (jsize i = 0; i < len; ++i) {
        auto item = static_cast<jstring>(env->GetObjectArrayElement(arr, i));
        out.push_back(toStdString(env, item));
        if (item) env->DeleteLocalRef(item);
    }
    return out;
}

heaven::core::engine::EngineRegistry& sharedRegistry() {
    static heaven::core::engine::EngineRegistry registry;
    return registry;
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeGetOfficialName(
    JNIEnv* env,
    jobject /*thiz*/
) {
    return toJString(env, heaven::core::config::AppIdentity::kOfficialName);
}

JNIEXPORT jstring JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeGetLauncherName(
    JNIEnv* env,
    jobject /*thiz*/
) {
    return toJString(env, heaven::core::config::AppIdentity::kLauncherName);
}

JNIEXPORT jstring JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeGetPackageId(
    JNIEnv* env,
    jobject /*thiz*/
) {
    return toJString(env, heaven::core::config::AppIdentity::kPackageId);
}

JNIEXPORT jstring JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeGetCoreVersionSummary(
    JNIEnv* env,
    jobject /*thiz*/
) {
    return toJString(env, heaven::core::config::AppIdentity::buildSummaryLine());
}

JNIEXPORT jint JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeGetInitializedEngineCount(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    return static_cast<jint>(sharedRegistry().initializedEngineCount());
}

/**
 * Returns pipe-delimited status:
 *   "OK||" if valid,
 *   "INVALID|<message>|" if invalid name/spec,
 *   "CONFLICT|<message>|<suggestion>" if duplicate project name.
 */
JNIEXPORT jstring JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeValidateProjectName(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring rawName,
    jobjectArray existingNames
) {
    const std::string name = toStdString(env, rawName);
    const std::vector<std::string> names = toStringVector(env, existingNames);
    const auto status = heaven::core::project::ProjectValidator::validateProjectName(name, names);

    if (status.isOk()) {
        return toJString(env, "OK||");
    }
    if (status.code == heaven::core::common::StatusCode::Conflict) {
        return toJString(env, "CONFLICT|" + status.message + "|" + status.suggestion);
    }
    return toJString(env, "INVALID|" + status.message + "|");
}

JNIEXPORT jstring JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeProcessProjectCreationMetadata(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring rawName,
    jstring kindId,
    jint widthPx,
    jint heightPx,
    jint dpiOrFps,
    jstring orientationOrAspect,
    jstring backgroundMode,
    jstring colorMode,
    jobjectArray existingNames
) {
    heaven::core::project::ProjectCreateSpec spec;
    spec.name = toStdString(env, rawName);
    spec.kind = heaven::core::project::ProjectManager::parseProjectKind(toStdString(env, kindId));

    if (spec.kind == heaven::core::project::ProjectKind::VideoEditor ||
        spec.kind == heaven::core::project::ProjectKind::LegacyAnimation2D) {
        spec.videoConfig.widthPx = widthPx;
        spec.videoConfig.heightPx = heightPx;
        spec.videoConfig.frameRateFps = dpiOrFps;
        spec.videoConfig.aspectRatio = toStdString(env, orientationOrAspect);
    } else {
        spec.imageConfig.widthPx = widthPx;
        spec.imageConfig.heightPx = heightPx;
        spec.imageConfig.dpi = dpiOrFps;
        spec.imageConfig.orientation = toStdString(env, orientationOrAspect);
        spec.imageConfig.backgroundMode = toStdString(env, backgroundMode);
        spec.imageConfig.colorMode = toStdString(env, colorMode);
    }

    const std::vector<std::string> names = toStringVector(env, existingNames);
    const auto res = heaven::core::project::ProjectManager::processProjectCreation(spec, names);
    if (!res.isOk()) {
        return toJString(env, "ERROR|" + res.status.message + "|" + res.status.suggestion);
    }
    return toJString(env, "OK|" + res.value.summaryDims + "|" + res.value.metadataJson);
}

JNIEXPORT jboolean JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeIsSafeArchivePath(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring entryPath
) {
    const std::string path = toStdString(env, entryPath);
    return heaven::core::project::ProjectImporter::isSafeArchivePath(path) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeExtractExtension(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring fileName
) {
    return toJString(env, heaven::core::common::extractFileExtension(toStdString(env, fileName)));
}

JNIEXPORT jstring JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeDeriveSuggestedProjectName(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring fileName
) {
    return toJString(env, heaven::core::project::ProjectImporter::deriveSuggestedProjectName(toStdString(env, fileName)));
}

JNIEXPORT jboolean JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeValidateHStudioJson(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring jsonText
) {
    return heaven::core::project::ProjectImporter::validateHStudioJson(toStdString(env, jsonText)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_heaven_editor_studio_android_bridge_NativeCoreBridge_nativeInspectImportHeader(
    JNIEnv* env,
    jobject /*thiz*/,
    jstring fileName,
    jbyteArray headerBytes
) {
    const std::string name = toStdString(env, fileName);
    std::vector<std::uint8_t> buf;
    if (headerBytes) {
        const jsize len = env->GetArrayLength(headerBytes);
        if (len > 0) {
            buf.resize(static_cast<std::size_t>(len));
            env->GetByteArrayRegion(headerBytes, 0, len, reinterpret_cast<jbyte*>(buf.data()));
        }
    }
    const auto inspected = heaven::core::project::ProjectImporter::inspectBytes(name, buf);
    const std::string validFlag = (inspected.recognized && inspected.structurallyValid) ? "1" : "0";
    return toJString(
        env,
        validFlag + "|" + inspected.detectionSource + "|" + inspected.summary + "|" + inspected.errorMessage
    );
}

} // extern "C"
