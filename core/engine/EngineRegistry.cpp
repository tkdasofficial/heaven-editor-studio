#include "engine/EngineRegistry.hpp"

namespace heaven::core::engine {

EngineRegistry::EngineRegistry() = default;

void EngineRegistry::registerEngine(std::unique_ptr<IEngine> engine) {
    if (!engine) return;
    std::scoped_lock lock(mutex_);
    engines_[static_cast<int>(engine->kind())] = std::move(engine);
}

bool EngineRegistry::hasEngine(EngineKind kind) const {
    std::scoped_lock lock(mutex_);
    return engines_.contains(static_cast<int>(kind));
}

bool EngineRegistry::isEngineInitialized(EngineKind kind) const {
    std::scoped_lock lock(mutex_);
    auto it = engines_.find(static_cast<int>(kind));
    if (it == engines_.end() || !it->second) return false;
    return it->second->isInitialized();
}

std::size_t EngineRegistry::initializedEngineCount() const {
    std::scoped_lock lock(mutex_);
    std::size_t count = 0;
    for (const auto& [_, eng] : engines_) {
        if (eng && eng->isInitialized()) {
            ++count;
        }
    }
    return count;
}

EngineRegistry::EngineDescriptor EngineRegistry::descriptorFor(EngineKind kind) const {
    std::scoped_lock lock(mutex_);
    const std::string_view label = (kind == EngineKind::Image)
        ? "Image Editor Engine"
        : "Video Editor Engine";
    auto it = engines_.find(static_cast<int>(kind));
    if (it == engines_.end() || !it->second) {
        return EngineDescriptor{kind, label, EngineLifecycleState::Unloaded};
    }
    return EngineDescriptor{
        kind,
        it->second->name(),
        it->second->isInitialized()
            ? EngineLifecycleState::Initialized
            : EngineLifecycleState::Registered
    };
}

void EngineRegistry::shutdownAll() {
    std::scoped_lock lock(mutex_);
    for (auto& [_, eng] : engines_) {
        if (eng && eng->isInitialized()) {
            eng->shutdown();
        }
    }
}

} // namespace heaven::core::engine
