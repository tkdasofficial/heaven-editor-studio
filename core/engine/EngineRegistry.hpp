#pragma once

#include "engine/IEngine.hpp"

#include <cstddef>
#include <memory>
#include <mutex>
#include <string_view>
#include <unordered_map>

namespace heaven::core::engine {

/**
 * Lazy cross-platform engine registry.
 * At Home startup, no heavy editing engines are loaded or initialized;
 * only lightweight descriptors exist until an editing workspace explicitly requests an engine.
 */
class EngineRegistry {
public:
    struct EngineDescriptor {
        EngineKind kind;
        std::string_view displayName;
        EngineLifecycleState state{EngineLifecycleState::Unloaded};
    };

    EngineRegistry();

    void registerEngine(std::unique_ptr<IEngine> engine);
    [[nodiscard]] bool hasEngine(EngineKind kind) const;
    [[nodiscard]] bool isEngineInitialized(EngineKind kind) const;
    [[nodiscard]] std::size_t initializedEngineCount() const;
    [[nodiscard]] EngineDescriptor descriptorFor(EngineKind kind) const;
    void shutdownAll();

private:
    mutable std::mutex mutex_;
    std::unordered_map<int, std::unique_ptr<IEngine>> engines_;
};

} // namespace heaven::core::engine
