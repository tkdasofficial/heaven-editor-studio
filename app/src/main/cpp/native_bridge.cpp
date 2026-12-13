#include "studio_renderer.h"

#include <android/native_window_jni.h>
#include <jni.h>
#include <cmath>
#include <cstdint>
#include <string>
#include <vector>

namespace {

heaven::StudioRenderer* fromHandle(jlong handle) {
    return reinterpret_cast<heaven::StudioRenderer*>(static_cast<uintptr_t>(handle));
}

std::string jstringToStdString(JNIEnv* env, jstring jstr) {
    if (!jstr) return {};
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return out;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeCreate(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    auto* renderer = new heaven::StudioRenderer();
    return static_cast<jlong>(reinterpret_cast<uintptr_t>(renderer));
}

JNIEXPORT void JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeDestroy(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* renderer = fromHandle(handle);
    if (!renderer) return;
    renderer->shutdown();
    delete renderer;
}

JNIEXPORT void JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeOnSurfaceAvailable(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jobject surface
) {
    auto* renderer = fromHandle(handle);
    if (!renderer || !surface) return;
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    if (window) {
        renderer->setSurface(window);
        ANativeWindow_release(window);
    }
}

JNIEXPORT void JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeOnSurfaceDestroyed(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* renderer = fromHandle(handle);
    if (renderer) renderer->clearSurface();
}

JNIEXPORT void JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeOnSurfaceResized(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jint width,
    jint height
) {
    auto* renderer = fromHandle(handle);
    if (renderer) renderer->onViewportResized(width, height);
}

JNIEXPORT void JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeSetPaused(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle,
    jboolean paused
) {
    auto* renderer = fromHandle(handle);
    if (renderer) renderer->setPaused(paused == JNI_TRUE);
}

JNIEXPORT jbooleanArray JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeFindMissingMeshes(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jobjectArray signatures,
    jint signatureCount
) {
    auto* renderer = fromHandle(handle);
    jsize arrLen = signatures ? env->GetArrayLength(signatures) : 0;
    jsize count = (signatureCount >= 0 && signatureCount < arrLen) ? signatureCount : arrLen;
    jbooleanArray result = env->NewBooleanArray(count);
    if (!renderer || count <= 0) return result;

    thread_local std::vector<std::string> sigVec;
    sigVec.clear();
    sigVec.reserve(static_cast<size_t>(count));
    for (jsize i = 0; i < count; ++i) {
        auto jstr = static_cast<jstring>(env->GetObjectArrayElement(signatures, i));
        sigVec.push_back(jstringToStdString(env, jstr));
        if (jstr) env->DeleteLocalRef(jstr);
    }

    std::vector<bool> missing = renderer->findMissingMeshes(sigVec);
    thread_local std::vector<jboolean> jbools;
    jbools.assign(static_cast<size_t>(count), JNI_FALSE);
    for (jsize i = 0; i < count; ++i) {
        jbools[static_cast<size_t>(i)] = missing[static_cast<size_t>(i)] ? JNI_TRUE : JNI_FALSE;
    }
    env->SetBooleanArrayRegion(result, 0, count, jbools.data());
    return result;
}

JNIEXPORT void JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeUploadMesh(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jstring signature,
    jfloatArray vertices,
    jfloatArray normals,
    jfloatArray vertexColors,
    jfloatArray uvs,
    jshortArray triIndices,
    jshortArray wireIndices
) {
    auto* renderer = fromHandle(handle);
    if (!renderer || !signature || !vertices || !normals) return;

    heaven::PendingMeshData data;
    data.signature = jstringToStdString(env, signature);

    jsize vLen = env->GetArrayLength(vertices);
    jsize vCount = vLen / 3;
    if (vCount <= 0) return;

    data.vertices.resize(static_cast<size_t>(vCount) * 3);
    env->GetFloatArrayRegion(vertices, 0, vCount * 3, data.vertices.data());

    jsize nLen = env->GetArrayLength(normals);
    data.normals.resize(static_cast<size_t>(vCount) * 3, 0.0f);
    if (nLen >= vCount * 3) {
        env->GetFloatArrayRegion(normals, 0, vCount * 3, data.normals.data());
    } else {
        for (jsize i = 0; i < vCount; ++i) {
            data.normals[static_cast<size_t>(i) * 3 + 1] = 1.0f;
        }
    }

    data.colors.resize(static_cast<size_t>(vCount) * 4, 0xFF);
    if (vertexColors) {
        jsize cLen = env->GetArrayLength(vertexColors);
        if (cLen >= vCount * 3) {
            thread_local std::vector<float> vcTmp;
            vcTmp.resize(static_cast<size_t>(vCount) * 3);
            env->GetFloatArrayRegion(vertexColors, 0, vCount * 3, vcTmp.data());
            for (jsize i = 0; i < vCount; ++i) {
                size_t s = static_cast<size_t>(i) * 3;
                size_t d = static_cast<size_t>(i) * 4;
                auto toByte = [](float f) -> uint8_t {
                    if (!std::isfinite(f)) return 255;
                    float clamped = f < 0.0f ? 0.0f : (f > 1.0f ? 1.0f : f);
                    return static_cast<uint8_t>(clamped * 255.0f + 0.5f);
                };
                data.colors[d] = toByte(vcTmp[s]);
                data.colors[d + 1] = toByte(vcTmp[s + 1]);
                data.colors[d + 2] = toByte(vcTmp[s + 2]);
                data.colors[d + 3] = 255;
            }
        }
    }

    data.uvs.resize(static_cast<size_t>(vCount) * 2, 0.0f);
    if (uvs) {
        jsize uvLen = env->GetArrayLength(uvs);
        if (uvLen >= vCount * 2) {
            env->GetFloatArrayRegion(uvs, 0, vCount * 2, data.uvs.data());
        }
    }

    if (triIndices) {
        jsize tLen = env->GetArrayLength(triIndices);
        if (tLen > 0) {
            data.triIndices.resize(static_cast<size_t>(tLen));
            env->GetShortArrayRegion(triIndices, 0, tLen, reinterpret_cast<jshort*>(data.triIndices.data()));
        }
    }

    if (wireIndices) {
        jsize wLen = env->GetArrayLength(wireIndices);
        if (wLen > 0) {
            data.wireIndices.resize(static_cast<size_t>(wLen));
            env->GetShortArrayRegion(wireIndices, 0, wLen, reinterpret_cast<jshort*>(data.wireIndices.data()));
        }
    }

    renderer->queueMeshUpload(std::move(data));
}

JNIEXPORT void JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeUploadTexture(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jint texKey,
    jint width,
    jint height,
    jintArray argbPixels,
    jint wrapMode,
    jint filterMode
) {
    auto* renderer = fromHandle(handle);
    if (!renderer || texKey <= 0 || width <= 0 || height <= 0 || !argbPixels) return;
    jsize totalPx = width * height;
    if (env->GetArrayLength(argbPixels) < totalPx) return;

    thread_local std::vector<jint> tmp;
    tmp.resize(static_cast<size_t>(totalPx));
    env->GetIntArrayRegion(argbPixels, 0, totalPx, tmp.data());

    heaven::PendingTextureData tex;
    tex.texKey = texKey;
    tex.width = width;
    tex.height = height;
    tex.wrapMode = wrapMode;
    tex.filterMode = filterMode;
    tex.rgbaPixels.resize(static_cast<size_t>(totalPx) * 4);
    for (jsize i = 0; i < totalPx; ++i) {
        uint32_t c = static_cast<uint32_t>(tmp[static_cast<size_t>(i)]);
        size_t o = static_cast<size_t>(i) * 4;
        tex.rgbaPixels[o + 0] = static_cast<uint8_t>((c >> 16) & 0xFFu);
        tex.rgbaPixels[o + 1] = static_cast<uint8_t>((c >> 8) & 0xFFu);
        tex.rgbaPixels[o + 2] = static_cast<uint8_t>(c & 0xFFu);
        tex.rgbaPixels[o + 3] = static_cast<uint8_t>((c >> 24) & 0xFFu);
    }
    renderer->queueTextureUpload(std::move(tex));
}

JNIEXPORT void JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeSubmitFrame(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jlong sequence,
    jint qualityTier,
    jint displayMode,
    jint materialPreviewChannel,
    jfloat resolutionScale,
    jfloat bgR,
    jfloat bgG,
    jfloat bgB,
    jfloatArray viewMatrix,
    jfloatArray projMatrix,
    jfloat eyeX,
    jfloat eyeY,
    jfloat eyeZ,
    jfloat targetRelX,
    jfloat targetRelY,
    jfloat targetRelZ,
    jdouble targetWorldX,
    jdouble targetWorldZ,
    jdouble originX,
    jdouble originY,
    jdouble originZ,
    jdouble camDistance,
    jfloat keyDirX,
    jfloat keyDirY,
    jfloat keyDirZ,
    jfloat ambientStrength,
    jboolean showGrid,
    jboolean showAxes,
    jboolean showGizmo,
    jfloat gizmoX,
    jfloat gizmoY,
    jfloat gizmoZ,
    jfloat gizmoScale,
    jint meshCacheLimit,
    jobjectArray batchMeshSigs,
    jint batchCountArg,
    jintArray batchIntParams,
    jint batchIntStride,
    jfloatArray batchFloatParams,
    jint batchFloatStride,
    jfloatArray instanceMatrices,
    jint instanceMatricesFloatCount
) {
    auto* renderer = fromHandle(handle);
    if (!renderer || !viewMatrix || !projMatrix) return;

    heaven::RenderFramePacket packet;
    packet.sequence = static_cast<uint64_t>(sequence);
    packet.qualityTier = qualityTier;
    packet.displayMode = displayMode;
    packet.materialPreviewChannel = materialPreviewChannel;
    packet.resolutionScale = resolutionScale;
    packet.bgR = bgR;
    packet.bgG = bgG;
    packet.bgB = bgB;

    env->GetFloatArrayRegion(viewMatrix, 0, 16, packet.viewMatrix);
    env->GetFloatArrayRegion(projMatrix, 0, 16, packet.projMatrix);

    packet.cameraEyeRel[0] = eyeX;
    packet.cameraEyeRel[1] = eyeY;
    packet.cameraEyeRel[2] = eyeZ;
    packet.cameraTargetRel[0] = targetRelX;
    packet.cameraTargetRel[1] = targetRelY;
    packet.cameraTargetRel[2] = targetRelZ;
    packet.cameraTargetWorldX = targetWorldX;
    packet.cameraTargetWorldZ = targetWorldZ;
    packet.originX = originX;
    packet.originY = originY;
    packet.originZ = originZ;
    packet.cameraDistance = camDistance;

    packet.keyLightDir[0] = keyDirX;
    packet.keyLightDir[1] = keyDirY;
    packet.keyLightDir[2] = keyDirZ;
    packet.ambientStrength = ambientStrength;

    packet.showGrid = (showGrid == JNI_TRUE);
    packet.showAxes = (showAxes == JNI_TRUE);
    packet.showGizmo = (showGizmo == JNI_TRUE);
    packet.gizmoPos[0] = gizmoX;
    packet.gizmoPos[1] = gizmoY;
    packet.gizmoPos[2] = gizmoZ;
    packet.gizmoScale = gizmoScale;
    packet.meshCacheLimit = meshCacheLimit;

    if (instanceMatrices && instanceMatricesFloatCount > 0) {
        packet.instanceMatrices.resize(static_cast<size_t>(instanceMatricesFloatCount));
        env->GetFloatArrayRegion(instanceMatrices, 0, instanceMatricesFloatCount, packet.instanceMatrices.data());
    }

    jsize sigArrLen = batchMeshSigs ? env->GetArrayLength(batchMeshSigs) : 0;
    jsize batchCount = (batchCountArg >= 0 && batchCountArg < sigArrLen) ? batchCountArg : sigArrLen;
    if (batchCount > 0 && batchIntParams && batchFloatParams && batchIntStride >= 3 && batchFloatStride >= 15) {
        thread_local std::vector<jint> intBuf;
        thread_local std::vector<jfloat> floatBuf;
        intBuf.resize(static_cast<size_t>(batchCount) * batchIntStride);
        floatBuf.resize(static_cast<size_t>(batchCount) * batchFloatStride);
        env->GetIntArrayRegion(batchIntParams, 0, batchCount * batchIntStride, intBuf.data());
        env->GetFloatArrayRegion(batchFloatParams, 0, batchCount * batchFloatStride, floatBuf.data());

        packet.batches.reserve(static_cast<size_t>(batchCount));
        for (jsize i = 0; i < batchCount; ++i) {
            auto jSig = static_cast<jstring>(env->GetObjectArrayElement(batchMeshSigs, i));
            std::string sig = jstringToStdString(env, jSig);
            if (jSig) env->DeleteLocalRef(jSig);

            size_t iBase = static_cast<size_t>(i) * batchIntStride;
            size_t fBase = static_cast<size_t>(i) * batchFloatStride;
            int32_t flags = intBuf[iBase + 2];

            heaven::RenderBatchCommand cmd;
            cmd.meshSignature = std::move(sig);
            cmd.instanceCount = intBuf[iBase];
            cmd.matrixFloatOffset = static_cast<uint32_t>(intBuf[iBase + 1]);
            if (batchIntStride >= 13) {
                cmd.triStartIndex = intBuf[iBase + 3];
                cmd.triDrawCount = intBuf[iBase + 4];
                cmd.alphaMode = intBuf[iBase + 5];
                cmd.albedoTexKey = intBuf[iBase + 6];
                cmd.normalTexKey = intBuf[iBase + 7];
                cmd.roughnessTexKey = intBuf[iBase + 8];
                cmd.metallicTexKey = intBuf[iBase + 9];
                cmd.aoTexKey = intBuf[iBase + 10];
                cmd.emissiveTexKey = intBuf[iBase + 11];
                cmd.opacityTexKey = intBuf[iBase + 12];
            }
            if (batchIntStride >= 18) {
                cmd.heightTexKey = intBuf[iBase + 13];
                cmd.displacementTexKey = intBuf[iBase + 14];
                cmd.specularTexKey = intBuf[iBase + 15];
                cmd.clearcoatTexKey = intBuf[iBase + 16];
                cmd.workflowMode = intBuf[iBase + 17];
            }

            cmd.baseColorR = floatBuf[fBase + 0];
            cmd.baseColorG = floatBuf[fBase + 1];
            cmd.baseColorB = floatBuf[fBase + 2];
            cmd.alpha = floatBuf[fBase + 3];
            cmd.metallic = floatBuf[fBase + 4];
            cmd.roughness = floatBuf[fBase + 5];
            cmd.emissionR = floatBuf[fBase + 6];
            cmd.emissionG = floatBuf[fBase + 7];
            cmd.emissionB = floatBuf[fBase + 8];
            cmd.useVertexColor = floatBuf[fBase + 9];
            cmd.wireR = floatBuf[fBase + 10];
            cmd.wireG = floatBuf[fBase + 11];
            cmd.wireB = floatBuf[fBase + 12];
            cmd.wireA = floatBuf[fBase + 13];
            if (batchFloatStride >= 27) {
                cmd.alphaCutoff = floatBuf[fBase + 14];
                cmd.normalScale = floatBuf[fBase + 15];
                cmd.aoStrength = floatBuf[fBase + 16];
                cmd.clearcoat = floatBuf[fBase + 17];
                cmd.clearcoatRoughness = floatBuf[fBase + 18];
                cmd.sheen = floatBuf[fBase + 19];
                cmd.ior = floatBuf[fBase + 20];
                cmd.transmission = floatBuf[fBase + 21];
                cmd.uvScaleU = floatBuf[fBase + 22];
                cmd.uvScaleV = floatBuf[fBase + 23];
                cmd.uvOffsetU = floatBuf[fBase + 24];
                cmd.uvOffsetV = floatBuf[fBase + 25];
                cmd.uvRotationRad = floatBuf[fBase + 26];
            }
            if (batchFloatStride >= 34) {
                cmd.specularFactor = floatBuf[fBase + 27];
                cmd.specularTintR = floatBuf[fBase + 28];
                cmd.specularTintG = floatBuf[fBase + 29];
                cmd.specularTintB = floatBuf[fBase + 30];
                cmd.glossiness = floatBuf[fBase + 31];
                cmd.heightScale = floatBuf[fBase + 32];
                cmd.displacementStrength = floatBuf[fBase + 33];
            }

            cmd.drawTriangles = (flags & (1 << 0)) != 0;
            cmd.isTransparent = (flags & (1 << 1)) != 0;
            cmd.doubleSided = (flags & (1 << 2)) != 0;
            cmd.castShadows = (flags & (1 << 3)) != 0;
            cmd.drawWire = (flags & (1 << 4)) != 0;
            cmd.drawPoints = (flags & (1 << 5)) != 0;
            cmd.drawNormals = (flags & (1 << 6)) != 0;

            packet.batches.push_back(std::move(cmd));
        }
    }

    renderer->submitFrame(std::move(packet));
}

JNIEXPORT void JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeSubmitCameraUpdate(
    JNIEnv* env,
    jobject /*thiz*/,
    jlong handle,
    jlong sequence,
    jfloatArray viewMatrix,
    jfloatArray projMatrix,
    jfloat eyeX,
    jfloat eyeY,
    jfloat eyeZ,
    jfloat targetRelX,
    jfloat targetRelY,
    jfloat targetRelZ,
    jdouble targetWorldX,
    jdouble targetWorldZ,
    jdouble camDistance,
    jfloat gizmoScale
) {
    auto* renderer = fromHandle(handle);
    if (!renderer || !viewMatrix || !projMatrix) return;

    heaven::CameraUpdatePacket cam;
    cam.sequence = static_cast<uint64_t>(sequence);
    env->GetFloatArrayRegion(viewMatrix, 0, 16, cam.viewMatrix);
    env->GetFloatArrayRegion(projMatrix, 0, 16, cam.projMatrix);
    cam.cameraEyeRel[0] = eyeX;
    cam.cameraEyeRel[1] = eyeY;
    cam.cameraEyeRel[2] = eyeZ;
    cam.cameraTargetRel[0] = targetRelX;
    cam.cameraTargetRel[1] = targetRelY;
    cam.cameraTargetRel[2] = targetRelZ;
    cam.cameraTargetWorldX = targetWorldX;
    cam.cameraTargetWorldZ = targetWorldZ;
    cam.cameraDistance = camDistance;
    cam.gizmoScale = gizmoScale;
    renderer->submitCameraUpdate(std::move(cam));
}

JNIEXPORT jboolean JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeHasPresentedFirstFrame(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* renderer = fromHandle(handle);
    return (renderer && renderer->hasPresentedFirstFrame()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeHasFatalError(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* renderer = fromHandle(handle);
    return (renderer && renderer->hasFatalError()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeGetContextResetGeneration(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* renderer = fromHandle(handle);
    return renderer ? static_cast<jlong>(renderer->contextResetGeneration()) : 0L;
}

JNIEXPORT jlong JNICALL
Java_com_heaven_editor_studio_android_engine3d_NativeRendererBridge_nativeGetLastFrameRenderUs(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    auto* renderer = fromHandle(handle);
    return renderer ? static_cast<jlong>(renderer->lastFrameRenderUs()) : 0L;
}

} // extern "C"
