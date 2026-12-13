#include "common/StringUtils.hpp"
#include "config/AppIdentity.hpp"
#include "engine/EngineRegistry.hpp"
#include "modules/image/IImageEngine.hpp"
#include "modules/video/IVideoEngine.hpp"
#include "project/ProjectImporter.hpp"
#include "project/ProjectManager.hpp"
#include "project/ProjectValidator.hpp"

#include <cassert>
#include <cstdint>
#include <iostream>
#include <vector>

using namespace heaven::core;

int main() {
    // 1. Official Identity Check
    assert(config::AppIdentity::kOfficialName == "HEAVEN EDITOR STUDIO");
    assert(config::AppIdentity::kLauncherName == "HEAVEN ES");
    assert(config::AppIdentity::kPackageId == "com.heaven.editor.studio.android");
    assert(config::AppIdentity::kBrand == "HEAVEN");
    assert(config::AppIdentity::kVersionCode == 10002);
    assert(config::AppIdentity::kVersionName == "1.000.2-alpha");
    assert(config::AppIdentity::kInitialTarget == config::TargetPlatform::Android);

    // 2. Startup Engine Laziness Check: Zero engines initialized on startup
    engine::EngineRegistry registry;
    assert(registry.initializedEngineCount() == 0);
    assert(!registry.isEngineInitialized(engine::EngineKind::Image));
    assert(!registry.isEngineInitialized(engine::EngineKind::Video));

    // 3. Project Name Validation & Conflict Suggestion
    const std::vector<std::string> existing = {"Poster Project", "Reel 4K"};
    assert(!project::ProjectValidator::validateProjectName("   ", existing).isOk());
    assert(!project::ProjectValidator::validateProjectName("bad/name", existing).isOk());
    auto conflict = project::ProjectValidator::validateProjectName("poster project", existing);
    assert(conflict.code == common::StatusCode::Conflict);
    assert(conflict.suggestion == "poster project (2)");

    // 4. Image & Video Project Creation Metadata
    project::ProjectCreateSpec imgSpec;
    imgSpec.name = "Hero Banner";
    imgSpec.kind = project::ProjectKind::ImageEditor;
    imgSpec.imageConfig = {1920, 1080, 300, "LANDSCAPE", "TRANSPARENT_CHECKER", "RGB (8-bit)"};
    auto imgResult = project::ProjectManager::processProjectCreation(imgSpec, existing);
    assert(imgResult.isOk());
    assert(imgResult.value.kindId == "IMAGE_EDITOR");
    assert(imgResult.value.summaryDims == "1920×1080 • 300 DPI");
    assert(imgResult.value.metadataJson.find("HEAVEN EDITOR STUDIO") != std::string::npos);

    project::ProjectCreateSpec vidSpec;
    vidSpec.name = "Launch Cut";
    vidSpec.kind = project::ProjectKind::VideoEditor;
    vidSpec.videoConfig = {3840, 2160, 60, "16:9", 48000};
    auto vidResult = project::ProjectManager::processProjectCreation(vidSpec, existing);
    assert(vidResult.isOk());
    assert(vidResult.value.kindId == "VIDEO_EDITOR");
    assert(vidResult.value.summaryDims == "3840×2160 • 60 fps");

    // 5. Importer Magic Byte & Archive Traversal Protection
    const std::vector<std::uint8_t> pngMagic = {
        0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 'I', 'H', 'D', 'R',
        0, 0, 0, 1, 0, 0, 0, 1
    };
    auto pngCheck = project::ProjectImporter::inspectBytes("sample.png", pngMagic);
    assert(pngCheck.recognized && pngCheck.structurallyValid);
    assert(pngCheck.signal == project::ImportSignalKind::ImagePng);

    assert(project::ProjectImporter::isSafeArchivePath("assets/logo.png"));
    assert(!project::ProjectImporter::isSafeArchivePath("../../etc/passwd"));
    assert(!project::ProjectImporter::isSafeArchivePath("/abs/path.txt"));
    assert(project::ProjectImporter::validateHStudioJson(
        R"({"format":"heaven_studio_project","metadata":{"id":"1","type":"IMAGE_EDITOR"}})"
    ));

    std::cout << "All HEAVEN EDITOR STUDIO C++23 core tests passed: "
              << config::AppIdentity::buildSummaryLine() << "\n";
    return 0;
}
