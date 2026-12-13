#include "config/AppIdentity.hpp"

#include <string>

namespace heaven::core::config {

std::string_view AppIdentity::platformName(TargetPlatform platform) noexcept {
    switch (platform) {
        case TargetPlatform::Android: return "Android";
        case TargetPlatform::Windows: return "Windows";
        case TargetPlatform::MacOS:   return "macOS";
        case TargetPlatform::iOS:     return "iOS";
    }
    return "Unknown";
}

std::string AppIdentity::buildSummaryLine() {
    std::string line;
    line.reserve(160);
    line.append(kOfficialName);
    line.append(" | ");
    line.append(kBrand);
    line.append(" | ");
    line.append(kVersionName);
    line.append(" (");
    line.append(std::to_string(kVersionCode));
    line.append(") | ");
    line.append(kCppStandard);
    line.append(" Core | Target: ");
    line.append(platformName(kInitialTarget));
    return line;
}

} // namespace heaven::core::config
