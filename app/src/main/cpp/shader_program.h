#pragma once

#include <GLES3/gl3.h>
#include <string>

namespace heaven {

class ShaderProgram {
public:
    ShaderProgram() = default;
    ~ShaderProgram();

    ShaderProgram(const ShaderProgram&) = delete;
    ShaderProgram& operator=(const ShaderProgram&) = delete;

    bool compileAndLink(const char* vertexSrc, const char* fragmentSrc, const char* debugName);
    void destroy();
    void invalidateWithoutGlDelete() { program_ = 0; }

    void use() const { glUseProgram(program_); }
    GLuint id() const { return program_; }
    bool isValid() const { return program_ != 0; }
    GLint uniformLocation(const char* name) const;

private:
    static GLuint compileStage(GLenum type, const char* src, const char* debugName);
    GLuint program_ = 0;
};

} // namespace heaven
