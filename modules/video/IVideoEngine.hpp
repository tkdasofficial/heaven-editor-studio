#pragma once

#include "engine/IEngine.hpp"

#include <cstdint>
#include <string>
#include <vector>

namespace heaven::modules::video {

struct VideoSequenceSpec {
    std::string projectId;
    std::string title;
    std::int32_t widthPx{1920};
    std::int32_t heightPx{1080};
    std::int32_t frameRateFps{30};
    std::string aspectRatioLabel{"16:9"};
    std::int32_t audioSampleRateHz{48000};
    std::int32_t audioChannels{2};
};

struct VideoEngineCapabilities {
    bool supportsMultiTrackTimeline{true};
    bool supportsKeyframes{true};
    bool supportsColorScopes{true};
    bool supportsAudioMixing{true};
    std::int32_t maxResolutionWidth{4096};
    std::int32_t maxFrameRateFps{120};
};

/**
 * Pure C++23 Video Editing Module interface (Phase 2+ extension contract).
 * Independent of Android, Windows, macOS, or iOS UI frameworks.
 */
class IVideoEngine : public heaven::core::engine::IEngine {
public:
    ~IVideoEngine() override = default;

    [[nodiscard]] heaven::core::engine::EngineKind kind() const noexcept override {
        return heaven::core::engine::EngineKind::Video;
    }

    [[nodiscard]] virtual VideoEngineCapabilities capabilities() const noexcept = 0;
    virtual bool openSequence(const VideoSequenceSpec& spec) = 0;
    virtual void closeSequence(const std::string& projectId) = 0;
    [[nodiscard]] virtual std::vector<std::string> supportedContainerFormats() const = 0;
};

} // namespace heaven::modules::video
