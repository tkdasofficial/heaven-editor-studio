#include "studio_renderer.h"

#include <android/log.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>

#define LOG_TAG "HeavenRenderer"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace heaven {

namespace {

constexpr const char* kPbrVertexWithDispSrc = R"(#version 300 es
precision highp float;
precision highp sampler2D;

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aColor;
layout(location = 3) in vec4 aModelCol0;
layout(location = 4) in vec4 aModelCol1;
layout(location = 5) in vec4 aModelCol2;
layout(location = 6) in vec4 aModelCol3;
layout(location = 7) in vec2 aUv;

uniform mat4 uView;
uniform mat4 uProj;
uniform mat4 uLightSpaceMatrix;
uniform vec4 uUvTransform; // xy = scale, zw = offset
uniform float uUvRotation;
uniform int uHasDispTex;
uniform sampler2D uDispTex;
uniform float uDispScale;

out vec3 vWorldPos;
out vec3 vWorldNormal;
out vec4 vVertexColor;
out vec4 vLightSpacePos;
out vec2 vUv;

vec2 transformVertUv(vec2 uv) {
    vec2 centered = uv - vec2(0.5);
    float c = cos(uUvRotation);
    float s = sin(uUvRotation);
    vec2 rot = vec2(centered.x * c - centered.y * s, centered.x * s + centered.y * c) + vec2(0.5);
    return rot * uUvTransform.xy + uUvTransform.zw;
}

void main() {
    mat4 model = mat4(aModelCol0, aModelCol1, aModelCol2, aModelCol3);
    vec4 worldPos = model * vec4(aPos, 1.0);

    mat3 m3 = mat3(model);
    float det = determinant(m3);
    mat3 normalMat = abs(det) > 1e-8 ? transpose(inverse(m3)) : m3;
    vec3 n = normalMat * aNormal;
    float nLen = length(n);
    vec3 worldN = nLen > 1e-5 ? (n / nLen) : vec3(0.0, 1.0, 0.0);

    if (uHasDispTex == 1 && abs(uDispScale) > 1e-5) {
        vec2 dispUv = transformVertUv(aUv);
        float disp = textureLod(uDispTex, dispUv, 0.0).r - 0.5;
        worldPos.xyz += worldN * (disp * clamp(uDispScale, -2.0, 2.0));
    }

    vWorldPos = worldPos.xyz;
    vWorldNormal = worldN;
    vVertexColor = aColor;
    vLightSpacePos = uLightSpaceMatrix * worldPos;
    vUv = aUv;
    gl_Position = uProj * uView * worldPos;
}
)";

constexpr const char* kPbrVertexFallbackSrc = R"(#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aColor;
layout(location = 3) in vec4 aModelCol0;
layout(location = 4) in vec4 aModelCol1;
layout(location = 5) in vec4 aModelCol2;
layout(location = 6) in vec4 aModelCol3;
layout(location = 7) in vec2 aUv;

uniform mat4 uView;
uniform mat4 uProj;
uniform mat4 uLightSpaceMatrix;

out vec3 vWorldPos;
out vec3 vWorldNormal;
out vec4 vVertexColor;
out vec4 vLightSpacePos;
out vec2 vUv;

void main() {
    mat4 model = mat4(aModelCol0, aModelCol1, aModelCol2, aModelCol3);
    vec4 worldPos = model * vec4(aPos, 1.0);
    vWorldPos = worldPos.xyz;

    mat3 m3 = mat3(model);
    float det = determinant(m3);
    mat3 normalMat = abs(det) > 1e-8 ? transpose(inverse(m3)) : m3;
    vec3 n = normalMat * aNormal;
    float nLen = length(n);
    vWorldNormal = nLen > 1e-5 ? (n / nLen) : vec3(0.0, 1.0, 0.0);

    vVertexColor = aColor;
    vLightSpacePos = uLightSpaceMatrix * worldPos;
    vUv = aUv;
    gl_Position = uProj * uView * worldPos;
}
)";

constexpr const char* kPbrFragmentSrc = R"(#version 300 es
precision highp float;
precision highp sampler2D;

in vec3 vWorldPos;
in vec3 vWorldNormal;
in vec4 vVertexColor;
in vec4 vLightSpacePos;
in vec2 vUv;

uniform vec3 uCameraPos;
uniform vec3 uKeyLightDir;
uniform vec3 uKeyLightColor;
uniform vec3 uFillLightDir;
uniform vec3 uFillLightColor;
uniform vec3 uRimLightDir;
uniform vec3 uRimLightColor;
uniform float uAmbientStrength;

uniform int uShadowsEnabled;
uniform sampler2D uShadowMap;
uniform vec2 uShadowTexelSize;

uniform vec4 uBaseColorFactor;
uniform float uMetallic;
uniform float uRoughness;
uniform vec3 uEmissionColor;
uniform float uUseVertexColor;
uniform int uDoubleSided;

uniform int uQualityTier; // 0 = LOW_BATTERY, 1 = BALANCED, 2 = HIGH
uniform int uPreviewChannel;
uniform int uWorkflowMode; // 0 = Metallic-Roughness, 1 = Specular-Glossiness
uniform int uAlphaMode;
uniform float uAlphaCutoff;
uniform float uNormalScale;
uniform float uAoStrength;
uniform float uClearcoat;
uniform float uClearcoatRoughness;
uniform float uSheen;
uniform float uIor;
uniform float uTransmission;
uniform float uSpecularFactor;
uniform vec3 uSpecularTint;
uniform float uGlossiness;
uniform float uHeightScale;
uniform vec4 uUvTransform; // xy = scale, zw = offset
uniform float uUvRotation;

uniform int uHasAlbedoTex;
uniform sampler2D uAlbedoTex;
uniform int uHasNormalTex;
uniform sampler2D uNormalTex;
uniform int uHasRoughTex;
uniform sampler2D uRoughTex;
uniform int uHasMetalTex;
uniform sampler2D uMetalTex;
uniform int uHasAoTex;
uniform sampler2D uAoTex;
uniform int uHasEmissiveTex;
uniform sampler2D uEmissiveTex;
uniform int uHasOpacityTex;
uniform sampler2D uOpacityTex;
uniform int uHasHeightTex;
uniform sampler2D uHeightTex;
uniform int uHasSpecularTex;
uniform sampler2D uSpecularTex;
uniform int uHasClearcoatTex;
uniform sampler2D uClearcoatTex;

out vec4 fragColor;

const float PI = 3.14159265359;

vec2 transformUv(vec2 uv) {
    vec2 centered = uv - vec2(0.5);
    float c = cos(uUvRotation);
    float s = sin(uUvRotation);
    vec2 rot = vec2(centered.x * c - centered.y * s, centered.x * s + centered.y * c) + vec2(0.5);
    return rot * uUvTransform.xy + uUvTransform.zw;
}

mat3 computeTbn(vec3 N, vec3 worldPos, vec2 uv) {
    vec3 dp1 = dFdx(worldPos);
    vec3 dp2 = dFdy(worldPos);
    vec2 duv1 = dFdx(uv);
    vec2 duv2 = dFdy(uv);
    float det = duv1.x * duv2.y - duv1.y * duv2.x;
    if (abs(det) < 1e-6) {
        vec3 up = abs(N.y) < 0.999 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
        vec3 T = normalize(cross(up, N));
        vec3 B = cross(N, T);
        return mat3(T, B, N);
    }
    vec3 dp2perp = cross(dp2, N);
    vec3 dp1perp = cross(N, dp1);
    vec3 T = dp2perp * duv1.x + dp1perp * duv2.x;
    vec3 B = dp2perp * duv1.y + dp1perp * duv2.y;
    float invmax = inversesqrt(max(dot(T, T), max(dot(B, B), 1e-8)));
    return mat3(T * invmax, B * invmax, N);
}

vec2 parallaxUvOffset(vec2 uv, mat3 tbn, vec3 V, float heightScale) {
    vec3 vTan = normalize(vec3(dot(V, tbn[0]), dot(V, tbn[1]), dot(V, tbn[2])));
    float vz = max(abs(vTan.z), 0.25);
    const float numLayers = 8.0;
    float layerDepth = 1.0 / numLayers;
    float curLayerDepth = 0.0;
    vec2 P = (vTan.xy / vz) * clamp(heightScale, 0.0, 0.2);
    vec2 deltaUv = P / numLayers;
    vec2 curUv = uv;
    float curDepthMap = 1.0 - texture(uHeightTex, curUv).r;
    for (int i = 0; i < 8; ++i) {
        if (curLayerDepth >= curDepthMap) break;
        curUv -= deltaUv;
        curDepthMap = 1.0 - texture(uHeightTex, curUv).r;
        curLayerDepth += layerDepth;
    }
    vec2 prevUv = curUv + deltaUv;
    float afterDepth = curDepthMap - curLayerDepth;
    float beforeDepth = (1.0 - texture(uHeightTex, prevUv).r) - (curLayerDepth - layerDepth);
    float denom = afterDepth - beforeDepth;
    float weight = abs(denom) > 1e-5 ? clamp(afterDepth / denom, 0.0, 1.0) : 0.5;
    return mix(curUv, prevUv, weight);
}

vec3 perturbNormalWithTbn(mat3 tbn, vec3 mapN, float scale) {
    vec3 tangentN = normalize(vec3((mapN.xy * 2.0 - 1.0) * scale, mapN.z * 2.0 - 1.0));
    return normalize(tbn * tangentN);
}

float distributionGGX(vec3 N, vec3 H, float roughness) {
    float a = roughness * roughness;
    float a2 = a * a;
    float NdotH = max(dot(N, H), 0.0);
    float NdotH2 = NdotH * NdotH;
    float denom = (NdotH2 * (a2 - 1.0) + 1.0);
    return a2 / max(PI * denom * denom, 1e-5);
}

float geometrySchlickGGX(float NdotV, float roughness) {
    float r = (roughness + 1.0);
    float k = (r * r) * 0.125;
    return NdotV / max(NdotV * (1.0 - k) + k, 1e-5);
}

float geometrySmith(vec3 N, vec3 V, vec3 L, float roughness) {
    float NdotV = max(dot(N, V), 0.0);
    float NdotL = max(dot(N, L), 0.0);
    return geometrySchlickGGX(NdotV, roughness) * geometrySchlickGGX(NdotL, roughness);
}

vec3 fresnelSchlick(float cosTheta, vec3 F0) {
    return F0 + (1.0 - F0) * pow(clamp(1.0 - cosTheta, 0.0, 1.0), 5.0);
}

vec3 evalDirLight(
    vec3 N, vec3 V, vec3 lightDirFromLight, vec3 radiance,
    vec3 albedo, float diffuseWeight, float roughness, vec3 F0,
    float clearcoat, float clearcoatRough, float sheen
) {
    vec3 L = normalize(-lightDirFromLight);
    float NdotL = max(dot(N, L), 0.0);
    if (NdotL <= 0.0) return vec3(0.0);

    vec3 H = normalize(V + L);
    float NdotV = max(dot(N, V), 0.0);
    float NDF = distributionGGX(N, H, roughness);
    float G = geometrySmith(N, V, L, roughness);
    vec3 F = fresnelSchlick(max(dot(H, V), 0.0), F0);

    vec3 num = NDF * G * F;
    float denom = 4.0 * NdotV * NdotL + 0.0001;
    vec3 specular = num / denom;

    vec3 kS = F;
    vec3 kD = (vec3(1.0) - kS) * diffuseWeight;
    vec3 baseBrdf = kD * albedo / PI + specular;

    if (uQualityTier != 0 && clearcoat > 0.001) {
        float ccNdf = distributionGGX(N, H, clearcoatRough);
        float ccG = geometrySmith(N, V, L, clearcoatRough);
        float ccF = fresnelSchlick(max(dot(H, V), 0.0), vec3(0.04)).r;
        float ccSpec = (ccNdf * ccG * ccF) / denom;
        baseBrdf = baseBrdf * (1.0 - 0.25 * clearcoat * ccF) + vec3(ccSpec * clearcoat);
    }
    if (uQualityTier != 0 && sheen > 0.001) {
        float fresSheen = pow(clamp(1.0 - NdotV, 0.0, 1.0), 3.0);
        baseBrdf += albedo * (sheen * 0.35 * fresSheen);
    }
    return baseBrdf * radiance * NdotL;
}

float computeShadowPCF(vec4 lightSpacePos, vec3 N, vec3 keyDirFromLight) {
    vec3 projCoords = lightSpacePos.xyz / max(lightSpacePos.w, 1e-5);
    projCoords = projCoords * 0.5 + 0.5;
    if (projCoords.x < 0.0 || projCoords.x > 1.0 || projCoords.y < 0.0 || projCoords.y > 1.0 || projCoords.z > 1.0) {
        return 1.0;
    }
    vec3 L = normalize(-keyDirFromLight);
    float bias = max(0.0035 * (1.0 - max(dot(N, L), 0.0)), 0.0010);
    float currentDepth = projCoords.z - bias;

    float lit = 0.0;
    if (uQualityTier == 0) {
        vec2 offsets[4] = vec2[4](
            vec2(-0.5, -0.5), vec2(0.5, -0.5),
            vec2(-0.5,  0.5), vec2(0.5,  0.5)
        );
        for (int i = 0; i < 4; ++i) {
            float pcfDepth = texture(uShadowMap, projCoords.xy + offsets[i] * uShadowTexelSize).r;
            lit += (currentDepth <= pcfDepth) ? 1.0 : 0.0;
        }
        return mix(0.28, 1.0, lit * 0.25);
    }
    for (int x = -1; x <= 1; ++x) {
        for (int y = -1; y <= 1; ++y) {
            float pcfDepth = texture(uShadowMap, projCoords.xy + vec2(float(x), float(y)) * uShadowTexelSize).r;
            lit += (currentDepth <= pcfDepth) ? 1.0 : 0.0;
        }
    }
    return mix(0.28, 1.0, lit / 9.0);
}

vec3 acesFilmicToneMap(vec3 x) {
    const float a = 2.51;
    const float b = 0.03;
    const float c = 2.43;
    const float d = 0.59;
    const float e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}

void main() {
    vec2 uv = transformUv(vUv);

    vec3 N = normalize(vWorldNormal);
    if (uDoubleSided == 1 && !gl_FrontFacing) {
        N = -N;
    }
    vec3 V = normalize(uCameraPos - vWorldPos);
    mat3 tbn = computeTbn(N, vWorldPos, uv);
    if (uQualityTier != 0 && uHasHeightTex == 1 && uHeightScale > 0.0001) {
        uv = parallaxUvOffset(uv, tbn, V, uHeightScale);
    }
    if (uHasNormalTex == 1) {
        vec3 nSample = texture(uNormalTex, uv).rgb;
        N = perturbNormalWithTbn(tbn, nSample, max(uNormalScale, 0.0));
    } else if (uHasHeightTex == 1 && uHeightScale > 0.0001) {
        float hC = texture(uHeightTex, uv).r;
        float hX = texture(uHeightTex, uv + vec2(0.002, 0.0)).r;
        float hY = texture(uHeightTex, uv + vec2(0.0, 0.002)).r;
        float bumpStr = clamp(uHeightScale * 18.0, 0.0, 4.0);
        vec3 bumpTan = normalize(vec3((hC - hX) * bumpStr, (hC - hY) * bumpStr, 1.0));
        N = normalize(tbn * bumpTan);
    }

    vec3 vcLin = pow(max(vVertexColor.rgb, vec3(0.0)), vec3(2.2));
    vec3 baseLin = pow(max(uBaseColorFactor.rgb, vec3(0.0)), vec3(2.2));
    float baseAlpha = clamp(uBaseColorFactor.a, 0.0, 1.0);
    if (uHasAlbedoTex == 1) {
        vec4 texAlb = texture(uAlbedoTex, uv);
        baseLin *= pow(max(texAlb.rgb, vec3(0.0)), vec3(2.2));
        baseAlpha *= texAlb.a;
    }
    if (uHasOpacityTex == 1) {
        baseAlpha *= texture(uOpacityTex, uv).r;
    }
    if (uAlphaMode == 1 && baseAlpha < uAlphaCutoff) {
        discard;
    }

    vec3 albedo = baseLin * mix(vec3(1.0), vcLin, clamp(uUseVertexColor, 0.0, 1.0));
    float metallic = 0.0;
    float roughness = 0.5;
    float diffuseWeight = 1.0;
    vec3 F0 = vec3(0.04);

    vec3 specTintLin = pow(max(uSpecularTint, vec3(0.0)), vec3(2.2));
    vec3 specTexLin = (uHasSpecularTex == 1)
        ? pow(max(texture(uSpecularTex, uv).rgb, vec3(0.0)), vec3(2.2))
        : vec3(1.0);

    if (uWorkflowMode == 1) {
        float gloss = clamp(uGlossiness * (uHasRoughTex == 1 ? texture(uRoughTex, uv).g : 1.0), 0.0, 0.98);
        roughness = clamp(1.0 - gloss, 0.06, 1.0);
        float specScalar = (uHasSpecularTex == 1) ? 1.0 : clamp(uSpecularFactor, 0.0, 1.0);
        F0 = clamp(specTintLin * specTexLin * specScalar, vec3(0.0), vec3(1.0));
        metallic = max(F0.r, max(F0.g, F0.b));
        diffuseWeight = clamp(1.0 - metallic, 0.0, 1.0);
    } else {
        metallic = clamp(uMetallic * (uHasMetalTex == 1 ? texture(uMetalTex, uv).b : 1.0), 0.0, 1.0);
        roughness = clamp(uRoughness * (uHasRoughTex == 1 ? texture(uRoughTex, uv).g : 1.0), 0.06, 1.0);
        float iorTerm = (uIor - 1.0) / max(uIor + 1.0, 1.001);
        float dielectricF0 = clamp(iorTerm * iorTerm, 0.02, 0.25);
        float specLevel = (uHasSpecularTex == 1)
            ? (2.0 * clamp(uSpecularFactor, 0.0, 1.0) * specTexLin.r)
            : (2.0 * clamp(uSpecularFactor, 0.0, 1.0));
        vec3 dielectricSpec = clamp(vec3(dielectricF0) * specLevel * specTintLin, vec3(0.0), vec3(0.95));
        F0 = mix(dielectricSpec, albedo, metallic);
        diffuseWeight = 1.0 - metallic;
    }

    float ao = (uHasAoTex == 1) ? mix(1.0, texture(uAoTex, uv).r, clamp(uAoStrength, 0.0, 1.0)) : 1.0;
    vec3 emission = uEmissionColor * (uHasEmissiveTex == 1 ? pow(texture(uEmissiveTex, uv).rgb, vec3(2.2)) : vec3(1.0));
    float clearcoatEff = clamp(uClearcoat * (uHasClearcoatTex == 1 ? texture(uClearcoatTex, uv).r : 1.0), 0.0, 1.0);

    // Diagnostic preview channels
    if (uPreviewChannel == 1) {
        fragColor = vec4(pow(clamp(albedo, 0.0, 1.0), vec3(1.0 / 2.2)), 1.0);
        return;
    } else if (uPreviewChannel == 2) {
        fragColor = vec4(clamp(N * 0.5 + 0.5, 0.0, 1.0), 1.0);
        return;
    } else if (uPreviewChannel == 3) {
        fragColor = vec4(vec3(roughness), 1.0);
        return;
    } else if (uPreviewChannel == 4) {
        fragColor = vec4(vec3(metallic), 1.0);
        return;
    } else if (uPreviewChannel == 5) {
        fragColor = vec4(vec3(ao), 1.0);
        return;
    } else if (uPreviewChannel == 6) {
        vec3 emMapped = pow(acesFilmicToneMap(emission), vec3(1.0 / 2.2));
        fragColor = vec4(emMapped, 1.0);
        return;
    } else if (uPreviewChannel == 7) {
        fragColor = vec4(vec3(baseAlpha), 1.0);
        return;
    } else if (uPreviewChannel == 8) {
        vec2 g = floor(uv * 16.0);
        float chk = mod(g.x + g.y, 2.0);
        vec2 line = abs(fract(uv * 16.0) - 0.5);
        float edge = step(0.45, max(line.x, line.y));
        vec3 uvVis = mix(vec3(0.22 + 0.45 * fract(uv.x), 0.22 + 0.45 * fract(uv.y), 0.35), vec3(0.88, 0.90, 0.94), chk * 0.65);
        uvVis = mix(uvVis, vec3(0.96, 0.62, 0.14), edge * 0.6);
        fragColor = vec4(uvVis, 1.0);
        return;
    }

    float shadowFactor = 1.0;
    if (uShadowsEnabled == 1) {
        shadowFactor = computeShadowPCF(vLightSpacePos, N, uKeyLightDir);
    }

    float ccRough = clamp(uClearcoatRoughness, 0.04, 1.0);
    vec3 Lo = vec3(0.0);
    Lo += evalDirLight(N, V, uKeyLightDir, uKeyLightColor, albedo, diffuseWeight, roughness, F0, clearcoatEff, ccRough, uSheen) * shadowFactor;
    Lo += evalDirLight(N, V, uFillLightDir, uFillLightColor, albedo, diffuseWeight, roughness, F0, clearcoatEff, ccRough, uSheen);
    Lo += evalDirLight(N, V, uRimLightDir, uRimLightColor, albedo, diffuseWeight, roughness, F0, clearcoatEff, ccRough, uSheen);

    // Studio Hemisphere IBL diffuse + glossy sky/ground reflection
    float hemi = clamp(N.y * 0.5 + 0.5, 0.0, 1.0);
    vec3 skyIrrad = vec3(0.58, 0.62, 0.70);
    vec3 groundIrrad = vec3(0.22, 0.22, 0.24);
    vec3 ambientDiffuse = mix(groundIrrad, skyIrrad, hemi) * albedo * diffuseWeight * (1.0 - uTransmission * 0.85) * uAmbientStrength * ao;

    vec3 R = reflect(-V, N);
    float reflHemi = clamp(R.y * 0.5 + 0.5, 0.0, 1.0);
    vec3 envSpec = mix(vec3(0.16, 0.17, 0.19), vec3(0.75, 0.80, 0.90), pow(reflHemi, 1.5));
    vec3 F_env = fresnelSchlick(max(dot(N, V), 0.0), F0);
    vec3 ambientSpecular = envSpec * F_env * (1.0 - roughness * 0.72) * (0.45 + 0.55 * uAmbientStrength) * ao;
    if (uQualityTier != 0 && clearcoatEff > 0.001) {
        float ccFenv = fresnelSchlick(max(dot(N, V), 0.0), vec3(0.04)).r;
        ambientSpecular += envSpec * ccFenv * (1.0 - ccRough * 0.8) * clearcoatEff * 0.5;
    }

    vec3 color = ambientDiffuse + ambientSpecular + Lo + emission;
    color = acesFilmicToneMap(color);
    color = pow(color, vec3(1.0 / 2.2));

    float outAlpha = baseAlpha * mix(1.0, clamp(0.18 + length(F_env) * 0.65, 0.15, 0.92), clamp(uTransmission, 0.0, 1.0));
    fragColor = vec4(color, clamp(outAlpha, 0.0, 1.0));
}
)";

constexpr const char* kShadowVertexSrc = R"(#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 3) in vec4 aModelCol0;
layout(location = 4) in vec4 aModelCol1;
layout(location = 5) in vec4 aModelCol2;
layout(location = 6) in vec4 aModelCol3;

uniform mat4 uLightSpaceMatrix;

void main() {
    mat4 model = mat4(aModelCol0, aModelCol1, aModelCol2, aModelCol3);
    gl_Position = uLightSpaceMatrix * model * vec4(aPos, 1.0);
}
)";

constexpr const char* kShadowFragmentSrc = R"(#version 300 es
precision highp float;
void main() {
    // Depth written automatically to depth attachment
}
)";

constexpr const char* kUnlitVertexSrc = R"(#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 2) in vec4 aColor;
layout(location = 3) in vec4 aModelCol0;
layout(location = 4) in vec4 aModelCol1;
layout(location = 5) in vec4 aModelCol2;
layout(location = 6) in vec4 aModelCol3;

uniform mat4 uView;
uniform mat4 uProj;
uniform mat4 uModel;
uniform int uUseInstanceMatrix;
uniform float uPointSize;

out vec4 vColor;

void main() {
    mat4 model = (uUseInstanceMatrix == 1)
        ? mat4(aModelCol0, aModelCol1, aModelCol2, aModelCol3)
        : uModel;
    vColor = aColor;
    gl_PointSize = uPointSize;
    gl_Position = uProj * uView * model * vec4(aPos, 1.0);
}
)";

constexpr const char* kUnlitFragmentSrc = R"(#version 300 es
precision highp float;

in vec4 vColor;

uniform vec4 uTintColor;
uniform float uUseVertexColor;

out vec4 fragColor;

void main() {
    vec4 base = mix(vec4(1.0), vColor, clamp(uUseVertexColor, 0.0, 1.0));
    vec4 c = uTintColor * base;
    if (c.a <= 0.002) discard;
    fragColor = c;
}
)";

constexpr const char* kResolveVertexSrc = R"(#version 300 es
precision highp float;

layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;

out vec2 vUv;

void main() {
    vUv = aUv;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
)";

constexpr const char* kResolveFragmentSrc = R"(#version 300 es
precision highp float;
precision highp sampler2D;

in vec2 vUv;

uniform sampler2D uSceneTex;
uniform vec2 uTexelSize;
uniform int uEnableFxaa;

out vec4 fragColor;

float luma(vec3 c) {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

void main() {
    vec4 center = texture(uSceneTex, vUv);
    if (uEnableFxaa == 0) {
        fragColor = center;
        return;
    }

    vec3 rgbNW = texture(uSceneTex, vUv + vec2(-1.0, -1.0) * uTexelSize).rgb;
    vec3 rgbNE = texture(uSceneTex, vUv + vec2( 1.0, -1.0) * uTexelSize).rgb;
    vec3 rgbSW = texture(uSceneTex, vUv + vec2(-1.0,  1.0) * uTexelSize).rgb;
    vec3 rgbSE = texture(uSceneTex, vUv + vec2( 1.0,  1.0) * uTexelSize).rgb;
    vec3 rgbM  = center.rgb;

    float lumaNW = luma(rgbNW);
    float lumaNE = luma(rgbNE);
    float lumaSW = luma(rgbSW);
    float lumaSE = luma(rgbSE);
    float lumaM  = luma(rgbM);

    float lumaMin = min(lumaM, min(min(lumaNW, lumaNE), min(lumaSW, lumaSE)));
    float lumaMax = max(lumaM, max(max(lumaNW, lumaNE), max(lumaSW, lumaSE)));

    float contrast = lumaMax - lumaMin;
    if (contrast < max(0.04, lumaMax * 0.10)) {
        fragColor = center;
        return;
    }

    vec2 dir;
    dir.x = -((lumaNW + lumaNE) - (lumaSW + lumaSE));
    dir.y =  ((lumaNW + lumaSW) - (lumaNE + lumaSE));

    float dirReduce = max((lumaNW + lumaNE + lumaSW + lumaSE) * 0.03125, 1.0 / 128.0);
    float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);
    dir = clamp(dir * rcpDirMin, vec2(-6.0), vec2(6.0)) * uTexelSize;

    vec3 rgbA = 0.5 * (
        texture(uSceneTex, vUv + dir * (1.0 / 3.0 - 0.5)).rgb +
        texture(uSceneTex, vUv + dir * (2.0 / 3.0 - 0.5)).rgb
    );
    vec3 rgbB = rgbA * 0.5 + 0.25 * (
        texture(uSceneTex, vUv + dir * -0.5).rgb +
        texture(uSceneTex, vUv + dir *  0.5).rgb
    );

    float lumaB = luma(rgbB);
    vec3 finalRgb = (lumaB < lumaMin || lumaB > lumaMax) ? rgbA : rgbB;
    fragColor = vec4(finalRgb, center.a);
}
)";

double computeGridStep(double camDist) {
    double raw = std::max(camDist / 8.0, 1.0);
    double pow10 = std::pow(10.0, std::floor(std::log10(raw)));
    if (raw / pow10 >= 5.0) return pow10 * 5.0;
    if (raw / pow10 >= 2.0) return pow10 * 2.0;
    return pow10;
}

uint8_t fadeGridAlpha(float dx, float dz, float invHalfSpan, float baseAlpha) {
    float r = std::sqrt(dx * dx + dz * dz) * invHalfSpan;
    float t = std::clamp((r - 0.35f) / 0.65f, 0.0f, 1.0f);
    float smooth = t * t * (3.0f - 2.0f * t);
    int a = static_cast<int>(baseAlpha * (1.0f - smooth) * 255.0f + 0.5f);
    return static_cast<uint8_t>(std::clamp(a, 0, 255));
}

} // namespace

StudioRenderer::StudioRenderer() {
    gridPosScratch_.resize(static_cast<size_t>(kGridMaxVerts) * 3, 0.0f);
    gridColScratch_.resize(static_cast<size_t>(kGridMaxVerts) * 4, 0);
    running_ = true;
    thread_ = std::thread(&StudioRenderer::renderLoop, this);
}

StudioRenderer::~StudioRenderer() {
    shutdown();
}

void StudioRenderer::shutdown() {
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!running_) return;
        running_ = false;
        cv_.notify_all();
    }
    if (thread_.joinable()) {
        thread_.join();
    }
    if (pendingWindow_) {
        ANativeWindow_release(pendingWindow_);
        pendingWindow_ = nullptr;
    }
    if (activeWindow_) {
        ANativeWindow_release(activeWindow_);
        activeWindow_ = nullptr;
    }
}

void StudioRenderer::setSurface(ANativeWindow* window) {
    if (!window) return;
    ANativeWindow_acquire(window);
    std::lock_guard<std::mutex> lock(mutex_);
    if (pendingWindow_) {
        ANativeWindow_release(pendingWindow_);
    }
    pendingWindow_ = window;
    pendingWidth_ = std::max(1, ANativeWindow_getWidth(window));
    pendingHeight_ = std::max(1, ANativeWindow_getHeight(window));
    surfaceChanged_ = true;
    surfaceClearRequested_ = false;
    cv_.notify_all();
}

void StudioRenderer::clearSurface() {
    std::unique_lock<std::mutex> lock(mutex_);
    if (!running_) return;
    if (pendingWindow_) {
        ANativeWindow_release(pendingWindow_);
        pendingWindow_ = nullptr;
    }
    surfaceClearRequested_ = true;
    surfaceChanged_ = true;
    cv_.notify_all();
    surfaceSyncCv_.wait_for(lock, std::chrono::milliseconds(450), [this]() {
        return !running_ || (!surfaceClearRequested_ && activeWindow_ == nullptr);
    });
}

void StudioRenderer::onViewportResized(int width, int height) {
    std::lock_guard<std::mutex> lock(mutex_);
    pendingWidth_ = std::max(1, width);
    pendingHeight_ = std::max(1, height);
    framePending_ = true;
    cv_.notify_all();
}

void StudioRenderer::setPaused(bool paused) {
    std::lock_guard<std::mutex> lock(mutex_);
    paused_ = paused;
    if (!paused) {
        cv_.notify_all();
    }
}

std::vector<bool> StudioRenderer::findMissingMeshes(const std::vector<std::string>& signatures) {
    std::lock_guard<std::mutex> lock(mutex_);
    std::vector<bool> missing(signatures.size(), false);
    for (size_t i = 0; i < signatures.size(); ++i) {
        if (knownMeshSigs_.find(signatures[i]) == knownMeshSigs_.end()) {
            missing[i] = true;
        }
    }
    return missing;
}

void StudioRenderer::queueMeshUpload(PendingMeshData&& mesh) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (knownMeshSigs_.find(mesh.signature) != knownMeshSigs_.end()) {
        return;
    }
    knownMeshSigs_.insert(mesh.signature);
    pendingMeshes_.push_back(std::move(mesh));
    framePending_ = true;
    cv_.notify_all();
}

void StudioRenderer::queueTextureUpload(PendingTextureData&& texture) {
    std::lock_guard<std::mutex> lock(mutex_);
    for (auto& existing : pendingTextures_) {
        if (existing.texKey == texture.texKey) {
            existing = std::move(texture);
            framePending_ = true;
            cv_.notify_all();
            return;
        }
    }
    pendingTextures_.push_back(std::move(texture));
    framePending_ = true;
    cv_.notify_all();
}

void StudioRenderer::submitFrame(RenderFramePacket&& packet) {
    std::lock_guard<std::mutex> lock(mutex_);
    latestFrame_ = std::move(packet);
    hasLatestFrame_ = true;
    hasLatestCamUpdate_ = false;
    framePending_ = true;
    cv_.notify_all();
}

void StudioRenderer::submitCameraUpdate(CameraUpdatePacket&& cam) {
    std::lock_guard<std::mutex> lock(mutex_);
    latestCamUpdate_ = std::move(cam);
    hasLatestCamUpdate_ = true;
    framePending_ = true;
    cv_.notify_all();
}

void StudioRenderer::renderLoop() {
    while (true) {
        bool needSurfaceSwap = false;
        bool needSurfaceClear = false;
        ANativeWindow* newWindow = nullptr;
        int targetW = 1;
        int targetH = 1;
        bool shouldRender = false;
        bool appliedFullFrame = false;

        {
            std::unique_lock<std::mutex> lock(mutex_);
            cv_.wait(lock, [this]() {
                return !running_ || surfaceChanged_ || (!paused_ && framePending_ && (hasLatestFrame_ || hasLatestCamUpdate_ || hasActiveFrame_) && activeWindow_ != nullptr);
            });

            if (!running_) {
                break;
            }

            if (surfaceChanged_) {
                surfaceChanged_ = false;
                if (surfaceClearRequested_) {
                    needSurfaceClear = true;
                } else if (pendingWindow_ != nullptr) {
                    newWindow = pendingWindow_;
                    pendingWindow_ = nullptr;
                    needSurfaceSwap = true;
                }
            }

            targetW = pendingWidth_;
            targetH = pendingHeight_;

            if (!needSurfaceClear && !paused_ && framePending_ && (hasLatestFrame_ || hasActiveFrame_) &&
                (activeWindow_ != nullptr || newWindow != nullptr)) {
                if (hasLatestFrame_) {
                    activeFrame_ = std::move(latestFrame_);
                    hasLatestFrame_ = false;
                    hasActiveFrame_ = true;
                    appliedFullFrame = true;
                }
                if (hasLatestCamUpdate_ && hasActiveFrame_) {
                    activeFrame_.sequence = latestCamUpdate_.sequence;
                    std::memcpy(activeFrame_.viewMatrix, latestCamUpdate_.viewMatrix, sizeof(activeFrame_.viewMatrix));
                    std::memcpy(activeFrame_.projMatrix, latestCamUpdate_.projMatrix, sizeof(activeFrame_.projMatrix));
                    std::memcpy(activeFrame_.cameraEyeRel, latestCamUpdate_.cameraEyeRel, sizeof(activeFrame_.cameraEyeRel));
                    std::memcpy(activeFrame_.cameraTargetRel, latestCamUpdate_.cameraTargetRel, sizeof(activeFrame_.cameraTargetRel));
                    activeFrame_.cameraTargetWorldX = latestCamUpdate_.cameraTargetWorldX;
                    activeFrame_.cameraTargetWorldZ = latestCamUpdate_.cameraTargetWorldZ;
                    activeFrame_.cameraDistance = latestCamUpdate_.cameraDistance;
                    activeFrame_.gizmoScale = latestCamUpdate_.gizmoScale;
                    hasLatestCamUpdate_ = false;
                }
                framePending_ = false;
                shouldRender = true;
            }
        }

        if (appliedFullFrame) {
            shadowDirty_ = true;
        }

        if (needSurfaceClear) {
            destroyFramebuffers();
            destroyShadowMap();
            gl_.destroyWindowSurface();
            {
                std::lock_guard<std::mutex> lock(mutex_);
                if (activeWindow_) {
                    ANativeWindow_release(activeWindow_);
                    activeWindow_ = nullptr;
                }
                surfaceClearRequested_ = false;
            }
            surfaceSyncCv_.notify_all();
            continue;
        }

        if (needSurfaceSwap && newWindow != nullptr) {
            destroyFramebuffers();
            destroyShadowMap();
            ANativeWindow* oldWindow = nullptr;
            {
                std::lock_guard<std::mutex> lock(mutex_);
                oldWindow = activeWindow_;
                activeWindow_ = nullptr;
            }
            if (oldWindow) {
                gl_.destroyWindowSurface();
                ANativeWindow_release(oldWindow);
            }
            if (gl_.isContextLost()) {
                invalidateGlResourcesAfterContextLoss();
                gl_.clearContextLost();
            }
            if (gl_.createWindowSurface(newWindow)) {
                {
                    std::lock_guard<std::mutex> lock(mutex_);
                    activeWindow_ = newWindow;
                }
                consecutiveSurfaceErrors_ = 0;
                if (!ensureGlResources()) {
                    fatalError_.store(true, std::memory_order_release);
                    continue;
                }
            } else {
                ANativeWindow_release(newWindow);
                LOGE("Failed to create EGL window surface");
                if (gl_.isContextLost()) {
                    invalidateGlResourcesAfterContextLoss();
                    gl_.clearContextLost();
                }
                consecutiveSurfaceErrors_++;
                if (consecutiveSurfaceErrors_ >= 5) {
                    fatalError_.store(true, std::memory_order_release);
                }
                continue;
            }
        }

        if (!shouldRender || !gl_.hasSurface()) {
            continue;
        }

        if (!gl_.makeCurrent()) {
            if (gl_.isContextLost()) {
                invalidateGlResourcesAfterContextLoss();
                gl_.clearContextLost();
                consecutiveSurfaceErrors_++;
                ANativeWindow* recoverWin = nullptr;
                {
                    std::lock_guard<std::mutex> lock(mutex_);
                    recoverWin = activeWindow_;
                    if (recoverWin) ANativeWindow_acquire(recoverWin);
                }
                bool recovered = false;
                if (recoverWin && consecutiveSurfaceErrors_ < 5) {
                    recovered = gl_.createWindowSurface(recoverWin) && ensureGlResources();
                }
                if (recoverWin) ANativeWindow_release(recoverWin);
                if (recovered) {
                    consecutiveSurfaceErrors_ = 0;
                } else {
                    if (consecutiveSurfaceErrors_ >= 5) {
                        fatalError_.store(true, std::memory_order_release);
                    }
                    continue;
                }
            } else {
                consecutiveSurfaceErrors_++;
                if (consecutiveSurfaceErrors_ >= 5) {
                    fatalError_.store(true, std::memory_order_release);
                }
                continue;
            }
        }

        if (!ensureGlResources()) {
            fatalError_.store(true, std::memory_order_release);
            continue;
        }

        auto t0 = std::chrono::steady_clock::now();

        processPendingMeshes(8, activeFrame_.meshCacheLimit);
        processPendingTextures(6);

        int drawW = std::max(1, targetW > 1 ? targetW : gl_.width());
        int drawH = std::max(1, targetH > 1 ? targetH : gl_.height());
        ensureFramebuffers(drawW, drawH, activeFrame_.resolutionScale, activeFrame_.qualityTier);

        renderFrameInternal(activeFrame_);

        if (gl_.swapBuffers()) {
            consecutiveSurfaceErrors_ = 0;
            firstFramePresented_.store(true, std::memory_order_release);
        } else if (gl_.isContextLost()) {
            invalidateGlResourcesAfterContextLoss();
            gl_.clearContextLost();
            consecutiveSurfaceErrors_++;
            if (consecutiveSurfaceErrors_ >= 5) {
                fatalError_.store(true, std::memory_order_release);
            } else {
                std::lock_guard<std::mutex> lock(mutex_);
                framePending_ = true;
            }
        }

        auto t1 = std::chrono::steady_clock::now();
        int64_t elapsedUs = std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count();
        lastFrameRenderUs_.store(elapsedUs, std::memory_order_release);
    }

    destroyGlResources();
    gl_.destroy();
}

bool StudioRenderer::ensureGlResources() {
    if (glResourcesReady_) return true;

    glGetIntegerv(GL_MAX_SAMPLES, &cachedMaxSamples_);
    glGetIntegerv(GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS, &maxVertTexUnits_);
    glGetIntegerv(GL_MAX_TEXTURE_IMAGE_UNITS, &maxFragTexUnits_);
    if (maxFragTexUnits_ < 8) maxFragTexUnits_ = 8;
    bool pbrCompiled = false;
    if (maxVertTexUnits_ > 0) {
        pbrCompiled = pbrShader_.compileAndLink(kPbrVertexWithDispSrc, kPbrFragmentSrc, "StudioPBR");
        if (!pbrCompiled) {
            LOGW("PBR shader with vertex displacement failed to link (maxVertTexUnits=%d), falling back to non-displaced vertex shader", maxVertTexUnits_);
            maxVertTexUnits_ = 0;
        }
    }
    if (!pbrCompiled) {
        pbrCompiled = pbrShader_.compileAndLink(kPbrVertexFallbackSrc, kPbrFragmentSrc, "StudioPBR");
    }

    if (!pbrCompiled ||
        !shadowShader_.compileAndLink(kShadowVertexSrc, kShadowFragmentSrc, "ShadowDepth") ||
        !unlitShader_.compileAndLink(kUnlitVertexSrc, kUnlitFragmentSrc, "UnlitLinePoint") ||
        !resolveShader_.compileAndLink(kResolveVertexSrc, kResolveFragmentSrc, "ResolveFXAA")) {
        LOGE("Failed to compile one or more OpenGL ES 3.0 shaders");
        fatalError_.store(true, std::memory_order_release);
        return false;
    }

    pbrViewLoc_ = pbrShader_.uniformLocation("uView");
    pbrProjLoc_ = pbrShader_.uniformLocation("uProj");
    pbrLightSpaceLoc_ = pbrShader_.uniformLocation("uLightSpaceMatrix");
    pbrCamPosLoc_ = pbrShader_.uniformLocation("uCameraPos");
    pbrKeyDirLoc_ = pbrShader_.uniformLocation("uKeyLightDir");
    pbrKeyColLoc_ = pbrShader_.uniformLocation("uKeyLightColor");
    pbrFillDirLoc_ = pbrShader_.uniformLocation("uFillLightDir");
    pbrFillColLoc_ = pbrShader_.uniformLocation("uFillLightColor");
    pbrRimDirLoc_ = pbrShader_.uniformLocation("uRimLightDir");
    pbrRimColLoc_ = pbrShader_.uniformLocation("uRimLightColor");
    pbrAmbientLoc_ = pbrShader_.uniformLocation("uAmbientStrength");
    pbrShadowsEnabledLoc_ = pbrShader_.uniformLocation("uShadowsEnabled");
    pbrShadowMapLoc_ = pbrShader_.uniformLocation("uShadowMap");
    pbrShadowTexelLoc_ = pbrShader_.uniformLocation("uShadowTexelSize");
    pbrBaseColorLoc_ = pbrShader_.uniformLocation("uBaseColorFactor");
    pbrMetallicLoc_ = pbrShader_.uniformLocation("uMetallic");
    pbrRoughnessLoc_ = pbrShader_.uniformLocation("uRoughness");
    pbrEmissionLoc_ = pbrShader_.uniformLocation("uEmissionColor");
    pbrUseVcLoc_ = pbrShader_.uniformLocation("uUseVertexColor");
    pbrDoubleSidedLoc_ = pbrShader_.uniformLocation("uDoubleSided");
    pbrQualityTierLoc_ = pbrShader_.uniformLocation("uQualityTier");
    pbrPreviewChannelLoc_ = pbrShader_.uniformLocation("uPreviewChannel");
    pbrWorkflowModeLoc_ = pbrShader_.uniformLocation("uWorkflowMode");
    pbrAlphaModeLoc_ = pbrShader_.uniformLocation("uAlphaMode");
    pbrAlphaCutoffLoc_ = pbrShader_.uniformLocation("uAlphaCutoff");
    pbrNormalScaleLoc_ = pbrShader_.uniformLocation("uNormalScale");
    pbrAoStrengthLoc_ = pbrShader_.uniformLocation("uAoStrength");
    pbrClearcoatLoc_ = pbrShader_.uniformLocation("uClearcoat");
    pbrClearcoatRoughLoc_ = pbrShader_.uniformLocation("uClearcoatRoughness");
    pbrSheenLoc_ = pbrShader_.uniformLocation("uSheen");
    pbrIorLoc_ = pbrShader_.uniformLocation("uIor");
    pbrTransmissionLoc_ = pbrShader_.uniformLocation("uTransmission");
    pbrSpecularFactorLoc_ = pbrShader_.uniformLocation("uSpecularFactor");
    pbrSpecularTintLoc_ = pbrShader_.uniformLocation("uSpecularTint");
    pbrGlossinessLoc_ = pbrShader_.uniformLocation("uGlossiness");
    pbrHeightScaleLoc_ = pbrShader_.uniformLocation("uHeightScale");
    pbrDispScaleLoc_ = pbrShader_.uniformLocation("uDispScale");
    pbrUvTransformLoc_ = pbrShader_.uniformLocation("uUvTransform");
    pbrUvRotLoc_ = pbrShader_.uniformLocation("uUvRotation");
    pbrHasAlbedoLoc_ = pbrShader_.uniformLocation("uHasAlbedoTex");
    pbrAlbedoTexLoc_ = pbrShader_.uniformLocation("uAlbedoTex");
    pbrHasNormalLoc_ = pbrShader_.uniformLocation("uHasNormalTex");
    pbrNormalTexLoc_ = pbrShader_.uniformLocation("uNormalTex");
    pbrHasRoughLoc_ = pbrShader_.uniformLocation("uHasRoughTex");
    pbrRoughTexLoc_ = pbrShader_.uniformLocation("uRoughTex");
    pbrHasMetalLoc_ = pbrShader_.uniformLocation("uHasMetalTex");
    pbrMetalTexLoc_ = pbrShader_.uniformLocation("uMetalTex");
    pbrHasAoLoc_ = pbrShader_.uniformLocation("uHasAoTex");
    pbrAoTexLoc_ = pbrShader_.uniformLocation("uAoTex");
    pbrHasEmissiveLoc_ = pbrShader_.uniformLocation("uHasEmissiveTex");
    pbrEmissiveTexLoc_ = pbrShader_.uniformLocation("uEmissiveTex");
    pbrHasOpacityLoc_ = pbrShader_.uniformLocation("uHasOpacityTex");
    pbrOpacityTexLoc_ = pbrShader_.uniformLocation("uOpacityTex");
    pbrHasHeightLoc_ = pbrShader_.uniformLocation("uHasHeightTex");
    pbrHeightTexLoc_ = pbrShader_.uniformLocation("uHeightTex");
    pbrHasDispLoc_ = pbrShader_.uniformLocation("uHasDispTex");
    pbrDispTexLoc_ = pbrShader_.uniformLocation("uDispTex");
    pbrHasSpecularLoc_ = pbrShader_.uniformLocation("uHasSpecularTex");
    pbrSpecularTexLoc_ = pbrShader_.uniformLocation("uSpecularTex");
    pbrHasClearcoatLoc_ = pbrShader_.uniformLocation("uHasClearcoatTex");
    pbrClearcoatTexLoc_ = pbrShader_.uniformLocation("uClearcoatTex");

    shadowLightSpaceLoc_ = shadowShader_.uniformLocation("uLightSpaceMatrix");

    unlitViewLoc_ = unlitShader_.uniformLocation("uView");
    unlitProjLoc_ = unlitShader_.uniformLocation("uProj");
    unlitModelLoc_ = unlitShader_.uniformLocation("uModel");
    unlitUseInstLoc_ = unlitShader_.uniformLocation("uUseInstanceMatrix");
    unlitTintLoc_ = unlitShader_.uniformLocation("uTintColor");
    unlitUseVcLoc_ = unlitShader_.uniformLocation("uUseVertexColor");
    unlitPointSizeLoc_ = unlitShader_.uniformLocation("uPointSize");

    resolveTexLoc_ = resolveShader_.uniformLocation("uSceneTex");
    resolveTexelLoc_ = resolveShader_.uniformLocation("uTexelSize");
    resolveFxaaLoc_ = resolveShader_.uniformLocation("uEnableFxaa");

    // Bind fixed sampler units once per program lifetime
    pbrShader_.use();
    if (pbrShadowMapLoc_ >= 0) glUniform1i(pbrShadowMapLoc_, 0);
    if (pbrAlbedoTexLoc_ >= 0) glUniform1i(pbrAlbedoTexLoc_, 1);
    if (pbrNormalTexLoc_ >= 0) glUniform1i(pbrNormalTexLoc_, 2);
    if (pbrRoughTexLoc_ >= 0) glUniform1i(pbrRoughTexLoc_, 3);
    if (pbrMetalTexLoc_ >= 0) glUniform1i(pbrMetalTexLoc_, 4);
    if (pbrAoTexLoc_ >= 0) glUniform1i(pbrAoTexLoc_, 5);
    if (pbrEmissiveTexLoc_ >= 0) glUniform1i(pbrEmissiveTexLoc_, 6);
    if (pbrOpacityTexLoc_ >= 0) glUniform1i(pbrOpacityTexLoc_, 7);
    if (pbrHeightTexLoc_ >= 0) glUniform1i(pbrHeightTexLoc_, 8);
    if (pbrDispTexLoc_ >= 0) glUniform1i(pbrDispTexLoc_, 9);
    if (pbrSpecularTexLoc_ >= 0) glUniform1i(pbrSpecularTexLoc_, 10);
    if (pbrClearcoatTexLoc_ >= 0) glUniform1i(pbrClearcoatTexLoc_, 11);

    glGenBuffers(1, &instanceVbo_);
    instanceVboCapacityFloats_ = 0;

    // Fullscreen quad VAO for resolve/FXAA
    const float quadVerts[] = {
        -1.0f, -1.0f, 0.0f, 0.0f,
         1.0f, -1.0f, 1.0f, 0.0f,
        -1.0f,  1.0f, 0.0f, 1.0f,
         1.0f,  1.0f, 1.0f, 1.0f
    };
    glGenVertexArrays(1, &quadVao_);
    glGenBuffers(1, &quadVbo_);
    glBindVertexArray(quadVao_);
    glBindBuffer(GL_ARRAY_BUFFER, quadVbo_);
    glBufferData(GL_ARRAY_BUFFER, sizeof(quadVerts), quadVerts, GL_STATIC_DRAW);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), nullptr);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(float), reinterpret_cast<const void*>(2 * sizeof(float)));
    glBindVertexArray(0);

    // Dynamic Grid VAO
    glGenVertexArrays(1, &gridVao_);
    glGenBuffers(1, &gridPosVbo_);
    glGenBuffers(1, &gridColVbo_);
    glBindVertexArray(gridVao_);
    glBindBuffer(GL_ARRAY_BUFFER, gridPosVbo_);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(kGridMaxVerts * 3 * sizeof(float)), nullptr, GL_DYNAMIC_DRAW);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, 3 * sizeof(float), nullptr);
    glBindBuffer(GL_ARRAY_BUFFER, gridColVbo_);
    glBufferData(GL_ARRAY_BUFFER, static_cast<GLsizeiptr>(kGridMaxVerts * 4 * sizeof(uint8_t)), nullptr, GL_DYNAMIC_DRAW);
    glEnableVertexAttribArray(2);
    glVertexAttribPointer(2, 4, GL_UNSIGNED_BYTE, GL_TRUE, 4 * sizeof(uint8_t), nullptr);
    glBindVertexArray(0);

    // Dynamic Axes VAO
    glGenVertexArrays(1, &axesVao_);
    glGenBuffers(1, &axesPosVbo_);
    glGenBuffers(1, &axesColVbo_);
    glBindVertexArray(axesVao_);
    glBindBuffer(GL_ARRAY_BUFFER, axesPosVbo_);
    glBufferData(GL_ARRAY_BUFFER, 8 * 3 * sizeof(float), nullptr, GL_DYNAMIC_DRAW);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, 3 * sizeof(float), nullptr);
    glBindBuffer(GL_ARRAY_BUFFER, axesColVbo_);
    glBufferData(GL_ARRAY_BUFFER, 8 * 4 * sizeof(uint8_t), nullptr, GL_DYNAMIC_DRAW);
    glEnableVertexAttribArray(2);
    glVertexAttribPointer(2, 4, GL_UNSIGNED_BYTE, GL_TRUE, 4 * sizeof(uint8_t), nullptr);
    glBindVertexArray(0);

    // Static RGB Selection Pivot Gizmo VAO
    const float gizmoPos[] = {
        0.0f, 0.0f, 0.0f, 1.0f, 0.0f, 0.0f,
        0.0f, 0.0f, 0.0f, 0.0f, 1.0f, 0.0f,
        0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f
    };
    const uint8_t gizmoCol[] = {
        0xF2, 0x4D, 0x4D, 0xFF, 0xF2, 0x4D, 0x4D, 0xFF,
        0x40, 0xD9, 0x6B, 0xFF, 0x40, 0xD9, 0x6B, 0xFF,
        0x47, 0x94, 0xFA, 0xFF, 0x47, 0x94, 0xFA, 0xFF
    };
    glGenVertexArrays(1, &gizmoVao_);
    glGenBuffers(1, &gizmoPosVbo_);
    glGenBuffers(1, &gizmoColVbo_);
    glBindVertexArray(gizmoVao_);
    glBindBuffer(GL_ARRAY_BUFFER, gizmoPosVbo_);
    glBufferData(GL_ARRAY_BUFFER, sizeof(gizmoPos), gizmoPos, GL_STATIC_DRAW);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, 3 * sizeof(float), nullptr);
    glBindBuffer(GL_ARRAY_BUFFER, gizmoColVbo_);
    glBufferData(GL_ARRAY_BUFFER, sizeof(gizmoCol), gizmoCol, GL_STATIC_DRAW);
    glEnableVertexAttribArray(2);
    glVertexAttribPointer(2, 4, GL_UNSIGNED_BYTE, GL_TRUE, 4 * sizeof(uint8_t), nullptr);
    glBindVertexArray(0);

    glBindBuffer(GL_ARRAY_BUFFER, 0);

    glResourcesReady_ = true;
    LOGI("OpenGL ES 3.0 StudioRenderer initialized (GL_VERSION=%s)",
         reinterpret_cast<const char*>(glGetString(GL_VERSION)));
    return true;
}

void StudioRenderer::destroyGlResources() {
    if (!glResourcesReady_) return;
    if (gl_.hasSurface()) {
        gl_.makeCurrent();
    }

    destroyFramebuffers();
    destroyShadowMap();
    meshCache_.destroyAll();
    for (auto& kv : gpuTextures_) {
        if (kv.second) glDeleteTextures(1, &kv.second);
    }
    gpuTextures_.clear();

    if (instanceVbo_) { glDeleteBuffers(1, &instanceVbo_); instanceVbo_ = 0; }
    instanceVboCapacityFloats_ = 0;
    lastInstanceDataPtr_ = nullptr;
    lastInstanceCount_ = 0;
    cachedMaxSamples_ = 0;
    if (quadVao_) { glDeleteVertexArrays(1, &quadVao_); quadVao_ = 0; }
    if (quadVbo_) { glDeleteBuffers(1, &quadVbo_); quadVbo_ = 0; }

    if (gridVao_) { glDeleteVertexArrays(1, &gridVao_); gridVao_ = 0; }
    if (gridPosVbo_) { glDeleteBuffers(1, &gridPosVbo_); gridPosVbo_ = 0; }
    if (gridColVbo_) { glDeleteBuffers(1, &gridColVbo_); gridColVbo_ = 0; }

    if (axesVao_) { glDeleteVertexArrays(1, &axesVao_); axesVao_ = 0; }
    if (axesPosVbo_) { glDeleteBuffers(1, &axesPosVbo_); axesPosVbo_ = 0; }
    if (axesColVbo_) { glDeleteBuffers(1, &axesColVbo_); axesColVbo_ = 0; }

    if (gizmoVao_) { glDeleteVertexArrays(1, &gizmoVao_); gizmoVao_ = 0; }
    if (gizmoPosVbo_) { glDeleteBuffers(1, &gizmoPosVbo_); gizmoPosVbo_ = 0; }
    if (gizmoColVbo_) { glDeleteBuffers(1, &gizmoColVbo_); gizmoColVbo_ = 0; }

    pbrShader_.destroy();
    shadowShader_.destroy();
    unlitShader_.destroy();
    resolveShader_.destroy();

    glResourcesReady_ = false;
}

void StudioRenderer::invalidateGlResourcesAfterContextLoss() {
    msaaFbo_ = 0; msaaColorRb_ = 0; msaaDepthRb_ = 0;
    resolveFbo_ = 0; resolveColorTex_ = 0; resolveDepthRb_ = 0;
    fboW_ = 0; fboH_ = 0; fboSamples_ = 0;
    offscreenAvailable_ = false;

    shadowFbo_ = 0; shadowTex_ = 0; shadowSize_ = 0;
    shadowAvailable_ = false;
    shadowDirty_ = true;
    lastShadowDist_ = -1.0;

    meshCache_.invalidateAllWithoutGlDelete();
    gpuTextures_.clear();

    instanceVbo_ = 0;
    instanceVboCapacityFloats_ = 0;
    lastInstanceDataPtr_ = nullptr;
    lastInstanceCount_ = 0;
    cachedMaxSamples_ = 0;

    quadVao_ = 0; quadVbo_ = 0;
    gridVao_ = 0; gridPosVbo_ = 0; gridColVbo_ = 0;
    axesVao_ = 0; axesPosVbo_ = 0; axesColVbo_ = 0;
    gizmoVao_ = 0; gizmoPosVbo_ = 0; gizmoColVbo_ = 0;

    lastGridStep_ = -1.0;
    lastAxesOriginX_ = 1e30;
    lastAxesOriginZ_ = 1e30;

    pbrShader_.invalidateWithoutGlDelete();
    shadowShader_.invalidateWithoutGlDelete();
    unlitShader_.invalidateWithoutGlDelete();
    resolveShader_.invalidateWithoutGlDelete();

    glResourcesReady_ = false;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        knownMeshSigs_.clear();
    }
    contextResetGeneration_.fetch_add(1, std::memory_order_release);
}

void StudioRenderer::ensureFramebuffers(int width, int height, float resScale, int qualityTier) {
    float clampedScale = std::clamp(resScale, 0.55f, 1.0f);
    int scaledW = std::max(1, static_cast<int>(std::round(width * clampedScale)));
    int scaledH = std::max(1, static_cast<int>(std::round(height * clampedScale)));

    GLint maxSamples = cachedMaxSamples_;
    int desiredSamples = (qualityTier == 2) ? 4 : (qualityTier == 1 ? 2 : 0);
    int targetSamples = (maxSamples >= 2 && desiredSamples >= 2) ? std::min(desiredSamples, maxSamples) : 0;

    // On low-battery/low-end tier with native resolution and no MSAA, render straight to swapchain FBO 0
    if (qualityTier == 0 && clampedScale >= 0.99f && targetSamples == 0) {
        if (offscreenAvailable_) {
            destroyFramebuffers();
        }
        return;
    }

    if (offscreenAvailable_ && scaledW == fboW_ && scaledH == fboH_ && targetSamples == fboSamples_) {
        return;
    }

    destroyFramebuffers();
    fboW_ = scaledW;
    fboH_ = scaledH;
    fboSamples_ = targetSamples;

    auto attachSingleSampleDepth = [&](GLuint fbo) -> bool {
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glGenRenderbuffers(1, &resolveDepthRb_);
        glBindRenderbuffer(GL_RENDERBUFFER, resolveDepthRb_);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, fboW_, fboH_);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, resolveDepthRb_);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
            return true;
        }
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, 0);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT16, fboW_, fboH_);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, resolveDepthRb_);
        return glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    };

    // Resolve texture FBO
    glGenFramebuffers(1, &resolveFbo_);
    glBindFramebuffer(GL_FRAMEBUFFER, resolveFbo_);

    glGenTextures(1, &resolveColorTex_);
    glBindTexture(GL_TEXTURE_2D, resolveColorTex_);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, fboW_, fboH_, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, resolveColorTex_, 0);

    if (fboSamples_ <= 1) {
        if (!attachSingleSampleDepth(resolveFbo_)) {
            LOGW("Resolve FBO incomplete, falling back to default swapchain FBO");
            destroyFramebuffers();
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            return;
        }
    } else if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
        LOGW("Resolve color FBO incomplete, falling back to default swapchain FBO");
        destroyFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        return;
    }

    if (fboSamples_ >= 2) {
        glGenFramebuffers(1, &msaaFbo_);
        glBindFramebuffer(GL_FRAMEBUFFER, msaaFbo_);

        glGenRenderbuffers(1, &msaaColorRb_);
        glBindRenderbuffer(GL_RENDERBUFFER, msaaColorRb_);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, fboSamples_, GL_RGBA8, fboW_, fboH_);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, msaaColorRb_);

        glGenRenderbuffers(1, &msaaDepthRb_);
        glBindRenderbuffer(GL_RENDERBUFFER, msaaDepthRb_);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, fboSamples_, GL_DEPTH24_STENCIL8, fboW_, fboH_);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, msaaDepthRb_);

        GLenum msaaStatus = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (msaaStatus != GL_FRAMEBUFFER_COMPLETE) {
            LOGW("MSAA FBO (%dx) incomplete (0x%x), disabling MSAA", fboSamples_, msaaStatus);
            glDeleteFramebuffers(1, &msaaFbo_); msaaFbo_ = 0;
            glDeleteRenderbuffers(1, &msaaColorRb_); msaaColorRb_ = 0;
            glDeleteRenderbuffers(1, &msaaDepthRb_); msaaDepthRb_ = 0;
            fboSamples_ = 0;

            if (!attachSingleSampleDepth(resolveFbo_)) {
                destroyFramebuffers();
                glBindFramebuffer(GL_FRAMEBUFFER, 0);
                return;
            }
        }
    }

    glBindRenderbuffer(GL_RENDERBUFFER, 0);
    glBindTexture(GL_TEXTURE_2D, 0);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    offscreenAvailable_ = true;
}

void StudioRenderer::destroyFramebuffers() {
    if (msaaFbo_) { glDeleteFramebuffers(1, &msaaFbo_); msaaFbo_ = 0; }
    if (msaaColorRb_) { glDeleteRenderbuffers(1, &msaaColorRb_); msaaColorRb_ = 0; }
    if (msaaDepthRb_) { glDeleteRenderbuffers(1, &msaaDepthRb_); msaaDepthRb_ = 0; }
    if (resolveFbo_) { glDeleteFramebuffers(1, &resolveFbo_); resolveFbo_ = 0; }
    if (resolveColorTex_) { glDeleteTextures(1, &resolveColorTex_); resolveColorTex_ = 0; }
    if (resolveDepthRb_) { glDeleteRenderbuffers(1, &resolveDepthRb_); resolveDepthRb_ = 0; }
    fboW_ = 0;
    fboH_ = 0;
    fboSamples_ = 0;
    offscreenAvailable_ = false;
}

void StudioRenderer::ensureShadowMap(int size) {
    if (shadowAvailable_ && shadowSize_ == size) return;
    destroyShadowMap();

    shadowSize_ = size;
    glGenFramebuffers(1, &shadowFbo_);
    glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo_);

    glGenTextures(1, &shadowTex_);
    glBindTexture(GL_TEXTURE_2D, shadowTex_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

    glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, shadowSize_, shadowSize_, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, nullptr);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, shadowTex_, 0);
    GLenum noneDraw = GL_NONE;
    glDrawBuffers(1, &noneDraw);
    glReadBuffer(GL_NONE);

    GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (status != GL_FRAMEBUFFER_COMPLETE) {
        // Fallback for GPUs that only support 16-bit depth renderable textures
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT16, shadowSize_, shadowSize_, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_SHORT, nullptr);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, shadowTex_, 0);
        status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    }

    glBindTexture(GL_TEXTURE_2D, 0);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);

    if (status == GL_FRAMEBUFFER_COMPLETE) {
        shadowAvailable_ = true;
    } else {
        LOGW("Shadow map FBO incomplete (0x%x), disabling shadows", status);
        destroyShadowMap();
    }
}

void StudioRenderer::destroyShadowMap() {
    if (shadowFbo_) { glDeleteFramebuffers(1, &shadowFbo_); shadowFbo_ = 0; }
    if (shadowTex_) { glDeleteTextures(1, &shadowTex_); shadowTex_ = 0; }
    shadowSize_ = 0;
    shadowAvailable_ = false;
    shadowDirty_ = true;
    lastShadowDist_ = -1.0;
}

void StudioRenderer::processPendingMeshes(size_t maxUploadsPerFrame, int cacheLimit) {
    std::vector<PendingMeshData> batch;
    bool moreRemaining = false;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        while (!pendingMeshes_.empty() && batch.size() < maxUploadsPerFrame) {
            batch.push_back(std::move(pendingMeshes_.front()));
            pendingMeshes_.pop_front();
        }
        moreRemaining = !pendingMeshes_.empty();
    }

    size_t safeLimit = static_cast<size_t>(std::max(cacheLimit, 32));
    if (!batch.empty()) {
        shadowDirty_ = true;
    }
    for (auto& mesh : batch) {
        meshCache_.upload(std::move(mesh), instanceVbo_, safeLimit);
    }

    std::vector<std::string> evicted;
    meshCache_.evictIfNeeded(safeLimit, &evicted);
    if (!evicted.empty() || moreRemaining) {
        std::lock_guard<std::mutex> lock(mutex_);
        for (const auto& sig : evicted) {
            knownMeshSigs_.erase(sig);
        }
        if (moreRemaining) {
            framePending_ = true;
        }
    }
}

void StudioRenderer::processPendingTextures(size_t maxUploadsPerFrame) {
    std::vector<PendingTextureData> batch;
    bool moreRemaining = false;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        while (!pendingTextures_.empty() && batch.size() < maxUploadsPerFrame) {
            batch.push_back(std::move(pendingTextures_.front()));
            pendingTextures_.pop_front();
        }
        moreRemaining = !pendingTextures_.empty();
    }
    for (const auto& tex : batch) {
        if (tex.texKey <= 0 || tex.width <= 0 || tex.height <= 0 || tex.rgbaPixels.empty()) continue;
        GLuint glTex = 0;
        auto it = gpuTextures_.find(tex.texKey);
        if (it != gpuTextures_.end() && it->second != 0) {
            glTex = it->second;
        } else {
            glGenTextures(1, &glTex);
            gpuTextures_[tex.texKey] = glTex;
        }
        glBindTexture(GL_TEXTURE_2D, glTex);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, tex.width, tex.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, tex.rgbaPixels.data());
        GLenum wrap = (tex.wrapMode == 1) ? GL_CLAMP_TO_EDGE : (tex.wrapMode == 2 ? GL_MIRRORED_REPEAT : GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap);
        if (tex.filterMode == 0) {
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        } else if (tex.filterMode == 2) {
            glGenerateMipmap(GL_TEXTURE_2D);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        } else {
            glGenerateMipmap(GL_TEXTURE_2D);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        }
    }
    glBindTexture(GL_TEXTURE_2D, 0);
    if (moreRemaining) {
        std::lock_guard<std::mutex> lock(mutex_);
        framePending_ = true;
    }
}

void StudioRenderer::bindBatchPbrUniforms(const RenderBatchCommand& batch, int32_t doubleSidedOverride) {
    glUniform4f(pbrBaseColorLoc_, batch.baseColorR, batch.baseColorG, batch.baseColorB, batch.alpha);
    glUniform1f(pbrMetallicLoc_, batch.metallic);
    glUniform1f(pbrRoughnessLoc_, batch.roughness);
    glUniform3f(pbrEmissionLoc_, batch.emissionR, batch.emissionG, batch.emissionB);
    glUniform1f(pbrUseVcLoc_, batch.useVertexColor);
    glUniform1i(pbrDoubleSidedLoc_, doubleSidedOverride);
    glUniform1i(pbrWorkflowModeLoc_, batch.workflowMode);
    glUniform1i(pbrAlphaModeLoc_, batch.alphaMode);
    glUniform1f(pbrAlphaCutoffLoc_, batch.alphaCutoff);
    glUniform1f(pbrNormalScaleLoc_, batch.normalScale);
    glUniform1f(pbrAoStrengthLoc_, batch.aoStrength);
    glUniform1f(pbrClearcoatLoc_, batch.clearcoat);
    glUniform1f(pbrClearcoatRoughLoc_, batch.clearcoatRoughness);
    glUniform1f(pbrSheenLoc_, batch.sheen);
    glUniform1f(pbrIorLoc_, batch.ior);
    glUniform1f(pbrTransmissionLoc_, batch.transmission);
    glUniform1f(pbrSpecularFactorLoc_, batch.specularFactor);
    glUniform3f(pbrSpecularTintLoc_, batch.specularTintR, batch.specularTintG, batch.specularTintB);
    glUniform1f(pbrGlossinessLoc_, batch.glossiness);
    glUniform1f(pbrHeightScaleLoc_, batch.heightScale);
    if (pbrDispScaleLoc_ >= 0) {
        glUniform1f(pbrDispScaleLoc_, batch.displacementStrength);
    }
    glUniform4f(pbrUvTransformLoc_, batch.uvScaleU, batch.uvScaleV, batch.uvOffsetU, batch.uvOffsetV);
    glUniform1f(pbrUvRotLoc_, batch.uvRotationRad);

    auto bindSlot = [&](int unit, GLint hasLoc, GLint samplerLoc, int32_t key) {
        if (hasLoc < 0 || samplerLoc < 0) return;
        if (unit >= maxFragTexUnits_ || key <= 0) {
            glUniform1i(hasLoc, 0);
            return;
        }
        auto it = gpuTextures_.find(key);
        if (it != gpuTextures_.end() && it->second != 0) {
            glActiveTexture(GL_TEXTURE0 + unit);
            glBindTexture(GL_TEXTURE_2D, it->second);
            glUniform1i(hasLoc, 1);
        } else {
            glUniform1i(hasLoc, 0);
        }
    };
    bindSlot(1, pbrHasAlbedoLoc_, pbrAlbedoTexLoc_, batch.albedoTexKey);
    bindSlot(2, pbrHasNormalLoc_, pbrNormalTexLoc_, batch.normalTexKey);
    bindSlot(3, pbrHasRoughLoc_, pbrRoughTexLoc_, batch.roughnessTexKey);
    bindSlot(4, pbrHasMetalLoc_, pbrMetalTexLoc_, batch.metallicTexKey);
    bindSlot(5, pbrHasAoLoc_, pbrAoTexLoc_, batch.aoTexKey);
    bindSlot(6, pbrHasEmissiveLoc_, pbrEmissiveTexLoc_, batch.emissiveTexKey);
    bindSlot(7, pbrHasOpacityLoc_, pbrOpacityTexLoc_, batch.opacityTexKey);
    bindSlot(8, pbrHasHeightLoc_, pbrHeightTexLoc_, batch.heightTexKey);
    if (maxVertTexUnits_ > 0 && pbrHasDispLoc_ >= 0 && pbrDispTexLoc_ >= 0) {
        bindSlot(9, pbrHasDispLoc_, pbrDispTexLoc_, batch.displacementTexKey);
    } else if (pbrHasDispLoc_ >= 0) {
        glUniform1i(pbrHasDispLoc_, 0);
    }
    bindSlot(10, pbrHasSpecularLoc_, pbrSpecularTexLoc_, batch.specularTexKey);
    bindSlot(11, pbrHasClearcoatLoc_, pbrClearcoatTexLoc_, batch.clearcoatTexKey);
    glActiveTexture(GL_TEXTURE0);
}

void StudioRenderer::uploadInstanceMatrices(const float* data, int32_t instanceCount) {
    if (!data || instanceCount <= 0) return;
    if (data == lastInstanceDataPtr_ && instanceCount == lastInstanceCount_) return;
    lastInstanceDataPtr_ = data;
    lastInstanceCount_ = instanceCount;

    const size_t neededFloats = static_cast<size_t>(instanceCount) * 16;
    glBindBuffer(GL_ARRAY_BUFFER, instanceVbo_);
    if (neededFloats > instanceVboCapacityFloats_) {
        const size_t grown = std::max(neededFloats, instanceVboCapacityFloats_ * 2);
        glBufferData(
            GL_ARRAY_BUFFER,
            static_cast<GLsizeiptr>(grown * sizeof(float)),
            nullptr,
            GL_STREAM_DRAW
        );
        instanceVboCapacityFloats_ = grown;
    }
    glBufferSubData(
        GL_ARRAY_BUFFER,
        0,
        static_cast<GLsizeiptr>(neededFloats * sizeof(float)),
        data
    );
}

void StudioRenderer::updateGridGeometry(const RenderFramePacket& frame) {
    double step = computeGridStep(frame.cameraDistance);
    float snapX = static_cast<float>(std::floor(frame.cameraTargetWorldX / step) * step - frame.originX);
    float snapZ = static_cast<float>(std::floor(frame.cameraTargetWorldZ / step) * step - frame.originZ);
    float yPlane = static_cast<float>(-frame.originY);
    float halfSpan = static_cast<float>(kGridRange * step);

    bool changed = (lastGridStep_ != step) ||
        std::fabs(lastGridSnapX_ - snapX) > 1e-4f ||
        std::fabs(lastGridSnapZ_ - snapZ) > 1e-4f ||
        std::fabs(lastGridYPlane_ - yPlane) > 1e-4f;

    if (!changed) return;

    lastGridStep_ = step;
    lastGridSnapX_ = snapX;
    lastGridSnapZ_ = snapZ;
    lastGridYPlane_ = yPlane;

    float invHalfSpan = 1.0f / std::max(halfSpan, 0.001f);
    int vIdx = 0;

    auto pushSeg = [&](float x0, float z0, float x1, float z1, uint8_t cByte, float baseA) {
        uint8_t a0 = fadeGridAlpha(x0 - snapX, z0 - snapZ, invHalfSpan, baseA);
        uint8_t a1 = fadeGridAlpha(x1 - snapX, z1 - snapZ, invHalfSpan, baseA);
        size_t pBase = static_cast<size_t>(vIdx) * 3;
        gridPosScratch_[pBase] = x0;     gridPosScratch_[pBase + 1] = yPlane; gridPosScratch_[pBase + 2] = z0;
        gridPosScratch_[pBase + 3] = x1; gridPosScratch_[pBase + 4] = yPlane; gridPosScratch_[pBase + 5] = z1;
        size_t cBase = static_cast<size_t>(vIdx) * 4;
        gridColScratch_[cBase] = cByte;     gridColScratch_[cBase + 1] = cByte; gridColScratch_[cBase + 2] = cByte; gridColScratch_[cBase + 3] = a0;
        gridColScratch_[cBase + 4] = cByte; gridColScratch_[cBase + 5] = cByte; gridColScratch_[cBase + 6] = cByte; gridColScratch_[cBase + 7] = a1;
        vIdx += 2;
    };

    const uint8_t minorByte = 0x48;
    const uint8_t majorByte = 0x5E;
    long long baseIdxX = static_cast<long long>(std::floor(frame.cameraTargetWorldX / step));
    long long baseIdxZ = static_cast<long long>(std::floor(frame.cameraTargetWorldZ / step));

    for (int i = -kGridRange; i <= kGridRange; ++i) {
        float off = static_cast<float>(i * step);
        bool isMajorX = ((baseIdxX + i) % 5LL) == 0LL;
        bool isMajorZ = ((baseIdxZ + i) % 5LL) == 0LL;

        float gx = snapX + off;
        uint8_t cxByte = isMajorX ? majorByte : minorByte;
        float ax = isMajorX ? 0.72f : 0.40f;
        for (int s = 0; s < kGridSegmentsPerLine; ++s) {
            float f0 = -1.0f + 2.0f * s / kGridSegmentsPerLine;
            float f1 = -1.0f + 2.0f * (s + 1) / kGridSegmentsPerLine;
            pushSeg(gx, snapZ + f0 * halfSpan, gx, snapZ + f1 * halfSpan, cxByte, ax);
        }

        float gz = snapZ + off;
        uint8_t czByte = isMajorZ ? majorByte : minorByte;
        float az = isMajorZ ? 0.72f : 0.40f;
        for (int s = 0; s < kGridSegmentsPerLine; ++s) {
            float f0 = -1.0f + 2.0f * s / kGridSegmentsPerLine;
            float f1 = -1.0f + 2.0f * (s + 1) / kGridSegmentsPerLine;
            pushSeg(snapX + f0 * halfSpan, gz, snapX + f1 * halfSpan, gz, czByte, az);
        }
    }

    while (vIdx < kGridMaxVerts) {
        size_t pBase = static_cast<size_t>(vIdx) * 3;
        gridPosScratch_[pBase] = snapX; gridPosScratch_[pBase + 1] = yPlane; gridPosScratch_[pBase + 2] = snapZ;
        size_t cBase = static_cast<size_t>(vIdx) * 4;
        gridColScratch_[cBase] = 0; gridColScratch_[cBase + 1] = 0; gridColScratch_[cBase + 2] = 0; gridColScratch_[cBase + 3] = 0;
        vIdx++;
    }

    glBindBuffer(GL_ARRAY_BUFFER, gridPosVbo_);
    glBufferSubData(GL_ARRAY_BUFFER, 0, static_cast<GLsizeiptr>(gridPosScratch_.size() * sizeof(float)), gridPosScratch_.data());
    glBindBuffer(GL_ARRAY_BUFFER, gridColVbo_);
    glBufferSubData(GL_ARRAY_BUFFER, 0, static_cast<GLsizeiptr>(gridColScratch_.size() * sizeof(uint8_t)), gridColScratch_.data());
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}

void StudioRenderer::updateAxesGeometry(const RenderFramePacket& frame) {
    double step = computeGridStep(frame.cameraDistance);
    float snapX = static_cast<float>(std::floor(frame.cameraTargetWorldX / step) * step - frame.originX);
    float snapZ = static_cast<float>(std::floor(frame.cameraTargetWorldZ / step) * step - frame.originZ);
    float yPlane = static_cast<float>(-frame.originY);
    float halfSpan = static_cast<float>(kGridRange * step);
    float span = halfSpan * 0.95f;

    bool changed = std::fabs(lastAxesSnapX_ - snapX) > 1e-4f ||
        std::fabs(lastAxesSnapZ_ - snapZ) > 1e-4f ||
        std::fabs(lastAxesYPlane_ - yPlane) > 1e-4f ||
        lastAxesOriginX_ != frame.originX ||
        lastAxesOriginZ_ != frame.originZ ||
        std::fabs(lastAxesSpan_ - span) > 1e-4f;

    if (!changed) return;

    lastAxesSnapX_ = snapX;
    lastAxesSnapZ_ = snapZ;
    lastAxesYPlane_ = yPlane;
    lastAxesOriginX_ = frame.originX;
    lastAxesOriginZ_ = frame.originZ;
    lastAxesSpan_ = span;

    float worldZ0 = static_cast<float>(-frame.originZ);
    float worldX0 = static_cast<float>(-frame.originX);
    int vIdx = 0;

    auto pushAxis = [&](float x0, float z0, float x1, float z1, uint8_t r, uint8_t g, uint8_t b, uint8_t a0, uint8_t a1) {
        size_t pBase = static_cast<size_t>(vIdx) * 3;
        axesPosScratch_[pBase] = x0;     axesPosScratch_[pBase + 1] = yPlane + 0.002f; axesPosScratch_[pBase + 2] = z0;
        axesPosScratch_[pBase + 3] = x1; axesPosScratch_[pBase + 4] = yPlane + 0.002f; axesPosScratch_[pBase + 5] = z1;
        size_t cBase = static_cast<size_t>(vIdx) * 4;
        axesColScratch_[cBase] = r;     axesColScratch_[cBase + 1] = g; axesColScratch_[cBase + 2] = b; axesColScratch_[cBase + 3] = a0;
        axesColScratch_[cBase + 4] = r; axesColScratch_[cBase + 5] = g; axesColScratch_[cBase + 6] = b; axesColScratch_[cBase + 7] = a1;
        vIdx += 2;
    };

    if (std::fabs(worldZ0 - snapZ) < halfSpan) {
        pushAxis(snapX - span, worldZ0, snapX, worldZ0, 0xE6, 0x4D, 0x4D, 0x00, 0xD9);
        pushAxis(snapX, worldZ0, snapX + span, worldZ0, 0xE6, 0x4D, 0x4D, 0xD9, 0x00);
    }
    if (std::fabs(worldX0 - snapX) < halfSpan) {
        pushAxis(worldX0, snapZ - span, worldX0, snapZ, 0x47, 0x8F, 0xF2, 0x00, 0xD9);
        pushAxis(worldX0, snapZ, worldX0, snapZ + span, 0x47, 0x8F, 0xF2, 0xD9, 0x00);
    }
    while (vIdx < 8) {
        size_t pBase = static_cast<size_t>(vIdx) * 3;
        axesPosScratch_[pBase] = snapX; axesPosScratch_[pBase + 1] = yPlane; axesPosScratch_[pBase + 2] = snapZ;
        size_t cBase = static_cast<size_t>(vIdx) * 4;
        axesColScratch_[cBase] = 0; axesColScratch_[cBase + 1] = 0; axesColScratch_[cBase + 2] = 0; axesColScratch_[cBase + 3] = 0;
        vIdx++;
    }

    glBindBuffer(GL_ARRAY_BUFFER, axesPosVbo_);
    glBufferSubData(GL_ARRAY_BUFFER, 0, sizeof(axesPosScratch_), axesPosScratch_);
    glBindBuffer(GL_ARRAY_BUFFER, axesColVbo_);
    glBufferSubData(GL_ARRAY_BUFFER, 0, sizeof(axesColScratch_), axesColScratch_);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}

void StudioRenderer::renderFrameInternal(const RenderFramePacket& frame) {
    lastInstanceDataPtr_ = nullptr;
    lastInstanceCount_ = 0;

    // 1. Determine shadow pass eligibility (RENDERED_PREVIEW or HIGH quality non-wireframe/xray)
    bool wantShadows = (frame.displayMode == 3) ||
        (frame.qualityTier == 2 && frame.displayMode != 0 && frame.displayMode != 4);

    Mat4 lightSpaceMatrix = Mat4::identity();
    if (wantShadows) {
        int desiredShadowRes = (frame.qualityTier == 2) ? 1536 : 1024;
        ensureShadowMap(desiredShadowRes);
    }
    bool shadowsActive = wantShadows && shadowAvailable_;

    int cullModeState = -1; // 0=disabled, 1=front, 2=back
    GLuint lastBoundVao = 0;

    if (shadowsActive) {
        Vec3 keyDir = Vec3(frame.keyLightDir[0], frame.keyLightDir[1], frame.keyLightDir[2]).normalized();
        Vec3 focus(frame.cameraTargetRel[0], frame.cameraTargetRel[1], frame.cameraTargetRel[2]);
        bool needShadowPass = shadowDirty_ || (lastShadowDist_ <= 0.0);
        if (!needShadowPass) {
            double distRatio = std::fabs(frame.cameraDistance - lastShadowDist_) / std::max(lastShadowDist_, 1.0);
            float dfx = focus.x - lastShadowTargetRel_[0];
            float dfy = focus.y - lastShadowTargetRel_[1];
            float dfz = focus.z - lastShadowTargetRel_[2];
            float focusDeltaSq = dfx * dfx + dfy * dfy + dfz * dfz;
            float focusThresh = static_cast<float>(std::max(0.5, frame.cameraDistance * 0.12));
            float dkx = keyDir.x - lastShadowKeyDir_.x;
            float dky = keyDir.y - lastShadowKeyDir_.y;
            float dkz = keyDir.z - lastShadowKeyDir_.z;
            if (distRatio > 0.22 || focusDeltaSq > focusThresh * focusThresh || (dkx * dkx + dky * dky + dkz * dkz) > 1e-4f) {
                needShadowPass = true;
            }
        }

        if (needShadowPass) {
            float radius = static_cast<float>(std::clamp(frame.cameraDistance * 1.4, 8.0, 220.0));
            Vec3 lightPos = focus - keyDir * (radius * 2.0f);
            Vec3 up = (std::fabs(keyDir.y) > 0.95f) ? Vec3(0.0f, 0.0f, 1.0f) : Vec3(0.0f, 1.0f, 0.0f);
            Mat4 lightView = Mat4::lookAt(lightPos, focus, up);
            Mat4 lightProj = Mat4::ortho(-radius, radius, -radius, radius, 0.5f, radius * 4.5f);
            cachedLightSpaceMatrix_ = Mat4::multiply(lightProj, lightView);
            lastShadowDist_ = frame.cameraDistance;
            lastShadowTargetRel_[0] = focus.x;
            lastShadowTargetRel_[1] = focus.y;
            lastShadowTargetRel_[2] = focus.z;
            lastShadowKeyDir_ = keyDir;
            shadowDirty_ = false;

            glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo_);
            glViewport(0, 0, shadowSize_, shadowSize_);
            glEnable(GL_DEPTH_TEST);
            glDepthMask(GL_TRUE);
            glDisable(GL_BLEND);
            glClear(GL_DEPTH_BUFFER_BIT);

            glEnable(GL_CULL_FACE);
            glCullFace(GL_FRONT);
            cullModeState = 1;
            glEnable(GL_POLYGON_OFFSET_FILL);
            glPolygonOffset(2.0f, 4.0f);

            shadowShader_.use();
            glUniformMatrix4fv(shadowLightSpaceLoc_, 1, GL_FALSE, cachedLightSpaceMatrix_.m);

            for (const auto& batch : frame.batches) {
                if (!batch.drawTriangles || !batch.castShadows || batch.isTransparent || batch.instanceCount <= 0) continue;
                GpuMesh* mesh = meshCache_.find(batch.meshSignature);
                if (!mesh || mesh->triVao == 0 || mesh->triIndexCount <= 0) continue;
                if (batch.matrixFloatOffset + static_cast<size_t>(batch.instanceCount) * 16 > frame.instanceMatrices.size()) continue;

                int desiredCull = batch.doubleSided ? 0 : 1;
                if (desiredCull != cullModeState) {
                    if (desiredCull == 0) {
                        glDisable(GL_CULL_FACE);
                    } else {
                        if (cullModeState == 0) glEnable(GL_CULL_FACE);
                        glCullFace(GL_FRONT);
                    }
                    cullModeState = desiredCull;
                }
                uploadInstanceMatrices(frame.instanceMatrices.data() + batch.matrixFloatOffset, batch.instanceCount);
                if (lastBoundVao != mesh->triVao) {
                    glBindVertexArray(mesh->triVao);
                    lastBoundVao = mesh->triVao;
                }
                GLsizei drawCount = (batch.triDrawCount > 0) ? std::min(batch.triDrawCount, mesh->triIndexCount - batch.triStartIndex) : mesh->triIndexCount;
                if (drawCount > 0 && batch.triStartIndex >= 0 && batch.triStartIndex < mesh->triIndexCount) {
                    const void* indexOffset = reinterpret_cast<const void*>(static_cast<uintptr_t>(batch.triStartIndex) * sizeof(uint16_t));
                    glDrawElementsInstanced(GL_TRIANGLES, drawCount, GL_UNSIGNED_SHORT, indexOffset, batch.instanceCount);
                }
            }

            glDisable(GL_POLYGON_OFFSET_FILL);
            glCullFace(GL_BACK);
            glBindVertexArray(0);
            lastBoundVao = 0;
            cullModeState = -1;
        }
        lightSpaceMatrix = cachedLightSpaceMatrix_;
    }

    // 2. Bind target scene framebuffer (MSAA FBO -> Resolve FBO -> Default Swapchain)
    int sceneW = offscreenAvailable_ ? fboW_ : gl_.width();
    int sceneH = offscreenAvailable_ ? fboH_ : gl_.height();
    GLuint targetFbo = 0;
    if (offscreenAvailable_) {
        targetFbo = (msaaFbo_ != 0) ? msaaFbo_ : resolveFbo_;
    }

    glBindFramebuffer(GL_FRAMEBUFFER, targetFbo);
    glViewport(0, 0, sceneW, sceneH);
    glClearColor(frame.bgR, frame.bgG, frame.bgB, 1.0f);
    glDepthMask(GL_TRUE);
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);

    // 3. Pass A: Opaque PBR Meshes
    glEnable(GL_DEPTH_TEST);
    glDepthFunc(GL_LEQUAL);
    glDisable(GL_BLEND);
    glEnable(GL_POLYGON_OFFSET_FILL);
    glPolygonOffset(1.0f, 1.0f);

    pbrShader_.use();
    glUniformMatrix4fv(pbrViewLoc_, 1, GL_FALSE, frame.viewMatrix);
    glUniformMatrix4fv(pbrProjLoc_, 1, GL_FALSE, frame.projMatrix);
    glUniformMatrix4fv(pbrLightSpaceLoc_, 1, GL_FALSE, lightSpaceMatrix.m);
    glUniform3fv(pbrCamPosLoc_, 1, frame.cameraEyeRel);

    glUniform3fv(pbrKeyDirLoc_, 1, frame.keyLightDir);
    glUniform3f(pbrKeyColLoc_, 2.85f, 2.79f, 2.70f);
    glUniform3f(pbrFillDirLoc_, 0.72f, -0.34f, 0.60f);
    glUniform3f(pbrFillColLoc_, 0.92f, 0.99f, 1.12f);
    glUniform3f(pbrRimDirLoc_, -0.25f, -0.45f, 0.85f);
    glUniform3f(pbrRimColLoc_, 0.85f, 0.88f, 0.96f);
    glUniform1f(pbrAmbientLoc_, std::clamp(frame.ambientStrength, 0.1f, 1.5f));

    if (shadowsActive) {
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, shadowTex_);
        glUniform1i(pbrShadowsEnabledLoc_, 1);
        float texel = 1.0f / static_cast<float>(std::max(1, shadowSize_));
        glUniform2f(pbrShadowTexelLoc_, texel, texel);
    } else {
        glUniform1i(pbrShadowsEnabledLoc_, 0);
    }
    glUniform1i(pbrPreviewChannelLoc_, frame.materialPreviewChannel);
    if (pbrQualityTierLoc_ >= 0) {
        glUniform1i(pbrQualityTierLoc_, frame.qualityTier);
    }

    cullModeState = -1;
    lastBoundVao = 0;
    for (const auto& batch : frame.batches) {
        if (!batch.drawTriangles || batch.isTransparent || batch.instanceCount <= 0) continue;
        GpuMesh* mesh = meshCache_.find(batch.meshSignature);
        if (!mesh || mesh->triVao == 0 || mesh->triIndexCount <= 0) continue;
        if (batch.matrixFloatOffset + static_cast<size_t>(batch.instanceCount) * 16 > frame.instanceMatrices.size()) continue;

        int desiredCull = batch.doubleSided ? 0 : 2;
        if (desiredCull != cullModeState) {
            if (desiredCull == 0) {
                glDisable(GL_CULL_FACE);
            } else {
                if (cullModeState == 0 || cullModeState == -1) glEnable(GL_CULL_FACE);
                glCullFace(GL_BACK);
            }
            cullModeState = desiredCull;
        }

        bindBatchPbrUniforms(batch, batch.doubleSided ? 1 : 0);

        uploadInstanceMatrices(frame.instanceMatrices.data() + batch.matrixFloatOffset, batch.instanceCount);
        if (lastBoundVao != mesh->triVao) {
            glBindVertexArray(mesh->triVao);
            lastBoundVao = mesh->triVao;
        }
        GLsizei drawCount = (batch.triDrawCount > 0) ? std::min(batch.triDrawCount, mesh->triIndexCount - batch.triStartIndex) : mesh->triIndexCount;
        if (drawCount > 0 && batch.triStartIndex >= 0 && batch.triStartIndex < mesh->triIndexCount) {
            const void* indexOffset = reinterpret_cast<const void*>(static_cast<uintptr_t>(batch.triStartIndex) * sizeof(uint16_t));
            glDrawElementsInstanced(GL_TRIANGLES, drawCount, GL_UNSIGNED_SHORT, indexOffset, batch.instanceCount);
        }
    }
    glDisable(GL_POLYGON_OFFSET_FILL);
    if (cullModeState != 0) glDisable(GL_CULL_FACE);
    lastBoundVao = 0;

    // 4. Pass B: Dynamic Floor Grid & World Ground Axes (depth-tested, depth-write off, alpha blended)
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    glDepthMask(GL_FALSE);

    unlitShader_.use();
    glUniformMatrix4fv(unlitViewLoc_, 1, GL_FALSE, frame.viewMatrix);
    glUniformMatrix4fv(unlitProjLoc_, 1, GL_FALSE, frame.projMatrix);
    Mat4 identity = Mat4::identity();
    glUniformMatrix4fv(unlitModelLoc_, 1, GL_FALSE, identity.m);
    glUniform1i(unlitUseInstLoc_, 0);
    glUniform4f(unlitTintLoc_, 1.0f, 1.0f, 1.0f, 1.0f);
    glUniform1f(unlitUseVcLoc_, 1.0f);
    glUniform1f(unlitPointSizeLoc_, 1.0f);
    glLineWidth(1.5f);

    if (frame.showGrid) {
        updateGridGeometry(frame);
        glBindVertexArray(gridVao_);
        glDrawArrays(GL_LINES, 0, kGridMaxVerts);
    }

    if (frame.showAxes) {
        updateAxesGeometry(frame);
        glLineWidth(2.0f);
        glBindVertexArray(axesVao_);
        glDrawArrays(GL_LINES, 0, 8);
    }

    // 5. Pass C: Transparent / X-Ray PBR Meshes
    pbrShader_.use();
    glUniform1i(pbrShadowsEnabledLoc_, 0);
    glUniform1i(pbrPreviewChannelLoc_, frame.materialPreviewChannel);
    if (pbrQualityTierLoc_ >= 0) {
        glUniform1i(pbrQualityTierLoc_, frame.qualityTier);
    }
    lastBoundVao = 0;
    for (const auto& batch : frame.batches) {
        if (!batch.drawTriangles || !batch.isTransparent || batch.instanceCount <= 0) continue;
        GpuMesh* mesh = meshCache_.find(batch.meshSignature);
        if (!mesh || mesh->triVao == 0 || mesh->triIndexCount <= 0) continue;
        if (batch.matrixFloatOffset + static_cast<size_t>(batch.instanceCount) * 16 > frame.instanceMatrices.size()) continue;

        bindBatchPbrUniforms(batch, 1);

        uploadInstanceMatrices(frame.instanceMatrices.data() + batch.matrixFloatOffset, batch.instanceCount);
        if (lastBoundVao != mesh->triVao) {
            glBindVertexArray(mesh->triVao);
            lastBoundVao = mesh->triVao;
        }
        GLsizei drawCount = (batch.triDrawCount > 0) ? std::min(batch.triDrawCount, mesh->triIndexCount - batch.triStartIndex) : mesh->triIndexCount;
        if (drawCount > 0 && batch.triStartIndex >= 0 && batch.triStartIndex < mesh->triIndexCount) {
            const void* indexOffset = reinterpret_cast<const void*>(static_cast<uintptr_t>(batch.triStartIndex) * sizeof(uint16_t));
            glDrawElementsInstanced(GL_TRIANGLES, drawCount, GL_UNSIGNED_SHORT, indexOffset, batch.instanceCount);
        }
    }

    // 6. Pass D: Wireframe / Selection Outlines & Normals Overlays
    unlitShader_.use();
    glUniform1i(unlitUseInstLoc_, 1);
    glLineWidth(1.5f);

    lastBoundVao = 0;
    float lastWireR = -1.0f, lastWireG = -1.0f, lastWireB = -1.0f, lastWireA = -1.0f;
    float lastUnlitUseVc = -1.0f;
    for (const auto& batch : frame.batches) {
        if (!batch.drawWire || batch.instanceCount <= 0) continue;
        GpuMesh* mesh = meshCache_.find(batch.meshSignature);
        if (!mesh || mesh->wireVao == 0 || mesh->wireIndexCount <= 0) continue;
        if (batch.matrixFloatOffset + static_cast<size_t>(batch.instanceCount) * 16 > frame.instanceMatrices.size()) continue;

        if (batch.wireR != lastWireR || batch.wireG != lastWireG || batch.wireB != lastWireB || batch.wireA != lastWireA) {
            glUniform4f(unlitTintLoc_, batch.wireR, batch.wireG, batch.wireB, batch.wireA);
            lastWireR = batch.wireR; lastWireG = batch.wireG; lastWireB = batch.wireB; lastWireA = batch.wireA;
        }
        if (lastUnlitUseVc != 0.0f) {
            glUniform1f(unlitUseVcLoc_, 0.0f);
            lastUnlitUseVc = 0.0f;
        }
        uploadInstanceMatrices(frame.instanceMatrices.data() + batch.matrixFloatOffset, batch.instanceCount);
        if (lastBoundVao != mesh->wireVao) {
            glBindVertexArray(mesh->wireVao);
            lastBoundVao = mesh->wireVao;
        }
        glDrawElementsInstanced(GL_LINES, mesh->wireIndexCount, GL_UNSIGNED_SHORT, nullptr, batch.instanceCount);
    }

    for (const auto& batch : frame.batches) {
        if (!batch.drawNormals || batch.instanceCount <= 0) continue;
        GpuMesh* mesh = meshCache_.find(batch.meshSignature);
        if (!mesh || !meshCache_.ensureNormalsVao(*mesh, instanceVbo_)) continue;
        if (mesh->normVao == 0 || mesh->normIndexCount <= 0) continue;
        if (batch.matrixFloatOffset + static_cast<size_t>(batch.instanceCount) * 16 > frame.instanceMatrices.size()) continue;

        if (lastWireR != 1.0f || lastWireG != 1.0f || lastWireB != 1.0f || lastWireA != 1.0f) {
            glUniform4f(unlitTintLoc_, 1.0f, 1.0f, 1.0f, 1.0f);
            lastWireR = 1.0f; lastWireG = 1.0f; lastWireB = 1.0f; lastWireA = 1.0f;
        }
        if (lastUnlitUseVc != 1.0f) {
            glUniform1f(unlitUseVcLoc_, 1.0f);
            lastUnlitUseVc = 1.0f;
        }
        uploadInstanceMatrices(frame.instanceMatrices.data() + batch.matrixFloatOffset, batch.instanceCount);
        if (lastBoundVao != mesh->normVao) {
            glBindVertexArray(mesh->normVao);
            lastBoundVao = mesh->normVao;
        }
        glDrawElementsInstanced(GL_LINES, mesh->normIndexCount, GL_UNSIGNED_SHORT, nullptr, batch.instanceCount);
    }

    // 7. Pass E: Edit-Mode Vertex Points & Pivot Gizmo (rendered cleanly without depth occlusion)
    glDisable(GL_DEPTH_TEST);
    glUniform1f(unlitPointSizeLoc_, 9.0f);
    for (const auto& batch : frame.batches) {
        if (!batch.drawPoints || batch.instanceCount <= 0) continue;
        GpuMesh* mesh = meshCache_.find(batch.meshSignature);
        if (!mesh || !meshCache_.ensurePointVao(*mesh, instanceVbo_)) continue;
        if (mesh->pointVao == 0 || mesh->pointIndexCount <= 0) continue;
        if (batch.matrixFloatOffset + static_cast<size_t>(batch.instanceCount) * 16 > frame.instanceMatrices.size()) continue;

        if (lastWireR != 0.96f || lastWireG != 0.62f || lastWireB != 0.04f || lastWireA != 1.0f) {
            glUniform4f(unlitTintLoc_, 0.96f, 0.62f, 0.04f, 1.0f);
            lastWireR = 0.96f; lastWireG = 0.62f; lastWireB = 0.04f; lastWireA = 1.0f;
        }
        if (lastUnlitUseVc != 0.0f) {
            glUniform1f(unlitUseVcLoc_, 0.0f);
            lastUnlitUseVc = 0.0f;
        }
        uploadInstanceMatrices(frame.instanceMatrices.data() + batch.matrixFloatOffset, batch.instanceCount);
        if (lastBoundVao != mesh->pointVao) {
            glBindVertexArray(mesh->pointVao);
            lastBoundVao = mesh->pointVao;
        }
        glDrawElementsInstanced(GL_POINTS, mesh->pointIndexCount, GL_UNSIGNED_SHORT, nullptr, batch.instanceCount);
    }

    if (frame.showGizmo) {
        Mat4 gizmoMat = Mat4::identity();
        gizmoMat.m[0] = frame.gizmoScale;
        gizmoMat.m[5] = frame.gizmoScale;
        gizmoMat.m[10] = frame.gizmoScale;
        gizmoMat.m[12] = frame.gizmoPos[0];
        gizmoMat.m[13] = frame.gizmoPos[1];
        gizmoMat.m[14] = frame.gizmoPos[2];

        glUniformMatrix4fv(unlitModelLoc_, 1, GL_FALSE, gizmoMat.m);
        glUniform1i(unlitUseInstLoc_, 0);
        glUniform4f(unlitTintLoc_, 1.0f, 1.0f, 1.0f, 1.0f);
        glUniform1f(unlitUseVcLoc_, 1.0f);
        glLineWidth(2.5f);
        glBindVertexArray(gizmoVao_);
        glDrawArrays(GL_LINES, 0, 6);
    }

    glBindVertexArray(0);
    glDepthMask(GL_TRUE);
    glDisable(GL_BLEND);

    // 8. Resolve MSAA FBO + FXAA Upscale to Swapchain Framebuffer 0
    if (offscreenAvailable_) {
        if (msaaFbo_ != 0) {
            glBindFramebuffer(GL_READ_FRAMEBUFFER, msaaFbo_);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, resolveFbo_);
            glBlitFramebuffer(0, 0, fboW_, fboH_, 0, 0, fboW_, fboH_, GL_COLOR_BUFFER_BIT, GL_NEAREST);
            const GLenum invalidateAtt[] = { GL_COLOR_ATTACHMENT0, GL_DEPTH_ATTACHMENT };
            glInvalidateFramebuffer(GL_READ_FRAMEBUFFER, 2, invalidateAtt);
        }

        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, gl_.width(), gl_.height());
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_BLEND);

        resolveShader_.use();
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, resolveColorTex_);
        glUniform1i(resolveTexLoc_, 0);
        glUniform2f(resolveTexelLoc_, 1.0f / static_cast<float>(fboW_), 1.0f / static_cast<float>(fboH_));
        glUniform1i(resolveFxaaLoc_, (frame.qualityTier != 0) ? 1 : 0);

        glBindVertexArray(quadVao_);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glBindVertexArray(0);
        glBindTexture(GL_TEXTURE_2D, 0);
    }
}

} // namespace heaven
