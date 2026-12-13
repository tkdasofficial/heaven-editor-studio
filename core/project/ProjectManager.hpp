#pragma once

#include "common/Status.hpp"
#include "project/ProjectCoreTypes.hpp"

#include <string>
#include <string_view>
#include <vector>

namespace heaven::core::project {

class ProjectManager {
public:
    [[nodiscard]] static common::Result<ProcessedProjectMetadata> processProjectCreation(
        const ProjectCreateSpec& spec,
        const std::vector<std::string>& existingNames = {}
    );

    [[nodiscard]] static std::string projectKindId(ProjectKind kind) noexcept;
    [[nodiscard]] static std::string projectKindLabel(ProjectKind kind) noexcept;
    [[nodiscard]] static std::string formatSummaryDims(const ProjectCreateSpec& spec);
    [[nodiscard]] static ProjectKind parseProjectKind(std::string_view idOrLabel) noexcept;
};

} // namespace heaven::core::project
