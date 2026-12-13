// Shared GLSL utility definitions for HEAVEN EDITOR STUDIO graphics pipelines.
// Designed for OpenGL ES 3.0+ (Android/iOS) and desktop OpenGL / Vulkan GLSL compilation.

#ifndef HEAVEN_STUDIO_COMMON_GLSL
#define HEAVEN_STUDIO_COMMON_GLSL

const float HEAVEN_PI = 3.14159265359;

vec3 heavenLinearToSrgb(vec3 linearColor) {
    vec3 clamped = clamp(linearColor, 0.0, 1.0);
    return pow(clamped, vec3(1.0 / 2.2));
}

vec3 heavenSrgbToLinear(vec3 srgbColor) {
    vec3 clamped = clamp(srgbColor, 0.0, 1.0);
    return pow(clamped, vec3(2.2));
}

float heavenLuminance(vec3 linearColor) {
    return dot(linearColor, vec3(0.2126, 0.7152, 0.0722));
}

#endif // HEAVEN_STUDIO_COMMON_GLSL
