#pragma once

#include <string_view>

namespace heaven::core::engine {

enum class EngineKind {
    Image = 0,
    Video = 1
};

enum class EngineLifecycleState {
    Unloaded = 0,
    Registered = 1,
    Initialized = 2
};

class IEngine {
public:
    virtual ~IEngine() = default;

    [[nodiscard]] virtual EngineKind kind() const noexcept = 0;
    [[nodiscard]] virtual std::string_view name() const noexcept = 0;
    [[nodiscard]] virtual std::string_view version() const noexcept = 0;
    [[nodiscard]] virtual bool isInitialized() const noexcept = 0;
    virtual bool initialize() = 0;
    virtual void shutdown() = 0;
};

} // namespace heaven::core::engine
