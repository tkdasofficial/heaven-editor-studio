#pragma once

#include <cstdint>
#include <string>
#include <string_view>

namespace heaven::core::project {

enum class ProjectKind {
    ImageEditor = 0,
    VideoEditor = 1,
    LegacyDesign2D = 2,
    LegacyModeling3D = 3,
    LegacyAnimation2D = 4,
    LegacyAnimation3D = 5
};

enum class ImportSignalKind {
    Unknown = 0,
    ProjectNative,
    ProjectJson,
    ArchiveZip,
    ImagePng,
    ImageJpg,
    ImageWebp,
    ImageGif,
    ImageSvg,
    ImageBmp,
    ImageTiff,
    ImagePsd,
    ImageExr,
    ImageHdr,
    VideoMp4,
    VideoWebm,
    AudioWav,
    AudioMp3,
    AudioOgg,
    ModelGlb,
    ModelVrm,
    ModelGltf,
    ModelObj,
    ModelFbx,
    ModelStl,
    ModelPly,
    ModelDae,
    ModelUsda,
    ModelUsdz,
    ModelBvh
};

struct ImageEditorConfig {
    std::int32_t widthPx{1920};
    std::int32_t heightPx{1080};
    std::int32_t dpi{300};
    std::string orientation{"LANDSCAPE"};
    std::string backgroundMode{"TRANSPARENT_CHECKER"};
    std::string colorMode{"RGB (8-bit)"};
};

struct VideoEditorConfig {
    std::int32_t widthPx{1920};
    std::int32_t heightPx{1080};
    std::int32_t frameRateFps{30};
    std::string aspectRatio{"16:9"};
    std::int32_t audioSampleRateHz{48000};
};

struct ProjectCreateSpec {
    std::string name;
    ProjectKind kind{ProjectKind::ImageEditor};
    ImageEditorConfig imageConfig{};
    VideoEditorConfig videoConfig{};
};

struct ProcessedProjectMetadata {
    std::string sanitizedName;
    ProjectKind kind{ProjectKind::ImageEditor};
    std::string kindId;
    std::string kindLabel;
    std::string summaryDims;
    std::string metadataJson;
};

struct ImportInspectionResult {
    bool recognized{false};
    bool structurallyValid{false};
    ImportSignalKind signal{ImportSignalKind::Unknown};
    std::string detectedExtension;
    std::string detectionSource;
    std::string summary;
    std::string suggestedProjectName;
    std::string errorMessage;
};

} // namespace heaven::core::project
