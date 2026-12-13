#include "shader_program.h"

#include <android/log.h>
#include <vector>

#define LOG_TAG "HeavenShader"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace heaven {

ShaderProgram::~ShaderProgram() {
    destroy();
}

void ShaderProgram::destroy() {
    if (program_ != 0) {
        glDeleteProgram(program_);
        program_ = 0;
    }
}

GLuint ShaderProgram::compileStage(GLenum type, const char* src, const char* debugName) {
    if (!src) return 0;
    GLuint shader = glCreateShader(type);
    if (shader == 0) {
        LOGE("glCreateShader failed for %s (type=0x%x)", debugName ? debugName : "unknown", type);
        return 0;
    }
    glShaderSource(shader, 1, &src, nullptr);
    glCompileShader(shader);

    GLint compiled = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &compiled);
    if (compiled == GL_FALSE) {
        GLint infoLen = 0;
        glGetShaderiv(shader, GL_INFO_LOG_LENGTH, &infoLen);
        std::string infoLog;
        if (infoLen > 1) {
            std::vector<char> buf(static_cast<size_t>(infoLen));
            glGetShaderInfoLog(shader, infoLen, nullptr, buf.data());
            infoLog.assign(buf.data());
        }
        LOGE("Shader compile failed [%s] (0x%x): %s",
             debugName ? debugName : "unknown",
             type,
             infoLog.c_str());
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

bool ShaderProgram::compileAndLink(const char* vertexSrc, const char* fragmentSrc, const char* debugName) {
    destroy();

    GLuint vs = compileStage(GL_VERTEX_SHADER, vertexSrc, debugName);
    if (vs == 0) return false;

    GLuint fs = compileStage(GL_FRAGMENT_SHADER, fragmentSrc, debugName);
    if (fs == 0) {
        glDeleteShader(vs);
        return false;
    }

    GLuint prog = glCreateProgram();
    if (prog == 0) {
        glDeleteShader(vs);
        glDeleteShader(fs);
        return false;
    }

    glAttachShader(prog, vs);
    glAttachShader(prog, fs);
    glLinkProgram(prog);

    glDetachShader(prog, vs);
    glDetachShader(prog, fs);
    glDeleteShader(vs);
    glDeleteShader(fs);

    GLint linked = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &linked);
    if (linked == GL_FALSE) {
        GLint infoLen = 0;
        glGetProgramiv(prog, GL_INFO_LOG_LENGTH, &infoLen);
        std::string infoLog;
        if (infoLen > 1) {
            std::vector<char> buf(static_cast<size_t>(infoLen));
            glGetProgramInfoLog(prog, infoLen, nullptr, buf.data());
            infoLog.assign(buf.data());
        }
        LOGE("Program link failed [%s]: %s", debugName ? debugName : "unknown", infoLog.c_str());
        glDeleteProgram(prog);
        return false;
    }

    program_ = prog;
    return true;
}

GLint ShaderProgram::uniformLocation(const char* name) const {
    if (program_ == 0 || !name) return -1;
    return glGetUniformLocation(program_, name);
}

} // namespace heaven
