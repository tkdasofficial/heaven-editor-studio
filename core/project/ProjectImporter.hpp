#pragma once

#include "project/ProjectCoreTypes.hpp"

#include <cstdint>
#include <span>
#include <string>
#include <string_view>

namespace heaven::core::project {

class ProjectImporter {
public:
    [[nodiscard]] static ImportInspectionResult inspectBytes(
        std::string_view fileName,
        std::span<const std::uint8_t> bytes
    );

    [[nodiscard]] static bool validateHStudioJson(std::string_view jsonText);
    [[nodiscard]] static std::string deriveSuggestedProjectName(std::string_view fileName);
    [[nodiscard]] static bool isSafeArchivePath(std::string_view entryPath);
};

} // namespace heaven::core::project
