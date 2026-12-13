#include "project/ProjectManager.hpp"

#include "common/StringUtils.hpp"
#include "config/AppIdentity.hpp"
#include "project/ProjectValidator.hpp"

#include <sstream>

namespace heaven::core::project {

std::string ProjectManager::projectKindId(ProjectKind kind) noexcept {
    switch (kind) {
        case ProjectKind::ImageEditor:       return "IMAGE_EDITOR";
        case ProjectKind::VideoEditor:       return "VIDEO_EDITOR";
        case ProjectKind::LegacyDesign2D:    return "DESIGN_2D";
        case ProjectKind::LegacyModeling3D:  return "MODELING_3D";
        case ProjectKind::LegacyAnimation2D: return "ANIMATION_2D";
        case ProjectKind::LegacyAnimation3D: return "ANIMATION_3D";
    }
    return "IMAGE_EDITOR";
}

std::string ProjectManager::projectKindLabel(ProjectKind kind) noexcept {
    switch (kind) {
        case ProjectKind::ImageEditor:       return "Image Editor";
        case ProjectKind::VideoEditor:       return "Video Editor";
        case ProjectKind::LegacyDesign2D:    return "2D Design";
        case ProjectKind::LegacyModeling3D:  return "3D Modeling";
        case ProjectKind::LegacyAnimation2D: return "2D Animation";
        case ProjectKind::LegacyAnimation3D: return "3D Animation";
    }
    return "Image Editor";
}

ProjectKind ProjectManager::parseProjectKind(std::string_view idOrLabel) noexcept {
    const std::string normalized = common::toLowerCopy(common::trimCopy(idOrLabel));
    if (normalized == "image_editor" || normalized == "image editor" || normalized == "image") {
        return ProjectKind::ImageEditor;
    }
    if (normalized == "video_editor" || normalized == "video editor" || normalized == "video") {
        return ProjectKind::VideoEditor;
    }
    if (normalized == "design_2d" || normalized == "2d design") {
        return ProjectKind::LegacyDesign2D;
    }
    if (normalized == "modeling_3d" || normalized == "3d modeling") {
        return ProjectKind::LegacyModeling3D;
    }
    if (normalized == "animation_2d" || normalized == "2d animation") {
        return ProjectKind::LegacyAnimation2D;
    }
    if (normalized == "animation_3d" || normalized == "3d animation") {
        return ProjectKind::LegacyAnimation3D;
    }
    return ProjectKind::ImageEditor;
}

std::string ProjectManager::formatSummaryDims(const ProjectCreateSpec& spec) {
    if (spec.kind == ProjectKind::VideoEditor || spec.kind == ProjectKind::LegacyAnimation2D) {
        return std::to_string(spec.videoConfig.widthPx) + "×" +
               std::to_string(spec.videoConfig.heightPx) + " • " +
               std::to_string(spec.videoConfig.frameRateFps) + " fps";
    }
    return std::to_string(spec.imageConfig.widthPx) + "×" +
           std::to_string(spec.imageConfig.heightPx) + " • " +
           std::to_string(spec.imageConfig.dpi) + " DPI";
}

common::Result<ProcessedProjectMetadata> ProjectManager::processProjectCreation(
    const ProjectCreateSpec& spec,
    const std::vector<std::string>& existingNames
) {
    auto status = ProjectValidator::validateCreateSpec(spec, existingNames);
    if (!status.isOk()) {
        return common::Result<ProcessedProjectMetadata>::failure(
            status.code,
            status.message,
            status.suggestion
        );
    }

    ProcessedProjectMetadata meta;
    meta.sanitizedName = common::trimCopy(spec.name);
    meta.kind = spec.kind;
    meta.kindId = projectKindId(spec.kind);
    meta.kindLabel = projectKindLabel(spec.kind);
    meta.summaryDims = formatSummaryDims(spec);

    std::ostringstream json;
    json << '{'
         << "\"app\":\"" << config::AppIdentity::kOfficialName << "\","
         << "\"version\":\"" << config::AppIdentity::kVersionName << "\","
         << "\"versionCode\":" << config::AppIdentity::kVersionCode << ','
         << "\"coreStandard\":\"" << config::AppIdentity::kCppStandard << "\","
         << "\"name\":\"" << common::escapeJsonString(meta.sanitizedName) << "\","
         << "\"type\":\"" << meta.kindId << "\","
         << "\"summaryDims\":\"" << common::escapeJsonString(meta.summaryDims) << "\"";

    if (spec.kind == ProjectKind::VideoEditor) {
        json << ",\"video\":{"
             << "\"widthPx\":" << spec.videoConfig.widthPx << ','
             << "\"heightPx\":" << spec.videoConfig.heightPx << ','
             << "\"frameRateFps\":" << spec.videoConfig.frameRateFps << ','
             << "\"aspectRatio\":\"" << common::escapeJsonString(spec.videoConfig.aspectRatio) << "\","
             << "\"audioSampleRateHz\":" << spec.videoConfig.audioSampleRateHz
             << '}';
    } else {
        json << ",\"image\":{"
             << "\"widthPx\":" << spec.imageConfig.widthPx << ','
             << "\"heightPx\":" << spec.imageConfig.heightPx << ','
             << "\"dpi\":" << spec.imageConfig.dpi << ','
             << "\"orientation\":\"" << common::escapeJsonString(spec.imageConfig.orientation) << "\","
             << "\"colorMode\":\"" << common::escapeJsonString(spec.imageConfig.colorMode) << "\""
             << '}';
    }
    json << '}';
    meta.metadataJson = json.str();

    return common::Result<ProcessedProjectMetadata>::success(std::move(meta));
}

} // namespace heaven::core::project
