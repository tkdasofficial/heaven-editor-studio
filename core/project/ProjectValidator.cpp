#include "project/ProjectValidator.hpp"

#include "common/StringUtils.hpp"

#include <string>

namespace heaven::core::project {

namespace {

bool nameExistsIgnoreCase(std::string_view candidate, const std::vector<std::string>& existingNames) {
    for (const auto& existing : existingNames) {
        if (common::equalsIgnoreCase(common::trimCopy(existing), candidate)) {
            return true;
        }
    }
    return false;
}

} // namespace

common::Status ProjectValidator::validateProjectName(
    std::string_view rawName,
    const std::vector<std::string>& existingNames
) {
    const std::string trimmed = common::trimCopy(rawName);
    if (trimmed.empty()) {
        return common::Status::error(
            common::StatusCode::InvalidArgument,
            "Project name cannot be empty."
        );
    }
    if (trimmed.size() > kMaxProjectNameLength) {
        return common::Status::error(
            common::StatusCode::InvalidArgument,
            "Project name must be 64 characters or fewer."
        );
    }
    if (common::containsForbiddenFilenameChar(trimmed)) {
        return common::Status::error(
            common::StatusCode::InvalidArgument,
            "Name cannot contain / \\ : * ? \" < > | characters."
        );
    }
    if (nameExistsIgnoreCase(trimmed, existingNames)) {
        return common::Status::error(
            common::StatusCode::Conflict,
            "Project name already exists.",
            suggestConflictFreeName(trimmed, existingNames)
        );
    }
    return common::Status::ok();
}

std::string ProjectValidator::suggestConflictFreeName(
    std::string_view rawName,
    const std::vector<std::string>& existingNames
) {
    const std::string base = common::trimCopy(rawName);
    int counter = 2;
    while (counter < 10000) {
        std::string candidate = base + " (" + std::to_string(counter) + ")";
        if (!nameExistsIgnoreCase(candidate, existingNames)) {
            return candidate;
        }
        ++counter;
    }
    return base + " Copy";
}

common::Status ProjectValidator::validateImageConfig(const ImageEditorConfig& cfg) {
    if (cfg.widthPx < kMinCanvasDimension || cfg.widthPx > kMaxCanvasDimension) {
        return common::Status::error(
            common::StatusCode::InvalidArgument,
            "Image width must be between 16 and 8192 pixels."
        );
    }
    if (cfg.heightPx < kMinCanvasDimension || cfg.heightPx > kMaxCanvasDimension) {
        return common::Status::error(
            common::StatusCode::InvalidArgument,
            "Image height must be between 16 and 8192 pixels."
        );
    }
    if (cfg.dpi < 36 || cfg.dpi > 2400) {
        return common::Status::error(
            common::StatusCode::InvalidArgument,
            "Image DPI must be between 36 and 2400."
        );
    }
    return common::Status::ok();
}

common::Status ProjectValidator::validateVideoConfig(const VideoEditorConfig& cfg) {
    if (cfg.widthPx < kMinVideoDimension || cfg.widthPx > kMaxVideoDimension) {
        return common::Status::error(
            common::StatusCode::InvalidArgument,
            "Video width must be between 64 and 7680 pixels."
        );
    }
    if (cfg.heightPx < kMinVideoDimension || cfg.heightPx > kMaxVideoDimension) {
        return common::Status::error(
            common::StatusCode::InvalidArgument,
            "Video height must be between 64 and 7680 pixels."
        );
    }
    if (cfg.frameRateFps < kMinFps || cfg.frameRateFps > kMaxFps) {
        return common::Status::error(
            common::StatusCode::InvalidArgument,
            "Frame rate must be between 1 and 240 FPS."
        );
    }
    return common::Status::ok();
}

common::Status ProjectValidator::validateCreateSpec(
    const ProjectCreateSpec& spec,
    const std::vector<std::string>& existingNames
) {
    auto nameStatus = validateProjectName(spec.name, existingNames);
    if (!nameStatus.isOk()) return nameStatus;

    if (spec.kind == ProjectKind::ImageEditor || spec.kind == ProjectKind::LegacyDesign2D) {
        return validateImageConfig(spec.imageConfig);
    }
    if (spec.kind == ProjectKind::VideoEditor || spec.kind == ProjectKind::LegacyAnimation2D) {
        return validateVideoConfig(spec.videoConfig);
    }
    return common::Status::ok();
}

} // namespace heaven::core::project
