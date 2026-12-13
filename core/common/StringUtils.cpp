#include "common/StringUtils.hpp"

#include <algorithm>
#include <cctype>
#include <sstream>

namespace heaven::core::common {

namespace {

constexpr std::string_view kForbiddenFilenameChars = "/\\:*?\"<>|";

bool isAsciiSpace(unsigned char ch) {
    return ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '\f' || ch == '\v';
}

} // namespace

std::string trimCopy(std::string_view input) {
    size_t start = 0;
    while (start < input.size() && isAsciiSpace(static_cast<unsigned char>(input[start]))) {
        ++start;
    }
    size_t end = input.size();
    while (end > start && isAsciiSpace(static_cast<unsigned char>(input[end - 1]))) {
        --end;
    }
    return std::string(input.substr(start, end - start));
}

std::string toLowerCopy(std::string_view input) {
    std::string out(input);
    std::transform(out.begin(), out.end(), out.begin(), [](unsigned char c) {
        return static_cast<char>(std::tolower(c));
    });
    return out;
}

bool equalsIgnoreCase(std::string_view a, std::string_view b) {
    if (a.size() != b.size()) return false;
    for (size_t i = 0; i < a.size(); ++i) {
        if (std::tolower(static_cast<unsigned char>(a[i])) !=
            std::tolower(static_cast<unsigned char>(b[i]))) {
            return false;
        }
    }
    return true;
}

bool containsForbiddenFilenameChar(std::string_view input) {
    for (char ch : input) {
        if (kForbiddenFilenameChars.find(ch) != std::string_view::npos) {
            return true;
        }
        if (static_cast<unsigned char>(ch) < 0x20) {
            return true;
        }
    }
    return false;
}

std::string sanitizeFileStem(std::string_view input, std::string_view fallback) {
    std::string trimmed = trimCopy(input);
    std::string out;
    out.reserve(trimmed.size());
    for (unsigned char ch : trimmed) {
        if ((ch >= 'a' && ch <= 'z') ||
            (ch >= 'A' && ch <= 'Z') ||
            (ch >= '0' && ch <= '9') ||
            ch == '-' || ch == '_') {
            out.push_back(static_cast<char>(ch));
        } else if (ch == ' ') {
            if (!out.empty() && out.back() != '_') {
                out.push_back('_');
            }
        }
    }
    while (!out.empty() && out.back() == '_') {
        out.pop_back();
    }
    if (out.empty()) {
        return std::string(fallback);
    }
    return out;
}

std::string extractFileExtension(std::string_view fileName) {
    const std::string lower = toLowerCopy(trimCopy(fileName));
    if (lower.ends_with(".hstudio.json")) {
        return "hstudio";
    }
    const size_t dot = lower.rfind('.');
    if (dot == std::string::npos || dot + 1 >= lower.size()) {
        return {};
    }
    return lower.substr(dot + 1);
}

bool isSafeArchiveEntryPath(std::string_view rawPath) {
    if (trimCopy(rawPath).empty()) {
        return false;
    }
    if (rawPath.find('\0') != std::string_view::npos) {
        return false;
    }
    if (rawPath.starts_with('/') || rawPath.starts_with('\\')) {
        return false;
    }
    if (rawPath.size() >= 2 &&
        std::isalpha(static_cast<unsigned char>(rawPath[0])) != 0 &&
        rawPath[1] == ':') {
        return false;
    }

    size_t pos = 0;
    while (pos <= rawPath.size()) {
        size_t next = rawPath.find_first_of("/\\", pos);
        std::string_view seg = (next == std::string_view::npos)
            ? rawPath.substr(pos)
            : rawPath.substr(pos, next - pos);
        if (seg == "..") {
            return false;
        }
        if (next == std::string_view::npos) break;
        pos = next + 1;
    }
    return true;
}

std::string escapeJsonString(std::string_view input) {
    std::ostringstream oss;
    for (unsigned char ch : input) {
        switch (ch) {
            case '\"': oss << "\\\""; break;
            case '\\': oss << "\\\\"; break;
            case '\b': oss << "\\b"; break;
            case '\f': oss << "\\f"; break;
            case '\n': oss << "\\n"; break;
            case '\r': oss << "\\r"; break;
            case '\t': oss << "\\t"; break;
            default:
                if (ch < 0x20) {
                    oss << ' ';
                } else {
                    oss << static_cast<char>(ch);
                }
                break;
        }
    }
    return oss.str();
}

} // namespace heaven::core::common
