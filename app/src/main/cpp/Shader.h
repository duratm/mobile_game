#ifndef ANDROIDGLINVESTIGATIONS_SHADER_H
#define ANDROIDGLINVESTIGATIONS_SHADER_H

#include <string>
#include <GLES3/gl3.h>

class Model;

class Shader {
public:
    static Shader *loadShader(
            const std::string &vertexSource,
            const std::string &fragmentSource,
            const std::string &positionAttributeName,
            const std::string &uvAttributeName,
            const std::string &projectionMatrixUniformName,
            const std::string &offsetUniformName,
            const std::string &scaleUniformName,
            const std::string &rotationUniformName,
            const std::string &colorUniformName,
            const std::string &isCircleUniformName);

    inline ~Shader() {
        if (program_) {
            glDeleteProgram(program_);
            program_ = 0;
        }
    }

    void activate() const;
    void deactivate() const;
    void drawModel(const Model &model) const;
    void setProjectionMatrix(float *projectionMatrix) const;
    void setOffset(float x, float y) const;
    void setScale(float x, float y) const;
    void setRotation(float rotation) const;
    void setColor(float r, float g, float b, float a) const;
    void setIsCircle(bool isCircle) const;

private:
    static GLuint loadShader(GLenum shaderType, const std::string &shaderSource);

    constexpr Shader(
            GLuint program,
            GLint position,
            GLint uv,
            GLint projectionMatrix,
            GLint offset,
            GLint scale,
            GLint rotation,
            GLint color,
            GLint isCircle)
            : program_(program),
              position_(position),
              uv_(uv),
              projectionMatrix_(projectionMatrix),
              offset_(offset),
              scale_(scale),
              rotation_(rotation),
              color_(color),
              isCircle_(isCircle) {}

    GLuint program_;
    GLint position_;
    GLint uv_;
    GLint projectionMatrix_;
    GLint offset_;
    GLint scale_;
    GLint rotation_;
    GLint color_;
    GLint isCircle_;
};

#endif //ANDROIDGLINVESTIGATIONS_SHADER_H