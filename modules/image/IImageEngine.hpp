#pragma once

#include "engine/IEngine.hpp"

#include <cstdint>
#include <string>
#include <vector>

namespace heaven::modules::image {

struct ImageDocumentSpec {
    std::string projectId;
    std::string title;
    std::int32_t widthPx{1920};
    std::int32_t heightPx{1080};
    std::int32_t dpi{300};
    std::string colorSpace{"sRGB"};
    std::uint8_t bitDepth{8};
    bool transparentBackground{true};
};

struct ImageEngineCapabilities {
    bool supportsLayers{true};
    bool supportsColorGrading{true};
    bool supportsFilters{true};
    bool supportsRawInspection{true};
    std::int32_t maxTextureDimension{8192};
};

/**
 * Pure C++23 Image Editing Module interface (Phase 2+ extension contract).
 * Independent of Android, Windows, macOS, or iOS UI frameworks.
 */
class IImageEngine : public heaven::core::engine::IEngine {
public:
    ~IImageEngine() override = default;

    [[nodiscard]] heaven::core::engine::EngineKind kind() const noexcept override {
        return heaven::core::engine::EngineKind::Image;
    }

    [[nodiscard]] virtual ImageEngineCapabilities capabilities() const noexcept = 0;
    virtual bool openDocument(const ImageDocumentSpec& spec) = 0;
    virtual void closeDocument(const std::string& projectId) = 0;
    [[nodiscard]] virtual std::vector<std::string> supportedExportExtensions() const = 0;
};

} // namespace heaven::modules::image
