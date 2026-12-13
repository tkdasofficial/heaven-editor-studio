#include "gl_context.h"

#include <android/log.h>

#define LOG_TAG "HeavenGLContext"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace heaven {

GlContext::~GlContext() {
    destroy();
}

bool GlContext::initDisplayAndContext() {
    if (display_ != EGL_NO_DISPLAY && context_ != EGL_NO_CONTEXT) {
        return true;
    }

    contextLost_ = false;
    display_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display_ == EGL_NO_DISPLAY) {
        LOGE("eglGetDisplay failed: 0x%x", eglGetError());
        return false;
    }

    EGLint major = 0;
    EGLint minor = 0;
    if (!eglInitialize(display_, &major, &minor)) {
        LOGE("eglInitialize failed: 0x%x", eglGetError());
        display_ = EGL_NO_DISPLAY;
        return false;
    }

    const EGLint attribsRgba8D24[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 24,
        EGL_NONE
    };
    const EGLint attribsRgba8D16[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 8,
        EGL_GREEN_SIZE, 8,
        EGL_BLUE_SIZE, 8,
        EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 16,
        EGL_NONE
    };
    const EGLint attribsRgb565D16[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_RED_SIZE, 5,
        EGL_GREEN_SIZE, 6,
        EGL_BLUE_SIZE, 5,
        EGL_DEPTH_SIZE, 16,
        EGL_NONE
    };
    const EGLint attribsMinimalEs3[] = {
        EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
        EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
        EGL_NONE
    };

    EGLint numConfigs = 0;
    if ((!eglChooseConfig(display_, attribsRgba8D24, &config_, 1, &numConfigs) || numConfigs == 0) &&
        (!eglChooseConfig(display_, attribsRgba8D16, &config_, 1, &numConfigs) || numConfigs == 0) &&
        (!eglChooseConfig(display_, attribsRgb565D16, &config_, 1, &numConfigs) || numConfigs == 0) &&
        (!eglChooseConfig(display_, attribsMinimalEs3, &config_, 1, &numConfigs) || numConfigs == 0)) {
        LOGE("eglChooseConfig failed to find any compatible OpenGL ES 3.0 config");
        destroy();
        return false;
    }

    const EGLint ctxAttribs[] = {
        EGL_CONTEXT_CLIENT_VERSION, 3,
        EGL_NONE
    };
    context_ = eglCreateContext(display_, config_, EGL_NO_CONTEXT, ctxAttribs);
    if (context_ == EGL_NO_CONTEXT) {
        LOGE("eglCreateContext (GLES 3.0) failed: 0x%x", eglGetError());
        destroy();
        return false;
    }

    LOGI("Initialized EGL %d.%d with OpenGL ES 3.0 context", major, minor);
    return true;
}

bool GlContext::createWindowSurface(ANativeWindow* window) {
    if (!window) return false;
    if (!initDisplayAndContext()) return false;

    destroyWindowSurface();

    surface_ = eglCreateWindowSurface(display_, config_, window, nullptr);
    if (surface_ == EGL_NO_SURFACE) {
        EGLint err = eglGetError();
        LOGE("eglCreateWindowSurface failed: 0x%x", err);
        if (err == EGL_CONTEXT_LOST) {
            contextLost_ = true;
            destroy();
        }
        return false;
    }

    if (!makeCurrent()) {
        destroyWindowSurface();
        return false;
    }

    EGLint w = 1, h = 1;
    eglQuerySurface(display_, surface_, EGL_WIDTH, &w);
    eglQuerySurface(display_, surface_, EGL_HEIGHT, &h);
    width_ = w > 0 ? w : 1;
    height_ = h > 0 ? h : 1;

    eglSwapInterval(display_, 1);
    return true;
}

void GlContext::destroyWindowSurface() {
    if (display_ != EGL_NO_DISPLAY) {
        eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (surface_ != EGL_NO_SURFACE) {
            eglDestroySurface(display_, surface_);
            surface_ = EGL_NO_SURFACE;
        }
    }
    width_ = 1;
    height_ = 1;
}

bool GlContext::makeCurrent() {
    if (display_ == EGL_NO_DISPLAY || surface_ == EGL_NO_SURFACE || context_ == EGL_NO_CONTEXT) {
        return false;
    }
    if (eglGetCurrentContext() == context_ && eglGetCurrentSurface(EGL_DRAW) == surface_) {
        return true;
    }
    if (!eglMakeCurrent(display_, surface_, surface_, context_)) {
        EGLint err = eglGetError();
        LOGE("eglMakeCurrent failed: 0x%x", err);
        if (err == EGL_CONTEXT_LOST) {
            contextLost_ = true;
            destroy();
        }
        return false;
    }
    return true;
}

bool GlContext::swapBuffers() {
    if (display_ == EGL_NO_DISPLAY || surface_ == EGL_NO_SURFACE) {
        return false;
    }
    if (!eglSwapBuffers(display_, surface_)) {
        EGLint err = eglGetError();
        LOGE("eglSwapBuffers failed: 0x%x", err);
        if (err == EGL_CONTEXT_LOST) {
            contextLost_ = true;
            destroy();
        }
        return false;
    }
    EGLint w = 1, h = 1;
    eglQuerySurface(display_, surface_, EGL_WIDTH, &w);
    eglQuerySurface(display_, surface_, EGL_HEIGHT, &h);
    if (w > 0) width_ = w;
    if (h > 0) height_ = h;
    return true;
}

void GlContext::destroy() {
    destroyWindowSurface();
    if (display_ != EGL_NO_DISPLAY) {
        if (context_ != EGL_NO_CONTEXT) {
            eglDestroyContext(display_, context_);
            context_ = EGL_NO_CONTEXT;
        }
        eglTerminate(display_);
        display_ = EGL_NO_DISPLAY;
    }
    config_ = nullptr;
}

} // namespace heaven
