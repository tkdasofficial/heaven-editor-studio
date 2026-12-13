#pragma once

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <android/native_window.h>

namespace heaven {

/**
 * Manages EGL Display, OpenGL ES 3.0 Context, and ANativeWindow-backed EGLSurface.
 * All methods must be invoked on the dedicated GL render thread.
 */
class GlContext {
public:
    GlContext() = default;
    ~GlContext();

    GlContext(const GlContext&) = delete;
    GlContext& operator=(const GlContext&) = delete;

    bool initDisplayAndContext();
    bool createWindowSurface(ANativeWindow* window);
    void destroyWindowSurface();
    bool makeCurrent();
    bool swapBuffers();
    void destroy();

    bool isContextReady() const { return display_ != EGL_NO_DISPLAY && context_ != EGL_NO_CONTEXT; }
    bool hasSurface() const { return surface_ != EGL_NO_SURFACE; }
    bool isContextLost() const { return contextLost_; }
    void clearContextLost() { contextLost_ = false; }
    int width() const { return width_; }
    int height() const { return height_; }

private:
    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLConfig config_ = nullptr;
    EGLContext context_ = EGL_NO_CONTEXT;
    EGLSurface surface_ = EGL_NO_SURFACE;
    bool contextLost_ = false;
    int width_ = 1;
    int height_ = 1;
};

} // namespace heaven
