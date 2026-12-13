#pragma once

#include "config/AppIdentity.hpp"

#include <cstdint>

struct ANativeWindow;

namespace heaven::platform::android::native {

/**
 * Android-specific native surface & window adapter contract.
 * Keeps Android NDK types strictly isolated under platform/android/native/
 * while core/ remains 100% platform-agnostic.
 */
struct AndroidSurfaceDescriptor {
    ANativeWindow* window{nullptr};
    std::int32_t widthPx{0};
    std::int32_t heightPx{0};
    float densityScale{1.0f};
};

inline constexpr heaven::core::config::TargetPlatform kPlatformTarget =
    heaven::core::config::TargetPlatform::Android;

} // namespace heaven::platform::android::native
