#include "Renderer.h"

#include <game-activity/native_app_glue/android_native_app_glue.h>
#include <GLES3/gl3.h>
#include <memory>
#include <vector>
#include <android/imagedecoder.h>
#include <cstdlib>
#include <ctime>
#include <queue>
#include <cmath>

#include "AndroidOut.h"
#include "Shader.h"
#include "Utility.h"
#include "TextureAsset.h"

//! executes glGetString and outputs the result to logcat
#define PRINT_GL_STRING(s) {aout << #s": "<< glGetString(s) << std::endl;}

#define PRINT_GL_STRING_AS_LIST(s) { \
std::istringstream extensionStream((const char *) glGetString(s));\
std::vector<std::string> extensionList(\
        std::istream_iterator<std::string>{extensionStream},\
        std::istream_iterator<std::string>());\
aout << #s":\n";\
for (auto& extension: extensionList) {\
    aout << extension << "\n";\
}\
aout << std::endl;\
}

//! Color for cornflower blue. Can be sent directly to glClearColor
#define CORNFLOWER_BLUE 100 / 255.f, 149 / 255.f, 237 / 255.f, 1

// Vertex shader
static const char *vertex = R"vertex(#version 300 es
in vec3 inPosition;
in vec2 inUV;

out vec2 fragUV;

uniform mat4 uProjection;
uniform vec2 uOffset;
uniform vec2 uScale;
uniform float uRotation;

void main() {
    fragUV = inUV;
    float s = sin(uRotation);
    float c = cos(uRotation);
    mat2 rot = mat2(c, s, -s, c);
    vec2 pos = rot * (inPosition.xy * uScale);
    gl_Position = uProjection * vec4(pos + uOffset, inPosition.z, 1.0);
}
)vertex";

// Fragment shader
static const char *fragment = R"fragment(#version 300 es
precision mediump float;

in vec2 fragUV;

uniform sampler2D uTexture;
uniform vec4 uColor;
uniform bool uIsCircle;

out vec4 outColor;

void main() {
    if (uIsCircle) {
        float dist = distance(fragUV, vec2(0.5, 0.5));
        if (dist > 0.5) {
            discard;
        }
    }
    outColor = uColor;
}
)fragment";

static constexpr float kProjectionHalfHeight = 2.f;
static constexpr float kProjectionNearPlane = -1.f;
static constexpr float kProjectionFarPlane = 1.f;

Renderer::~Renderer() {
    if (display_ != EGL_NO_DISPLAY) {
        eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (context_ != EGL_NO_CONTEXT) {
            eglDestroyContext(display_, context_);
            context_ = EGL_NO_CONTEXT;
        }
        if (surface_ != EGL_NO_SURFACE) {
            eglDestroySurface(display_, surface_);
            surface_ = EGL_NO_SURFACE;
        }
        eglTerminate(display_);
        display_ = EGL_NO_DISPLAY;
    }
}

void Renderer::render() {
    updateRenderArea();
    processAbility();
    updatePhysics();
    updateEnemies();
    updateProjectiles();

    if (shaderNeedsNewProjectionMatrix_) {
        float projectionMatrix[16] = {0};
        Utility::buildOrthographicMatrix(
                projectionMatrix,
                kProjectionHalfHeight,
                float(width_) / height_,
                kProjectionNearPlane,
                kProjectionFarPlane);

        shader_->setProjectionMatrix(projectionMatrix);
        shaderNeedsNewProjectionMatrix_ = false;
    }

    glClear(GL_COLOR_BUFFER_BIT);

    float aspect = (float)width_ / height_;
    float worldWidth = 2.0f * kProjectionHalfHeight * aspect;
    float worldHeight = 2.0f * kProjectionHalfHeight;

    // Draw Map
    shader_->setRotation(0.0f);
    for (int i = 0; i < MAP_WIDTH; ++i) {
        for (int j = 0; j < MAP_HEIGHT; ++j) {
            float x = (i + 0.5f) * cellWidth_ - worldWidth / 2.0f;
            float y = worldHeight / 2.0f - (j + 0.5f) * cellHeight_;
            shader_->setOffset(x, y);

            if (map_[i][j] == 1) { // Wall
                shader_->setIsCircle(false);
                shader_->setColor(0.15f, 0.15f, 0.15f, 1.0f);
                shader_->setScale(cellSize_, cellSize_);
                shader_->drawModel(*wallModel_);
            } else if (map_[i][j] == 2) { // Portal
                shader_->setIsCircle(true);
                shader_->setColor(0.0f, 1.0f, 1.0f, 0.8f);
                shader_->setScale(cellSize_, cellSize_);
                shader_->drawModel(*portalModel_);
            } else if (map_[i][j] == 3) { // Coin
                shader_->setIsCircle(true);
                shader_->setColor(1.0f, 0.84f, 0.0f, 1.0f); // Gold
                shader_->setScale(cellSize_ * 0.6f, cellSize_ * 0.6f);
                shader_->drawModel(*coinModel_);
            } else if (map_[i][j] == 4) { // Red Portal (BOSS)
                shader_->setIsCircle(true);
                shader_->setColor(1.0f, 0.0f, 0.0f, 0.8f);
                shader_->setScale(cellSize_, cellSize_);
                shader_->drawModel(*portalModel_);
            }
        }
    }

    // Draw Projectiles
    shader_->setIsCircle(true);
    shader_->setColor(1.0f, 1.0f, 0.0f, 1.0f); 
    shader_->setScale(0.03f, 0.03f);
    shader_->setRotation(0.0f);
    for (const auto& p : projectiles_) {
        if (p.active) {
            shader_->setOffset(p.position.x, p.position.y);
            shader_->drawModel(*projectileModel_);
        }
    }

    // Draw Enemies
    for (const auto& enemy : enemies_) {
        if (enemy.active) {
            shader_->setIsCircle(false);
            shader_->setColor(1.0f, 0.0f, 0.0f, 1.0f); 
            float s = enemy.isBoss ? cellSize_ * 3.0f : cellSize_ * 1.5f;
            shader_->setScale(s, s);
            shader_->setRotation(0.0f);
            shader_->setOffset(enemy.position.x, enemy.position.y);
            shader_->drawModel(*enemyModel_);
        }
    }

    // Draw Joystick
    if (joystickActive_) {
        shader_->setIsCircle(true);
        shader_->setScale(1.0f, 1.0f);
        shader_->setRotation(0.0f);
        shader_->setColor(0.0f, 0.0f, 0.0f, 0.3f);
        shader_->setOffset(joystickCenter_.x, joystickCenter_.y);
        shader_->drawModel(*joystickBaseModel_);
        shader_->setColor(1.0f, 1.0f, 1.0f, 0.5f);
        shader_->setOffset(joystickCenter_.x + joystickStick_.x, joystickCenter_.y + joystickStick_.y);
        shader_->drawModel(*joystickStickModel_);
    }

    // Draw Player
    shader_->setIsCircle(false);
    shader_->setColor(playerColor_.r, playerColor_.g, playerColor_.b, playerColor_.a);
    shader_->setOffset(circlePosition_.x, circlePosition_.y);
    shader_->setScale(1.0f, 1.0f);
    shader_->setRotation(playerRotation_);
    shader_->drawModel(*playerModel_);

    auto swapResult = eglSwapBuffers(display_, surface_);
    assert(swapResult == EGL_TRUE);
}

void Renderer::initRenderer() {
    constexpr EGLint attribs[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
            EGL_BLUE_SIZE, 8,
            EGL_GREEN_SIZE, 8,
            EGL_RED_SIZE, 8,
            EGL_DEPTH_SIZE, 24,
            EGL_NONE
    };

    auto display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    eglInitialize(display, nullptr, nullptr);

    EGLint numConfigs;
    eglChooseConfig(display, attribs, nullptr, 0, &numConfigs);

    std::unique_ptr<EGLConfig[]> supportedConfigs(new EGLConfig[numConfigs]);
    eglChooseConfig(display, attribs, supportedConfigs.get(), numConfigs, &numConfigs);

    auto config = *std::find_if(
            supportedConfigs.get(),
            supportedConfigs.get() + numConfigs,
            [&display](const EGLConfig &config) {
                EGLint red, green, blue, depth;
                if (eglGetConfigAttrib(display, config, EGL_RED_SIZE, &red)
                    && eglGetConfigAttrib(display, config, EGL_GREEN_SIZE, &green)
                    && eglGetConfigAttrib(display, config, EGL_BLUE_SIZE, &blue)
                    && eglGetConfigAttrib(display, config, EGL_DEPTH_SIZE, &depth)) {
                    return red == 8 && green == 8 && blue == 8 && depth == 24;
                }
                return false;
            });

    EGLint format;
    eglGetConfigAttrib(display, config, EGL_NATIVE_VISUAL_ID, &format);
    EGLSurface surface = eglCreateWindowSurface(display, config, app_->window, nullptr);

    EGLint contextAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLContext context = eglCreateContext(display, config, nullptr, contextAttribs);

    auto madeCurrent = eglMakeCurrent(display, surface, surface, context);
    assert(madeCurrent);

    display_ = display;
    surface_ = surface;
    context_ = context;

    width_ = -1;
    height_ = -1;

    updateRenderArea();

    shader_ = std::unique_ptr<Shader>(
            Shader::loadShader(vertex, fragment, "inPosition", "inUV", "uProjection", "uOffset", "uScale", "uRotation", "uColor", "uIsCircle"));
    assert(shader_);

    shader_->activate();
    glClearColor(CORNFLOWER_BLUE);
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);

    generateMap(true);
    createModels();
}

void Renderer::updateRenderArea() {
    EGLint width, height;
    eglQuerySurface(display_, surface_, EGL_WIDTH, &width);
    eglQuerySurface(display_, surface_, EGL_HEIGHT, &height);

    if (width != width_ || height != height_) {
        width_ = width;
        height_ = height;
        glViewport(0, 0, width, height);
        shaderNeedsNewProjectionMatrix_ = true;

        float aspect = (float)width_ / height_;
        float worldWidth = 2.0f * kProjectionHalfHeight * aspect;
        float worldHeight = 2.0f * kProjectionHalfHeight;
        cellWidth_ = worldWidth / MAP_WIDTH;
        cellHeight_ = worldHeight / MAP_HEIGHT;
        cellSize_ = std::min(cellWidth_, cellHeight_);
    }
}

void Renderer::generateMap(bool resetPosition, bool isBossLevel) {
    std::srand(std::time(nullptr));
    
    float aspect = (float)width_ / height_;
    float worldWidth = 2.0f * kProjectionHalfHeight * aspect;
    float worldHeight = 2.0f * kProjectionHalfHeight;

    int currentI = (int)((circlePosition_.x + worldWidth / 2.0f) / cellWidth_);
    int currentJ = (int)((worldHeight / 2.0f - circlePosition_.y) / cellHeight_);

    auto is_accessible = [&](int start_x, int start_y) {
        std::vector<std::vector<bool>> visited(MAP_WIDTH, std::vector<bool>(MAP_HEIGHT, false));
        std::queue<std::pair<int, int>> q;
        q.push({start_x, start_y});
        visited[start_x][start_y] = true;
        int count = 0;
        
        while(!q.empty()) {
            auto [cx, cy] = q.front();
            q.pop();
            count++;
            
            int dx[] = {0, 0, 1, -1};
            int dy[] = {1, -1, 0, 0};
            for(int i=0; i<4; ++i) {
                int nx = cx + dx[i];
                int ny = cy + dy[i];
                if(nx >= 0 && nx < MAP_WIDTH && ny >= 0 && ny < MAP_HEIGHT && !visited[nx][ny] && map_[nx][ny] != 1) {
                    visited[nx][ny] = true;
                    q.push({nx, ny});
                }
            }
        }
        
        int total_navigable = 0;
        for(int i=0; i<MAP_WIDTH; ++i)
            for(int j=0; j<MAP_HEIGHT; ++j)
                if(map_[i][j] != 1) total_navigable++;
                
        return count == total_navigable;
    };

    bool valid_map = false;
    int startI = resetPosition ? MAP_WIDTH / 2 : currentI;
    int startJ = resetPosition ? MAP_HEIGHT / 2 : currentJ;
    
    startI = std::max(1, std::min(MAP_WIDTH - 2, startI));
    startJ = std::max(1, std::min(MAP_HEIGHT - 2, startJ));

    while(!valid_map) {
        for (int i = 0; i < MAP_WIDTH; ++i) {
            for (int j = 0; j < MAP_HEIGHT; ++j) {
                if (i == 0 || i == MAP_WIDTH - 1 || j == 0 || j == MAP_HEIGHT - 1) {
                    map_[i][j] = 1;
                } else {
                    map_[i][j] = (std::rand() % 10 < 2) ? 1 : 0;
                }
            }
        }
        
        for(int i = startI - 1; i <= startI + 1; ++i) {
            for(int j = startJ - 1; j <= startJ + 1; ++j) {
                if(i > 0 && i < MAP_WIDTH - 1 && j > 0 && j < MAP_HEIGHT - 1) {
                    map_[i][j] = 0;
                }
            }
        }
        
        if (!isBossLevel) {
            // Normal Level Portals
            for (int p=0; p<4; ++p) {
                int pi = std::rand() % (MAP_WIDTH-2) + 1;
                int pj = std::rand() % (MAP_HEIGHT-2) + 1;
                if (map_[pi][pj] == 0) map_[pi][pj] = 2;
            }
            // ONE RED PORTAL (Boss Level)
            int ri = std::rand() % (MAP_WIDTH-2) + 1;
            int rj = std::rand() % (MAP_HEIGHT-2) + 1;
            if (map_[ri][rj] == 0) map_[ri][rj] = 4;
        } else {
            // Boss Level Portals (Only Blue to go back)
            for (int p=0; p<2; ++p) {
                int pi = std::rand() % (MAP_WIDTH-2) + 1;
                int pj = std::rand() % (MAP_HEIGHT-2) + 1;
                if (map_[pi][pj] == 0) map_[pi][pj] = 2;
            }
        }

        for (int c=0; c<20; ++c) {
            int ci = std::rand() % (MAP_WIDTH-2) + 1;
            int cj = std::rand() % (MAP_HEIGHT-2) + 1;
            if (map_[ci][cj] == 0) map_[ci][cj] = 3;
        }

        if(is_accessible(startI, startJ)) valid_map = true;
    }

    if (resetPosition) {
        circlePosition_.x = (startI + 0.5f) * cellWidth_ - worldWidth / 2.0f;
        circlePosition_.y = worldHeight / 2.0f - (startJ + 0.5f) * cellHeight_;
    }

    // Generate Fewer Enemies (Max 2)
    enemies_.clear();
    projectiles_.clear();
    auto now = std::chrono::steady_clock::now();
    if (!isBossLevel) {
        for (int e=0; e<2; ++e) {
            int ei = std::rand() % (MAP_WIDTH-2) + 1;
            int ej = std::rand() % (MAP_HEIGHT-2) + 1;
            if (map_[ei][ej] == 0 && (std::abs(ei - startI) > 8 || std::abs(ej - startJ) > 8)) {
                float ex = (ei + 0.5f) * cellWidth_ - worldWidth / 2.0f;
                float ey = worldHeight / 2.0f - (ej + 0.5f) * cellHeight_;
                enemies_.push_back({{ex, ey}, true, now, false, 1.0f});
            }
        }
    } else {
        // SPAWN BOSS
        int bi = std::rand() % (MAP_WIDTH-2) + 1;
        int bj = std::rand() % (MAP_HEIGHT-2) + 1;
        float bx = (bi + 0.5f) * cellWidth_ - worldWidth / 2.0f;
        float by = worldHeight / 2.0f - (bj + 0.5f) * cellHeight_;
        enemies_.push_back({{bx, by}, true, now, true, 10.0f});
    }
}

void Renderer::createModels() {
    auto assetManager = app_->activity->assetManager;
    auto spTexture = TextureAsset::loadAsset(assetManager, "android_robot.png");

    float r = circleRadius_;
    std::vector<Vertex> playerVertices = {
            Vertex(Vector3{r, 0, 0}, Vector2{1, 0.5f}),
            Vertex(Vector3{-r * 0.8f, r * 0.6f, 0}, Vector2{0, 1}),
            Vertex(Vector3{-r * 0.8f, -r * 0.6f, 0}, Vector2{0, 0})
    };
    std::vector<Index> playerIndices = {0, 1, 2};
    playerModel_ = std::make_unique<Model>(playerVertices, playerIndices, spTexture);

    std::vector<Index> quadIndices = {0, 1, 2, 0, 2, 3};
    std::vector<Vertex> quadVertices = {
            Vertex(Vector3{0.5f, 0.5f, 0}, Vector2{1, 1}),
            Vertex(Vector3{-0.5f, 0.5f, 0}, Vector2{0, 1}),
            Vertex(Vector3{-0.5f, -0.5f, 0}, Vector2{0, 0}),
            Vertex(Vector3{0.5f, -0.5f, 0}, Vector2{1, 0})
    };
    wallModel_ = std::make_unique<Model>(quadVertices, quadIndices, spTexture);
    portalModel_ = std::make_unique<Model>(quadVertices, quadIndices, spTexture);
    coinModel_ = std::make_unique<Model>(quadVertices, quadIndices, spTexture);
    enemyModel_ = std::make_unique<Model>(quadVertices, quadIndices, spTexture);
    projectileModel_ = std::make_unique<Model>(quadVertices, quadIndices, spTexture);

    float br = joystickBaseRadius_;
    std::vector<Vertex> baseVertices = {
            Vertex(Vector3{br, br, 0}, Vector2{1, 1}),
            Vertex(Vector3{-br, br, 0}, Vector2{0, 1}),
            Vertex(Vector3{-br, -br, 0}, Vector2{0, 0}),
            Vertex(Vector3{br, -br, 0}, Vector2{1, 0})
    };
    joystickBaseModel_ = std::make_unique<Model>(baseVertices, quadIndices, spTexture);

    float sr = joystickStickRadius_;
    std::vector<Vertex> stickVertices = {
            Vertex(Vector3{sr, sr, 0}, Vector2{1, 1}),
            Vertex(Vector3{-sr, sr, 0}, Vector2{0, 1}),
            Vertex(Vector3{-sr, -sr, 0}, Vector2{0, 0}),
            Vertex(Vector3{sr, -sr, 0}, Vector2{1, 0})
    };
    joystickStickModel_ = std::make_unique<Model>(stickVertices, quadIndices, spTexture);
}

bool Renderer::isColliding(float x, float y) {
    float aspect = (float)width_ / height_;
    float worldWidth = 2.0f * kProjectionHalfHeight * aspect;
    float worldHeight = 2.0f * kProjectionHalfHeight;
    float checkDist = circleRadius_ * 0.7f;
    float angles[] = {0, 0.785f, 1.57f, 2.356f, 3.14f, 3.926f, 4.71f, 5.497f};
    for (float angle : angles) {
        float px = x + std::cos(angle) * checkDist;
        float py = y + std::sin(angle) * checkDist;
        int i = (int)((px + worldWidth / 2.0f) / cellWidth_);
        int j = (int)((worldHeight / 2.0f - py) / cellHeight_);
        if (i < 0 || i >= MAP_WIDTH || j < 0 || j >= MAP_HEIGHT || map_[i][j] == 1) return true;
    }
    return false;
}

bool Renderer::isCollidingWithWalls(float x, float y) {
    float aspect = (float)width_ / height_;
    float worldWidth = 2.0f * kProjectionHalfHeight * aspect;
    float worldHeight = 2.0f * kProjectionHalfHeight;
    
    int i = (int)((x + worldWidth / 2.0f) / cellWidth_);
    int j = (int)((worldHeight / 2.0f - y) / cellHeight_);
    
    return (i < 0 || i >= MAP_WIDTH || j < 0 || j >= MAP_HEIGHT || map_[i][j] == 1);
}

void Renderer::checkPortal(float x, float y) {
    float aspect = (float)width_ / height_;
    float worldWidth = 2.0f * kProjectionHalfHeight * aspect;
    float worldHeight = 2.0f * kProjectionHalfHeight;
    int i = (int)((x + worldWidth / 2.0f) / cellWidth_);
    int j = (int)((worldHeight / 2.0f - y) / cellHeight_);

    if (i >= 0 && i < MAP_WIDTH && j >= 0 && j < MAP_HEIGHT) {
        if (map_[i][j] == 2) {
            generateMap(false, false);
        } else if (map_[i][j] == 4) {
            generateMap(false, true); // ENTER BOSS LEVEL
        } else if (map_[i][j] == 3) {
            map_[i][j] = 0;
            coins_ += coinMultiplier_;
        }
    }
}

void Renderer::updatePhysics() {
    if (!joystickActive_) return;
    float speed = 0.012f;
    float dx = joystickStick_.x / joystickBaseRadius_;
    float dy = joystickStick_.y / joystickBaseRadius_;
    float dist = std::sqrt(dx * dx + dy * dy);
    if (dist > 0.1f) playerRotation_ = std::atan2(dy, dx);
    float moveX = dx * speed, moveY = dy * speed;
    float nextX = circlePosition_.x + moveX, nextY = circlePosition_.y + moveY;
    if (!isColliding(nextX, nextY)) {
        circlePosition_.x = nextX;
        circlePosition_.y = nextY;
    } else {
        if (!isColliding(nextX, circlePosition_.y)) circlePosition_.x = nextX;
        if (!isColliding(circlePosition_.x, nextY)) circlePosition_.y = nextY;
    }
    checkPortal(circlePosition_.x, circlePosition_.y);
}

void Renderer::updateEnemies() {
    auto now = std::chrono::steady_clock::now();
    float aspect = (float)width_ / height_;
    float worldWidth = 2.0f * kProjectionHalfHeight * aspect;
    float worldHeight = 2.0f * kProjectionHalfHeight;

    for (auto& enemy : enemies_) {
        if (!enemy.active) continue;

        float dx = circlePosition_.x - enemy.position.x;
        float dy = circlePosition_.y - enemy.position.y;
        float dist = std::sqrt(dx * dx + dy * dy);

        // BOSS detection is higher
        float range = enemy.isBoss ? enemyDetectionRange_ * 3.0f : enemyDetectionRange_;
        float speed = enemy.isBoss ? enemySpeed_ * 0.8f : enemySpeed_;

        if (dist < range) {
            float moveX = (dx / dist) * speed;
            float moveY = (dy / dist) * speed;

            float nextX = enemy.position.x + moveX;
            float nextY = enemy.position.y + moveY;

            if (!isCollidingWithWalls(nextX, nextY)) {
                enemy.position.x = nextX;
                enemy.position.y = nextY;
            } else {
                int cooldown = enemy.isBoss ? bossWallDestroyCooldownSeconds_ : enemyWallDestroyCooldownSeconds_;
                if (std::chrono::duration_cast<std::chrono::seconds>(now - enemy.lastWallDestroyTime).count() >= cooldown) {
                    int i = (int)((nextX + worldWidth / 2.0f) / cellWidth_);
                    int j = (int)((worldHeight / 2.0f - nextY) / cellHeight_);
                    if (i > 0 && i < MAP_WIDTH - 1 && j > 0 && j < MAP_HEIGHT - 1 && map_[i][j] == 1) {
                        map_[i][j] = 0;
                        enemy.lastWallDestroyTime = now;
                    }
                }
            }
        }

        float playerHitDist = enemy.isBoss ? (circleRadius_ + cellSize_ * 1.5f) : (circleRadius_ + cellSize_ * 0.7f);
        if (dist < playerHitDist) {
            circlePosition_.x += (dx / dist) * 0.1f;
            circlePosition_.y += (dy / dist) * 0.1f;
        }
    }
}

void Renderer::updateProjectiles() {
    std::lock_guard<std::mutex> lock(projectileMutex_);
    for (auto& p : projectiles_) {
        if (!p.active) continue;

        p.position.x += p.velocity.x;
        p.position.y += p.velocity.y;

        if (isCollidingWithWalls(p.position.x, p.position.y)) {
            p.active = false;
            continue;
        }

        for (auto& enemy : enemies_) {
            if (!enemy.active) continue;
            float dx = p.position.x - enemy.position.x;
            float dy = p.position.y - enemy.position.y;
            float dist = std::sqrt(dx * dx + dy * dy);
            float hitDist = enemy.isBoss ? cellSize_ * 1.5f : cellSize_ * 0.75f;

            if (dist < hitDist) {
                p.active = false;
                if (enemy.isBoss) {
                    enemy.health -= 1.0f;
                    if (enemy.health <= 0) {
                        enemy.active = false;
                        coins_ += 100 * coinMultiplier_;
                    }
                } else {
                    enemy.active = false;
                    coins_ += 10 * coinMultiplier_;
                }
                break;
            }
        }
    }
}

void Renderer::fireProjectile() {
    auto now = std::chrono::steady_clock::now();
    if (std::chrono::duration_cast<std::chrono::milliseconds>(now - lastShootTime_).count() >= 250) {
        float vx = std::cos(playerRotation_) * projectileSpeed_;
        float vy = std::sin(playerRotation_) * projectileSpeed_;
        std::lock_guard<std::mutex> lock(projectileMutex_);
        projectiles_.push_back({{circlePosition_.x, circlePosition_.y}, {vx, vy}, true});
        lastShootTime_ = now;
    }
}

void Renderer::processAbility() {
    if (abilityActive_.load()) {
        if (activeUpgrade_ == UpgradeType::DRILL) {
            auto now = std::chrono::steady_clock::now();
            if (std::chrono::duration_cast<std::chrono::seconds>(now - lastDrillTime_).count() >= 20) {
                float aspect = (float)width_ / height_;
                float worldWidth = 2.0f * kProjectionHalfHeight * aspect;
                float worldHeight = 2.0f * kProjectionHalfHeight;
                float lookX = circlePosition_.x + std::cos(playerRotation_) * cellWidth_;
                float lookY = circlePosition_.y + std::sin(playerRotation_) * cellHeight_;
                int i = (int)((lookX + worldWidth / 2.0f) / cellWidth_);
                int j = (int)((worldHeight / 2.0f - lookY) / cellHeight_);
                
                for (auto& enemy : enemies_) {
                    if (enemy.active) {
                        float edx = enemy.position.x - lookX;
                        float edy = enemy.position.y - lookY;
                        if (std::sqrt(edx*edx + edy*edy) < cellSize_) {
                            if (enemy.isBoss) {
                                enemy.health -= 1.0f;
                                if (enemy.health <= 0) { enemy.active = false; coins_ += 100 * coinMultiplier_; }
                            } else {
                                enemy.active = false; coins_ += 10 * coinMultiplier_;
                            }
                            lastDrillTime_ = now;
                            return;
                        }
                    }
                }

                if (i > 0 && i < MAP_WIDTH - 1 && j > 0 && j < MAP_HEIGHT - 1 && map_[i][j] == 1) {
                    map_[i][j] = 0; lastDrillTime_ = now;
                }
            }
        } else if (activeUpgrade_ == UpgradeType::GUN) {
            fireProjectile();
        }
    }
}

int Renderer::getDrillCooldownSeconds() {
    auto now = std::chrono::steady_clock::now();
    int elapsed = std::chrono::duration_cast<std::chrono::seconds>(now - lastDrillTime_).count();
    return std::max(0, 20 - elapsed);
}

void Renderer::setUIZone(float left, float top, float right, float bottom) {
    uiZone_ = {left, top, right, bottom};
}

void Renderer::handleInput() {
    auto *inputBuffer = android_app_swap_input_buffers(app_);
    if (!inputBuffer) return;

    float aspect = (float)width_ / height_;
    float worldFactorX = 2.0f * kProjectionHalfHeight * aspect / width_;
    float worldFactorY = 2.0f * kProjectionHalfHeight / height_;

    for (auto i = 0; i < inputBuffer->motionEventsCount; i++) {
        auto &motionEvent = inputBuffer->motionEvents[i];
        int action = motionEvent.action & AMOTION_EVENT_ACTION_MASK;
        int pointerIndex = (motionEvent.action & AMOTION_EVENT_ACTION_POINTER_INDEX_MASK)
                >> AMOTION_EVENT_ACTION_POINTER_INDEX_SHIFT;

        if (action == AMOTION_EVENT_ACTION_DOWN || action == AMOTION_EVENT_ACTION_POINTER_DOWN) {
            int32_t pointerId = motionEvent.pointers[pointerIndex].id;
            float x = GameActivityPointerAxes_getX(&motionEvent.pointers[pointerIndex]);
            float y = GameActivityPointerAxes_getY(&motionEvent.pointers[pointerIndex]);
            float worldX = x * worldFactorX - kProjectionHalfHeight * aspect;
            float worldY = kProjectionHalfHeight - y * worldFactorY;

            bool inUI = (x > uiZone_.left && x < uiZone_.right && y > uiZone_.top && y < uiZone_.bottom);

            if (inUI) {
                abilityActive_ = true;
                abilityPointerId_ = pointerId;
            } else if (!joystickActive_) {
                joystickActive_ = true;
                joystickPointerId_ = pointerId;
                joystickCenter_ = {worldX, worldY};
                joystickStick_ = {0, 0};
            }
        } else if (action == AMOTION_EVENT_ACTION_MOVE) {
            for (int p = 0; p < motionEvent.pointerCount; p++) {
                int32_t pointerId = motionEvent.pointers[p].id;
                if (joystickActive_ && pointerId == joystickPointerId_) {
                    float x = GameActivityPointerAxes_getX(&motionEvent.pointers[p]);
                    float y = GameActivityPointerAxes_getY(&motionEvent.pointers[p]);
                    float worldX = x * worldFactorX - kProjectionHalfHeight * aspect;
                    float worldY = kProjectionHalfHeight - y * worldFactorY;

                    float dx = worldX - joystickCenter_.x;
                    float dy = worldY - joystickCenter_.y;
                    float dist = std::sqrt(dx * dx + dy * dy);
                    if (dist > joystickBaseRadius_) {
                        joystickStick_.x = (dx / dist) * joystickBaseRadius_;
                        joystickStick_.y = (dy / dist) * joystickBaseRadius_;
                    } else {
                        joystickStick_.x = dx;
                        joystickStick_.y = dy;
                    }
                    break;
                }
            }
        } else if (action == AMOTION_EVENT_ACTION_UP || action == AMOTION_EVENT_ACTION_POINTER_UP) {
            int32_t pointerId = motionEvent.pointers[pointerIndex].id;

            if (pointerId == abilityPointerId_) {
                abilityActive_ = false;
                abilityPointerId_ = -1;
            } else if (pointerId == joystickPointerId_) {
                joystickActive_ = false;
                joystickPointerId_ = -1;
                joystickStick_ = {0, 0};
            }
        } else if (action == AMOTION_EVENT_ACTION_CANCEL) {
            joystickActive_ = false;
            joystickPointerId_ = -1;
            abilityActive_ = false;
            abilityPointerId_ = -1;
            joystickStick_ = {0, 0};
        }
    }
    android_app_clear_motion_events(inputBuffer);
    android_app_clear_key_events(inputBuffer);
}
