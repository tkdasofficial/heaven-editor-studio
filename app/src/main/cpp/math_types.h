#pragma once

#include <cmath>
#include <cstring>

namespace heaven {

struct Vec3 {
    float x = 0.0f;
    float y = 0.0f;
    float z = 0.0f;

    Vec3() = default;
    Vec3(float x_, float y_, float z_) : x(x_), y(y_), z(z_) {}

    Vec3 operator+(const Vec3& o) const { return {x + o.x, y + o.y, z + o.z}; }
    Vec3 operator-(const Vec3& o) const { return {x - o.x, y - o.y, z - o.z}; }
    Vec3 operator*(float s) const { return {x * s, y * s, z * s}; }

    float dot(const Vec3& o) const { return x * o.x + y * o.y + z * o.z; }
    Vec3 cross(const Vec3& o) const {
        return {
            y * o.z - z * o.y,
            z * o.x - x * o.z,
            x * o.y - y * o.x
        };
    }

    float length() const { return std::sqrt(x * x + y * y + z * z); }

    Vec3 normalized() const {
        float len = length();
        if (len > 1e-6f) {
            float inv = 1.0f / len;
            return {x * inv, y * inv, z * inv};
        }
        return {0.0f, 1.0f, 0.0f};
    }
};

struct Mat4 {
    float m[16];

    static Mat4 identity() {
        Mat4 out{};
        std::memset(out.m, 0, sizeof(out.m));
        out.m[0] = 1.0f;
        out.m[5] = 1.0f;
        out.m[10] = 1.0f;
        out.m[15] = 1.0f;
        return out;
    }

    static Mat4 multiply(const Mat4& a, const Mat4& b) {
        Mat4 out{};
        for (int col = 0; col < 4; ++col) {
            int c4 = col * 4;
            float b0 = b.m[c4];
            float b1 = b.m[c4 + 1];
            float b2 = b.m[c4 + 2];
            float b3 = b.m[c4 + 3];
            out.m[c4]     = a.m[0] * b0 + a.m[4] * b1 + a.m[8]  * b2 + a.m[12] * b3;
            out.m[c4 + 1] = a.m[1] * b0 + a.m[5] * b1 + a.m[9]  * b2 + a.m[13] * b3;
            out.m[c4 + 2] = a.m[2] * b0 + a.m[6] * b1 + a.m[10] * b2 + a.m[14] * b3;
            out.m[c4 + 3] = a.m[3] * b0 + a.m[7] * b1 + a.m[11] * b2 + a.m[15] * b3;
        }
        return out;
    }

    static Mat4 lookAt(const Vec3& eye, const Vec3& center, const Vec3& up) {
        Vec3 f = (center - eye).normalized();
        Vec3 s = f.cross(up).normalized();
        if (s.length() < 1e-5f) {
            s = f.cross(Vec3(0.0f, 0.0f, 1.0f)).normalized();
        }
        Vec3 u = s.cross(f);

        Mat4 out{};
        out.m[0] = s.x;  out.m[4] = s.y;  out.m[8]  = s.z;  out.m[12] = -s.dot(eye);
        out.m[1] = u.x;  out.m[5] = u.y;  out.m[9]  = u.z;  out.m[13] = -u.dot(eye);
        out.m[2] = -f.x; out.m[6] = -f.y; out.m[10] = -f.z; out.m[14] = f.dot(eye);
        out.m[3] = 0.0f; out.m[7] = 0.0f; out.m[11] = 0.0f; out.m[15] = 1.0f;
        return out;
    }

    static Mat4 ortho(float left, float right, float bottom, float top, float nearP, float farP) {
        Mat4 out{};
        std::memset(out.m, 0, sizeof(out.m));
        float rl = (right - left);
        float tb = (top - bottom);
        float fn = (farP - nearP);
        out.m[0] = 2.0f / (std::fabs(rl) > 1e-5f ? rl : 1.0f);
        out.m[5] = 2.0f / (std::fabs(tb) > 1e-5f ? tb : 1.0f);
        out.m[10] = -2.0f / (std::fabs(fn) > 1e-5f ? fn : 1.0f);
        out.m[12] = -(right + left) / (std::fabs(rl) > 1e-5f ? rl : 1.0f);
        out.m[13] = -(top + bottom) / (std::fabs(tb) > 1e-5f ? tb : 1.0f);
        out.m[14] = -(farP + nearP) / (std::fabs(fn) > 1e-5f ? fn : 1.0f);
        out.m[15] = 1.0f;
        return out;
    }
};

} // namespace heaven
