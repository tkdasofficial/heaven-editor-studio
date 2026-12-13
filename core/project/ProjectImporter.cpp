#include "project/ProjectImporter.hpp"

#include "common/StringUtils.hpp"

#include <algorithm>
#include <cstddef>
#include <cstring>

namespace heaven::core::project {

namespace {

bool hasAsciiPrefix(std::span<const std::uint8_t> bytes, std::string_view prefix) {
    if (bytes.size() < prefix.size()) return false;
    return std::memcmp(bytes.data(), prefix.data(), prefix.size()) == 0;
}

bool bytesEqualAt(std::span<const std::uint8_t> bytes, std::size_t offset, std::string_view token) {
    if (offset + token.size() > bytes.size()) return false;
    return std::memcmp(bytes.data() + offset, token.data(), token.size()) == 0;
}

std::string_view stripUtf8Bom(std::string_view text) {
    if (text.size() >= 3 &&
        static_cast<unsigned char>(text[0]) == 0xEF &&
        static_cast<unsigned char>(text[1]) == 0xBB &&
        static_cast<unsigned char>(text[2]) == 0xBF) {
        return text.substr(3);
    }
    return text;
}

} // namespace

bool ProjectImporter::isSafeArchivePath(std::string_view entryPath) {
    return common::isSafeArchiveEntryPath(entryPath);
}

std::string ProjectImporter::deriveSuggestedProjectName(std::string_view fileName) {
    std::string trimmed = common::trimCopy(fileName);
    if (trimmed.empty()) return "Imported Project";
    if (common::toLowerCopy(trimmed).ends_with(".hstudio.json")) {
        trimmed = trimmed.substr(0, trimmed.size() - 13);
    } else {
        const std::size_t dot = trimmed.rfind('.');
        if (dot != std::string::npos && dot > 0) {
            trimmed = trimmed.substr(0, dot);
        }
    }
    trimmed = common::trimCopy(trimmed);
    if (trimmed.empty()) return "Imported Project";
    if (trimmed.size() > 56) trimmed.resize(56);
    return trimmed;
}

bool ProjectImporter::validateHStudioJson(std::string_view jsonText) {
    const std::string trimmed = common::trimCopy(stripUtf8Bom(jsonText));
    if (trimmed.size() < 2 || trimmed.front() != '{') return false;
    const bool hasMetadata = trimmed.find("\"metadata\"") != std::string::npos;
    const bool hasStudioFormat =
        trimmed.find("\"heaven_studio_project\"") != std::string::npos ||
        trimmed.find("\"heaven_editor_studio\"") != std::string::npos ||
        trimmed.find("\"type\"") != std::string::npos;
    return hasMetadata && hasStudioFormat;
}

ImportInspectionResult ProjectImporter::inspectBytes(
    std::string_view fileName,
    std::span<const std::uint8_t> bytes
) {
    ImportInspectionResult res;
    res.detectedExtension = common::extractFileExtension(fileName);
    res.suggestedProjectName = deriveSuggestedProjectName(fileName);

    if (bytes.empty()) {
        res.recognized = false;
        res.structurallyValid = false;
        res.detectionSource = "empty";
        res.errorMessage = "Selected file is empty (0 bytes).";
        return res;
    }

    const std::size_t n = bytes.size();
    // PNG
    if (n >= 8 && bytes[0] == 0x89 && bytes[1] == 0x50 && bytes[2] == 0x4E && bytes[3] == 0x47 &&
        bytes[4] == 0x0D && bytes[5] == 0x0A && bytes[6] == 0x1A && bytes[7] == 0x0A) {
        res.recognized = true;
        res.structurallyValid = (n >= 24 && bytesEqualAt(bytes, 12, "IHDR"));
        res.signal = ImportSignalKind::ImagePng;
        res.detectionSource = "magic(PNG)";
        res.summary = res.structurallyValid ? "PNG raster image signature" : "Truncated PNG header";
        if (!res.structurallyValid) res.errorMessage = "PNG file is missing valid IHDR chunk.";
        return res;
    }
    // JPEG
    if (n >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF) {
        res.recognized = true;
        res.structurallyValid = true;
        res.signal = ImportSignalKind::ImageJpg;
        res.detectionSource = "magic(JPEG)";
        res.summary = "JPEG image stream";
        return res;
    }
    // GIF
    if (hasAsciiPrefix(bytes, "GIF87a") || hasAsciiPrefix(bytes, "GIF89a")) {
        res.recognized = true;
        res.structurallyValid = true;
        res.signal = ImportSignalKind::ImageGif;
        res.detectionSource = "magic(GIF)";
        res.summary = "GIF animated/raster stream";
        return res;
    }
    // RIFF -> WEBP or WAVE
    if (n >= 12 && hasAsciiPrefix(bytes, "RIFF")) {
        if (bytesEqualAt(bytes, 8, "WEBP")) {
            res.recognized = true;
            res.structurallyValid = true;
            res.signal = ImportSignalKind::ImageWebp;
            res.detectionSource = "magic(RIFF+WEBP)";
            res.summary = "WebP image container";
            return res;
        }
        if (bytesEqualAt(bytes, 8, "WAVE")) {
            res.recognized = true;
            res.structurallyValid = (n >= 44);
            res.signal = ImportSignalKind::AudioWav;
            res.detectionSource = "magic(RIFF+WAVE)";
            res.summary = "WAVE PCM audio container";
            if (!res.structurallyValid) res.errorMessage = "WAV header is truncated.";
            return res;
        }
    }
    // BMP
    if (n >= 26 && bytes[0] == 'B' && bytes[1] == 'M') {
        res.recognized = true;
        res.structurallyValid = true;
        res.signal = ImportSignalKind::ImageBmp;
        res.detectionSource = "magic(BM)";
        res.summary = "Windows BMP bitmap";
        return res;
    }
    // MP4 ftyp
    if (n >= 12 && bytesEqualAt(bytes, 4, "ftyp")) {
        res.recognized = true;
        res.structurallyValid = true;
        res.signal = ImportSignalKind::VideoMp4;
        res.detectionSource = "magic(ftyp)";
        res.summary = "ISO-BMFF MP4 video container";
        return res;
    }
    // WebM EBML
    if (n >= 4 && bytes[0] == 0x1A && bytes[1] == 0x45 && bytes[2] == 0xDF && bytes[3] == 0xA3) {
        res.recognized = true;
        res.structurallyValid = true;
        res.signal = ImportSignalKind::VideoWebm;
        res.detectionSource = "magic(EBML)";
        res.summary = "EBML/WebM video container";
        return res;
    }
    // GLB / VRM
    if (n >= 12 && hasAsciiPrefix(bytes, "glTF")) {
        res.recognized = true;
        res.structurallyValid = (n >= 20);
        res.signal = (res.detectedExtension == "vrm") ? ImportSignalKind::ModelVrm : ImportSignalKind::ModelGlb;
        res.detectionSource = "magic(glTF)";
        res.summary = "Binary glTF container";
        if (!res.structurallyValid) res.errorMessage = "GLB header is truncated.";
        return res;
    }
    // ZIP container
    if (n >= 4 && bytes[0] == 0x50 && bytes[1] == 0x4B && (bytes[2] == 0x03 || bytes[2] == 0x05)) {
        res.recognized = true;
        res.structurallyValid = true;
        res.signal = ImportSignalKind::ArchiveZip;
        res.detectionSource = "magic(ZIP)";
        res.summary = "ZIP archive container";
        return res;
    }

    // Text inspection for JSON / .hstudio / SVG
    const std::size_t sampleLen = std::min<std::size_t>(n, 8192);
    std::string_view textSample(reinterpret_cast<const char*>(bytes.data()), sampleLen);
    std::string trimmed = common::trimCopy(stripUtf8Bom(textSample));
    std::string lower = common::toLowerCopy(trimmed);

    if (lower.starts_with("{")) {
        if (res.detectedExtension == "hstudio" ||
            trimmed.find("\"heaven_studio_project\"") != std::string::npos ||
            trimmed.find("\"heaven_editor_studio\"") != std::string::npos) {
            res.recognized = true;
            res.signal = ImportSignalKind::ProjectNative;
            res.detectionSource = "json(hstudio)";
            res.structurallyValid = validateHStudioJson(trimmed);
            res.summary = "HEAVEN EDITOR STUDIO Project (.hstudio)";
            if (!res.structurallyValid) res.errorMessage = "Missing required .hstudio metadata block.";
            return res;
        }
        res.recognized = true;
        res.structurallyValid = true;
        res.signal = ImportSignalKind::ProjectJson;
        res.detectionSource = "json";
        res.summary = "Structured JSON project/scene data";
        return res;
    }

    if (lower.starts_with("<svg") || (lower.starts_with("<?xml") && lower.find("<svg") != std::string::npos)) {
        res.recognized = true;
        res.structurallyValid = true;
        res.signal = ImportSignalKind::ImageSvg;
        res.detectionSource = "preamble(SVG)";
        res.summary = "Scalable Vector Graphics (SVG)";
        return res;
    }

    // Fallback extension recognition
    if (res.detectedExtension == "obj") {
        res.recognized = true;
        res.structurallyValid = true;
        res.signal = ImportSignalKind::ModelObj;
        res.detectionSource = "extension";
        res.summary = "Wavefront OBJ model";
        return res;
    }
    if (res.detectedExtension == "hstudio") {
        res.recognized = true;
        res.structurallyValid = false;
        res.signal = ImportSignalKind::ProjectNative;
        res.detectionSource = "extension";
        res.errorMessage = "Invalid .hstudio project structure.";
        return res;
    }

    res.recognized = false;
    res.structurallyValid = false;
    res.detectionSource = "unmatched";
    res.errorMessage = "Unrecognized file header or extension.";
    return res;
}

} // namespace heaven::core::project
