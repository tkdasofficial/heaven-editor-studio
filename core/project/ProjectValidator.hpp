#pragma once

#include "common/Status.hpp"
#include "project/ProjectCoreTypes.hpp"

#include <string>
#include <string_view>
#include <vector>

namespace heaven::core::project {

class ProjectValidator {
public:
    static constexpr std::size_t kMaxProjectNameLength = 64;
    static constexpr std::int32_t kMinCanvasDimension = 16;
    static constexpr std::int32_t kMaxCanvasDimension = 8192;
    static constexpr std::int32_t kMinVideoDimension = 64;
    static constexpr std::int32_t kMaxVideoDimension = 7680;
    static constexpr std::int32_t kMinFps = 1;
    static constexpr std::int32_t kMaxFps = 240;

    [[nodiscard]] static common::Status validateProjectName(
        std::string_view rawName,
        const std::vector<std::string>& existingNames = {}
    );

    [[nodiscard]] static std::string suggestConflictFreeName(
        std::string_view rawName,
        const std::vector<std::string>& existingNames
    );

    [[nodiscard]] static common::Status validateImageConfig(const ImageEditorConfig& cfg);
    [[nodiscard]] static common::Status validateVideoConfig(const VideoEditorConfig& cfg);
    [[nodiscard]] static common::Status validateCreateSpec(
        const ProjectCreateSpec& spec,
        const std::vector<std::string>& existingNames = {}
    );
};

} // namespace heaven::core::project
