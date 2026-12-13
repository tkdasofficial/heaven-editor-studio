#pragma once

#include <string>
#include <string_view>

namespace heaven::core::common {

std::string trimCopy(std::string_view input);
std::string toLowerCopy(std::string_view input);
bool equalsIgnoreCase(std::string_view a, std::string_view b);
bool containsForbiddenFilenameChar(std::string_view input);
std::string sanitizeFileStem(std::string_view input, std::string_view fallback = "untitled");
std::string extractFileExtension(std::string_view fileName);
bool isSafeArchiveEntryPath(std::string_view rawPath);
std::string escapeJsonString(std::string_view input);

} // namespace heaven::core::common
