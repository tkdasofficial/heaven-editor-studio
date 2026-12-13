#pragma once

#include <string>
#include <utility>

namespace heaven::core::common {

enum class StatusCode {
    Ok = 0,
    InvalidArgument,
    Conflict,
    SecurityViolation,
    UnsupportedFormat,
    NotReady
};

struct Status {
    StatusCode code{StatusCode::Ok};
    std::string message{};
    std::string suggestion{};

    [[nodiscard]] constexpr bool isOk() const noexcept {
        return code == StatusCode::Ok;
    }

    static Status ok() {
        return Status{StatusCode::Ok, {}, {}};
    }

    static Status error(StatusCode c, std::string msg, std::string sugg = {}) {
        return Status{c, std::move(msg), std::move(sugg)};
    }
};

template <typename T>
struct Result {
    Status status;
    T value{};

    [[nodiscard]] constexpr bool isOk() const noexcept {
        return status.isOk();
    }

    static Result<T> success(T val) {
        return Result<T>{Status::ok(), std::move(val)};
    }

    static Result<T> failure(StatusCode code, std::string msg, std::string suggestion = {}) {
        return Result<T>{Status::error(code, std::move(msg), std::move(suggestion)), T{}};
    }
};

} // namespace heaven::core::common
