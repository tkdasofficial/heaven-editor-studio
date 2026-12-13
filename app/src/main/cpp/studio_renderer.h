#pragma once

#include "gl_context.h"
#include "math_types.h"
#include "mesh_gpu_cache.h"
#include "shader_program.h"

#include <GLES3/gl3.h>
#include <android/native_window.h>
#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <unordered_set>
#include <vector>

namespace heaven {

struct PendingTextureData {
    int32_t texKey = 0;
    int32_t width = 0;
    int32_t height = 0;
    int32_t wrapMode = 0;   // 0=REPEAT, 1=CLAMP_TO_EDGE, 2=MIRRORED_REPEAT
    int32_t filterMode = 1; // 0=NEAREST, 1=LINEAR, 2=TRILINEAR
    std::vector<uint8_t> rgbaPixels;
};

struct RenderBatchCommand {
    std::string meshSignature;
    int32_t instanceCount = 0;
    uint32_t matrixFloatOffset = 0; // offset into frame.instanceMatrices (16 floats per instance)
    int32_t triStartIndex = 0;
    int32_t triDrawCount = -1; // -1 = full mesh index count

    float baseColorR = 0.76f;
    float baseColorG = 0.78f;
    float baseColorB = 0.80f;
    float alpha = 1.0f;
    float metallic = 0.08f;
    float roughness = 0.48f;
    float emissionR = 0.0f;
    float emissionG = 0.0f;
    float emissionB = 0.0f;
    float useVertexColor = 1.0f;

    int32_t alphaMode = 0; // 0=OPAQUE, 1=MASK, 2=BLEND
    float alphaCutoff = 0.5f;
    float normalScale = 1.0f;
    float aoStrength = 1.0f;
    float clearcoat = 0.0f;
    float clearcoatRoughness = 0.1f;
    float sheen = 0.0f;
    float ior = 1.5f;
    float transmission = 0.0f;
    float uvScaleU = 1.0f;
    float uvScaleV = 1.0f;
    float uvOffsetU = 0.0f;
    float uvOffsetV = 0.0f;
    float uvRotationRad = 0.0f;

    int32_t workflowMode = 0; // 0=METALLIC_ROUGHNESS, 1=SPECULAR_GLOSSINESS
    float specularFactor = 0.5f;
    float specularTintR = 1.0f;
    float specularTintG = 1.0f;
    float specularTintB = 1.0f;
    float glossiness = 0.45f;
    float heightScale = 0.05f;
    float displacementStrength = 0.0f;

    int32_t albedoTexKey = 0;
    int32_t normalTexKey = 0;
    int32_t roughnessTexKey = 0;
    int32_t metallicTexKey = 0;
    int32_t aoTexKey = 0;
    int32_t emissiveTexKey = 0;
    int32_t opacityTexKey = 0;
    int32_t heightTexKey = 0;
    int32_t displacementTexKey = 0;
    int32_t specularTexKey = 0;
    int32_t clearcoatTexKey = 0;

    bool drawTriangles = true;
    bool isTransparent = false;
    bool doubleSided = false;
    bool castShadows = true;

    bool drawWire = false;
    float wireR = 1.0f;
    float wireG = 1.0f;
    float wireB = 1.0f;
    float wireA = 0.94f;

    bool drawPoints = false;
    bool drawNormals = false;
};

struct RenderFramePacket {
    uint64_t sequence = 0;
    int32_t qualityTier = 1; // 0 = LOW_BATTERY, 1 = BALANCED, 2 = HIGH
    int32_t displayMode = 1; // 0 = WIREFRAME, 1 = SOLID, 2 = MATERIAL, 3 = RENDERED, 4 = X_RAY
    int32_t materialPreviewChannel = 0; // 0=Combined, 1=BaseColor, 2=Normal, 3=Rough, 4=Metal, 5=AO, 6=Emissive, 7=Alpha, 8=UV
    float resolutionScale = 1.0f;

    float bgR = 0.188f;
    float bgG = 0.188f;
    float bgB = 0.188f;

    float viewMatrix[16]{};
    float projMatrix[16]{};
    float cameraEyeRel[3]{0.0f, 3.0f, 6.0f};
    float cameraTargetRel[3]{0.0f, 0.0f, 0.0f};
    double cameraTargetWorldX = 0.0;
    double cameraTargetWorldZ = 0.0;
    double originX = 0.0;
    double originY = 0.0;
    double originZ = 0.0;
    double cameraDistance = 7.5;

    float keyLightDir[3]{-0.46f, -0.78f, -0.42f};
    float ambientStrength = 0.45f;

    bool showGrid = true;
    bool showAxes = true;
    bool showGizmo = false;
    float gizmoPos[3]{0.0f, 0.0f, 0.0f};
    float gizmoScale = 1.0f;

    int32_t meshCacheLimit = 64;

    std::vector<RenderBatchCommand> batches;
    std::vector<float> instanceMatrices;
};

struct CameraUpdatePacket {
    uint64_t sequence = 0;
    float viewMatrix[16]{};
    float projMatrix[16]{};
    float cameraEyeRel[3]{0.0f, 3.0f, 6.0f};
    float cameraTargetRel[3]{0.0f, 0.0f, 0.0f};
    double cameraTargetWorldX = 0.0;
    double cameraTargetWorldZ = 0.0;
    double cameraDistance = 7.5;
    float gizmoScale = 1.0f;
};

class StudioRenderer {
public:
    StudioRenderer();
    ~StudioRenderer();

    StudioRenderer(const StudioRenderer&) = delete;
    StudioRenderer& operator=(const StudioRenderer&) = delete;

    void setSurface(ANativeWindow* window);
    void clearSurface();
    void onViewportResized(int width, int height);
    void setPaused(bool paused);

    std::vector<bool> findMissingMeshes(const std::vector<std::string>& signatures);
    void queueMeshUpload(PendingMeshData&& mesh);
    void queueTextureUpload(PendingTextureData&& texture);
    void submitFrame(RenderFramePacket&& packet);
    void submitCameraUpdate(CameraUpdatePacket&& cam);

    void shutdown();

    bool hasPresentedFirstFrame() const { return firstFramePresented_.load(std::memory_order_acquire); }
    bool hasFatalError() const { return fatalError_.load(std::memory_order_acquire); }
    uint64_t contextResetGeneration() const { return contextResetGeneration_.load(std::memory_order_acquire); }
    int64_t lastFrameRenderUs() const { return lastFrameRenderUs_.load(std::memory_order_acquire); }

private:
    void renderLoop();
    bool ensureGlResources();
    void destroyGlResources();
    void invalidateGlResourcesAfterContextLoss();
    void ensureFramebuffers(int width, int height, float resScale, int qualityTier);
    void destroyFramebuffers();
    void ensureShadowMap(int size);
    void destroyShadowMap();

    void processPendingMeshes(size_t maxUploadsPerFrame, int cacheLimit);
    void processPendingTextures(size_t maxUploadsPerFrame);
    void bindBatchPbrUniforms(const RenderBatchCommand& batch, int32_t doubleSidedOverride);
    void renderFrameInternal(const RenderFramePacket& frame);
    void updateGridGeometry(const RenderFramePacket& frame);
    void updateAxesGeometry(const RenderFramePacket& frame);

    void uploadInstanceMatrices(const float* data, int32_t instanceCount);

    // Synchronization
    std::mutex mutex_;
    std::condition_variable cv_;
    std::condition_variable surfaceSyncCv_;
    std::thread thread_;

    bool running_ = false;
    bool paused_ = false;
    bool surfaceChanged_ = false;
    bool surfaceClearRequested_ = false;
    ANativeWindow* pendingWindow_ = nullptr;
    ANativeWindow* activeWindow_ = nullptr;
    int pendingWidth_ = 1;
    int pendingHeight_ = 1;

    bool framePending_ = false;
    RenderFramePacket latestFrame_;
    bool hasLatestFrame_ = false;
    CameraUpdatePacket latestCamUpdate_;
    bool hasLatestCamUpdate_ = false;
    RenderFramePacket activeFrame_;
    bool hasActiveFrame_ = false;

    std::deque<PendingMeshData> pendingMeshes_;
    std::unordered_set<std::string> knownMeshSigs_;
    std::deque<PendingTextureData> pendingTextures_;

    std::atomic<bool> firstFramePresented_{false};
    std::atomic<bool> fatalError_{false};
    std::atomic<uint64_t> contextResetGeneration_{0};
    std::atomic<int64_t> lastFrameRenderUs_{0};
    int consecutiveSurfaceErrors_ = 0;

    // GL-thread-only state
    GlContext gl_;
    bool glResourcesReady_ = false;

    ShaderProgram pbrShader_;
    ShaderProgram shadowShader_;
    ShaderProgram unlitShader_;
    ShaderProgram resolveShader_;

    // Cached Uniform Locations - PBR
    GLint pbrViewLoc_ = -1;
    GLint pbrProjLoc_ = -1;
    GLint pbrLightSpaceLoc_ = -1;
    GLint pbrCamPosLoc_ = -1;
    GLint pbrKeyDirLoc_ = -1;
    GLint pbrKeyColLoc_ = -1;
    GLint pbrFillDirLoc_ = -1;
    GLint pbrFillColLoc_ = -1;
    GLint pbrRimDirLoc_ = -1;
    GLint pbrRimColLoc_ = -1;
    GLint pbrAmbientLoc_ = -1;
    GLint pbrShadowsEnabledLoc_ = -1;
    GLint pbrShadowMapLoc_ = -1;
    GLint pbrShadowTexelLoc_ = -1;
    GLint pbrBaseColorLoc_ = -1;
    GLint pbrMetallicLoc_ = -1;
    GLint pbrRoughnessLoc_ = -1;
    GLint pbrEmissionLoc_ = -1;
    GLint pbrUseVcLoc_ = -1;
    GLint pbrDoubleSidedLoc_ = -1;
    GLint pbrQualityTierLoc_ = -1;
    GLint pbrPreviewChannelLoc_ = -1;
    GLint pbrAlphaModeLoc_ = -1;
    GLint pbrAlphaCutoffLoc_ = -1;
    GLint pbrNormalScaleLoc_ = -1;
    GLint pbrAoStrengthLoc_ = -1;
    GLint pbrClearcoatLoc_ = -1;
    GLint pbrClearcoatRoughLoc_ = -1;
    GLint pbrSheenLoc_ = -1;
    GLint pbrIorLoc_ = -1;
    GLint pbrTransmissionLoc_ = -1;
    GLint pbrUvTransformLoc_ = -1;
    GLint pbrUvRotLoc_ = -1;
    GLint pbrHasAlbedoLoc_ = -1;
    GLint pbrAlbedoTexLoc_ = -1;
    GLint pbrHasNormalLoc_ = -1;
    GLint pbrNormalTexLoc_ = -1;
    GLint pbrHasRoughLoc_ = -1;
    GLint pbrRoughTexLoc_ = -1;
    GLint pbrHasMetalLoc_ = -1;
    GLint pbrMetalTexLoc_ = -1;
    GLint pbrHasAoLoc_ = -1;
    GLint pbrAoTexLoc_ = -1;
    GLint pbrHasEmissiveLoc_ = -1;
    GLint pbrEmissiveTexLoc_ = -1;
    GLint pbrHasOpacityLoc_ = -1;
    GLint pbrOpacityTexLoc_ = -1;
    GLint pbrWorkflowModeLoc_ = -1;
    GLint pbrSpecularFactorLoc_ = -1;
    GLint pbrSpecularTintLoc_ = -1;
    GLint pbrGlossinessLoc_ = -1;
    GLint pbrHeightScaleLoc_ = -1;
    GLint pbrDispScaleLoc_ = -1;
    GLint pbrHasHeightLoc_ = -1;
    GLint pbrHeightTexLoc_ = -1;
    GLint pbrHasDispLoc_ = -1;
    GLint pbrDispTexLoc_ = -1;
    GLint pbrHasSpecularLoc_ = -1;
    GLint pbrSpecularTexLoc_ = -1;
    GLint pbrHasClearcoatLoc_ = -1;
    GLint pbrClearcoatTexLoc_ = -1;
    GLint maxVertTexUnits_ = 0;
    GLint maxFragTexUnits_ = 16;

    // Cached Uniform Locations - Shadow
    GLint shadowLightSpaceLoc_ = -1;

    // Cached Uniform Locations - Unlit
    GLint unlitViewLoc_ = -1;
    GLint unlitProjLoc_ = -1;
    GLint unlitModelLoc_ = -1;
    GLint unlitUseInstLoc_ = -1;
    GLint unlitTintLoc_ = -1;
    GLint unlitUseVcLoc_ = -1;
    GLint unlitPointSizeLoc_ = -1;

    // Cached Uniform Locations - Resolve/FXAA
    GLint resolveTexLoc_ = -1;
    GLint resolveTexelLoc_ = -1;
    GLint resolveFxaaLoc_ = -1;

    MeshGpuCache meshCache_;
    std::unordered_map<int32_t, GLuint> gpuTextures_;
    GLuint instanceVbo_ = 0;
    size_t instanceVboCapacityFloats_ = 0;
    const float* lastInstanceDataPtr_ = nullptr;
    int32_t lastInstanceCount_ = 0;
    GLint cachedMaxSamples_ = 0;

    // Offscreen MSAA + Resolve FBO
    GLuint msaaFbo_ = 0;
    GLuint msaaColorRb_ = 0;
    GLuint msaaDepthRb_ = 0;
    GLuint resolveFbo_ = 0;
    GLuint resolveColorTex_ = 0;
    GLuint resolveDepthRb_ = 0;
    int fboW_ = 0;
    int fboH_ = 0;
    int fboSamples_ = 0;
    bool offscreenAvailable_ = false;

    GLuint quadVao_ = 0;
    GLuint quadVbo_ = 0;

    // Shadow Map FBO
    GLuint shadowFbo_ = 0;
    GLuint shadowTex_ = 0;
    int shadowSize_ = 0;
    bool shadowAvailable_ = false;
    bool shadowDirty_ = true;
    double lastShadowDist_ = -1.0;
    float lastShadowTargetRel_[3]{0.0f, 0.0f, 0.0f};
    Vec3 lastShadowKeyDir_{0.0f, 0.0f, 0.0f};
    Mat4 cachedLightSpaceMatrix_ = Mat4::identity();

    // Dynamic Grid, Axes & Gizmo Geometry
    static constexpr int kGridRange = 10;
    static constexpr int kGridSegmentsPerLine = 8;
    static constexpr int kGridLineCount = (kGridRange * 2 + 1) * 2;
    static constexpr int kGridMaxVerts = kGridLineCount * kGridSegmentsPerLine * 2;

    GLuint gridVao_ = 0;
    GLuint gridPosVbo_ = 0;
    GLuint gridColVbo_ = 0;
    std::vector<float> gridPosScratch_;
    std::vector<uint8_t> gridColScratch_;
    double lastGridStep_ = -1.0;
    float lastGridSnapX_ = 1e30f;
    float lastGridSnapZ_ = 1e30f;
    float lastGridYPlane_ = 1e30f;

    GLuint axesVao_ = 0;
    GLuint axesPosVbo_ = 0;
    GLuint axesColVbo_ = 0;
    float axesPosScratch_[8 * 3]{};
    uint8_t axesColScratch_[8 * 4]{};
    float lastAxesSnapX_ = 1e30f;
    float lastAxesSnapZ_ = 1e30f;
    float lastAxesYPlane_ = 1e30f;
    double lastAxesOriginX_ = 1e30;
    double lastAxesOriginZ_ = 1e30;
    float lastAxesSpan_ = -1.0f;

    GLuint gizmoVao_ = 0;
    GLuint gizmoPosVbo_ = 0;
    GLuint gizmoColVbo_ = 0;
};

} // namespace heaven
