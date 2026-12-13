#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace heaven::modules::video {

enum class StabilizationStatus : std::uint8_t {
    Disabled = 0,
    FoundationReady = 1
};

enum class FrameInterpolationMode : std::uint8_t {
    None = 0,
    OpticalFlowFoundation = 1
};

enum class BackgroundRemovalMode : std::uint8_t {
    None = 0,
    SegmentationFoundation = 1
};

struct VideoStabilizationContract {
    bool enabled{false};
    float strength{0.5f};
    float smoothness{0.5f};
    StabilizationStatus status{StabilizationStatus::FoundationReady};
};

struct VideoInterpolationContract {
    bool enabled{false};
    std::int32_t multiplier{2};
    FrameInterpolationMode mode{FrameInterpolationMode::OpticalFlowFoundation};
};

struct VideoBackgroundRemovalContract {
    bool enabled{false};
    BackgroundRemovalMode mode{BackgroundRemovalMode::SegmentationFoundation};
};

} // namespace heaven::modules::video
