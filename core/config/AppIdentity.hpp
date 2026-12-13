#pragma once

#include <array>
#include <cstdint>
#include <string_view>

namespace heaven::core::config {

enum class TargetPlatform {
    Android,
    Windows,
    MacOS,
    iOS
};

struct AppIdentity {
    static constexpr std::string_view kOfficialName = "HEAVEN EDITOR STUDIO";
    static constexpr std::string_view kLauncherName = "HEAVEN ES";
    static constexpr std::string_view kBrand = "HEAVEN";
    static constexpr std::string_view kPackageId = "com.heaven.editor.studio.android";
    static constexpr std::string_view kSlug = "heaven-editor-studio";
    static constexpr std::string_view kAuthor = "Tushar Kanti Das";
    static constexpr std::string_view kChannel = "Alpha";
    static constexpr std::string_view kVersionName = "1.000.2-alpha";
    static constexpr std::int32_t kVersionCode = 10002;
    static constexpr std::string_view kCppStandard = "C++23";

    static constexpr TargetPlatform kInitialTarget = TargetPlatform::Android;
    static constexpr std::array<std::string_view, 3> kFutureTargets = {
        "Windows", "macOS", "iOS"
    };

    static std::string_view platformName(TargetPlatform platform) noexcept;
    static std::string buildSummaryLine();
};

} // namespace heaven::core::config
