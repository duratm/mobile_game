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
#include <algorithm>

#include "AndroidOut.h"
#include "Shader.h"
#include "Utility.h"
#include "TextureAsset.h"
#include "Multiplayer.h"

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

static constexpr float kProjectionHalfHeight = 10.0f;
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

int Renderer::getMapCell(int i, int j) const {
    if (i < 0 || i >= mapWidth_ || j < 0 || j >= mapHeight_) return 1;
    return mapData_[j * mapWidth_ + i];
}

void Renderer::setMapCell(int i, int j, int value) {
    if (i >= 0 && i < mapWidth_ && j >= 0 && j < mapHeight_) {
        mapData_[j * mapWidth_ + i] = value;
    }
}

void Renderer::render() {
    updateRenderArea();

    // In multiplayer, server controls game state
    bool isMultiplayer = MultiplayerState::getInstance().isInGame();

    if (isMultiplayer) {
        // Server-Authoritative: Update from server state, capture input
        updateMultiplayerState();
    } else {
        // Single-player: Local physics and AI
        // Only process game logic if game has started and player is alive
        if (gameStarted_ && playerAlive_) {
            processAbility();
            updatePhysics();
            updateEnemies();
            updateProjectiles();
        }
    }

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

    Vector2 camPos = circlePosition_;

    // Draw Map
    shader_->setRotation(0.0f);
    shader_->setScale(cellSize_, cellSize_);
    for (int i = 0; i < mapWidth_; ++i) {
        for (int j = 0; j < mapHeight_; ++j) {
            int cellType = getMapCell(i, j);
            if (cellType == 0) continue;

            float worldX = (i - mapWidth_ / 2.0f + 0.5f) * cellSize_;
            float worldY = (mapHeight_ / 2.0f - j - 0.5f) * cellSize_;
            
            shader_->setOffset(worldX - camPos.x, worldY - camPos.y);

            if (cellType == 1) { // Wall
                shader_->setIsCircle(false);
                shader_->setColor(0.15f, 0.15f, 0.15f, 1.0f);
                shader_->drawModel(*wallModel_);
            } else if (cellType == 2) { // Portal
                shader_->setIsCircle(true);
                shader_->setColor(0.0f, 1.0f, 1.0f, 0.8f);
                shader_->drawModel(*portalModel_);
            } else if (cellType == 3) { // Coin
                shader_->setIsCircle(true);
                shader_->setColor(1.0f, 0.84f, 0.0f, 1.0f);
                shader_->setScale(cellSize_ * 0.6f, cellSize_ * 0.6f);
                shader_->drawModel(*coinModel_);
                shader_->setScale(cellSize_, cellSize_);
            } else if (cellType == 4) { // Red Portal
                shader_->setIsCircle(true);
                shader_->setColor(1.0f, 0.0f, 0.0f, 0.8f);
                shader_->drawModel(*portalModel_);
            }
        }
    }

    // Draw Projectiles (use server state in multiplayer)
    shader_->setIsCircle(true);
    shader_->setColor(1.0f, 1.0f, 0.0f, 1.0f); 
    shader_->setScale(0.2f, 0.2f);
    shader_->setRotation(0.0f);
    if (isMultiplayer) {
        // Server-controlled projectiles
        auto serverProjectiles = MultiplayerState::getInstance().getProjectiles();
        for (const auto& p : serverProjectiles) {
            if (p.isActive) {
                // Convert server cell coordinates to client world coordinates
                float projWorldX = serverToWorldX(p.positionX);
                float projWorldY = serverToWorldY(p.positionY);
                shader_->setOffset(projWorldX - camPos.x, projWorldY - camPos.y);
                shader_->drawModel(*projectileModel_);
            }
        }
    } else {
        // Local projectiles (single-player)
        for (const auto& p : projectiles_) {
            if (p.active) {
                shader_->setOffset(p.position.x - camPos.x, p.position.y - camPos.y);
                shader_->drawModel(*projectileModel_);
            }
        }
    }

    // Draw Enemies (use server state in multiplayer)
    if (isMultiplayer) {
        // Server-controlled enemies
        auto serverEnemies = MultiplayerState::getInstance().getEnemies();
        for (const auto& enemy : serverEnemies) {
            if (enemy.isActive) {
                // Convert server cell coordinates to client world coordinates
                float enemyWorldX = serverToWorldX(enemy.positionX);
                float enemyWorldY = serverToWorldY(enemy.positionY);

                shader_->setIsCircle(false);
                shader_->setColor(1.0f, 0.0f, 0.0f, 1.0f);
                float s = enemy.isBoss ? cellSize_ * 2.0f : cellSize_ * 0.8f;
                shader_->setScale(s, s);
                shader_->setRotation(enemy.rotation);
                shader_->setOffset(enemyWorldX - camPos.x, enemyWorldY - camPos.y);
                shader_->drawModel(*enemyModel_);

                // Draw health bar for enemies with less than full health
                if (enemy.health < enemy.maxHealth && enemy.health > 0) {
                    float healthPercent = enemy.health / enemy.maxHealth;
                    shader_->setIsCircle(false);
                    shader_->setScale(s * healthPercent, 0.1f);
                    shader_->setRotation(0.0f);
                    shader_->setColor(1.0f - healthPercent, healthPercent, 0.0f, 1.0f);
                    shader_->setOffset(enemyWorldX - camPos.x, enemyWorldY - camPos.y + s * 0.7f);
                    shader_->drawModel(*wallModel_);
                }
            }
        }
    } else {
        // Local enemies (single-player)
        for (const auto& enemy : enemies_) {
            if (enemy.active) {
                shader_->setIsCircle(false);
                shader_->setColor(1.0f, 0.0f, 0.0f, 1.0f);
                float s = enemy.isBoss ? cellSize_ * 2.0f : cellSize_ * 0.8f;
                shader_->setScale(s, s);
                shader_->setRotation(0.0f);
                shader_->setOffset(enemy.position.x - camPos.x, enemy.position.y - camPos.y);
                shader_->drawModel(*enemyModel_);
            }
        }
    }

    // Draw Player
    shader_->setIsCircle(false);
    shader_->setColor(playerColor_.r, playerColor_.g, playerColor_.b, playerColor_.a);
    shader_->setOffset(0.0f, 0.0f); 
    shader_->setScale(1.0f, 1.0f);
    shader_->setRotation(playerRotation_);
    shader_->drawModel(*playerModel_);

    // Draw Remote Players (Multiplayer)
    if (MultiplayerState::getInstance().isInGame()) {
        auto remotePlayers = MultiplayerState::getInstance().getRemotePlayers();
        for (const auto& remotePlayer : remotePlayers) {
            if (remotePlayer.isAlive) {
                // Convert server cell coordinates to client world coordinates
                float remoteWorldX = serverToWorldX(remotePlayer.positionX);
                float remoteWorldY = serverToWorldY(remotePlayer.positionY);

                // Calculate position relative to camera (local player)
                float relX = remoteWorldX - camPos.x;
                float relY = remoteWorldY - camPos.y;

                // Draw the remote player
                shader_->setIsCircle(false);
                shader_->setColor(remotePlayer.colorR, remotePlayer.colorG, remotePlayer.colorB, remotePlayer.colorA);
                shader_->setScale(1.0f, 1.0f);
                shader_->setRotation(remotePlayer.rotation);
                shader_->setOffset(relX, relY);
                shader_->drawModel(*playerModel_);

                // Draw ability indicator if player is using ability
                if (remotePlayer.isAbilityActive && remotePlayer.activeUpgradeId > 0) {
                    shader_->setIsCircle(true);

                    if (remotePlayer.activeUpgradeId == 1) {
                        // Drill ability - show drilling indicator
                        shader_->setColor(1.0f, 0.5f, 0.0f, 0.7f); // Orange for drill
                        shader_->setScale(0.3f, 0.3f);
                        // Position in front of player based on rotation
                        float indicatorX = relX + std::cos(remotePlayer.rotation) * 0.8f;
                        float indicatorY = relY + std::sin(remotePlayer.rotation) * 0.8f;
                        shader_->setOffset(indicatorX, indicatorY);
                        shader_->drawModel(*projectileModel_);
                    } else if (remotePlayer.activeUpgradeId == 2) {
                        // Gun ability - show shooting indicator
                        shader_->setColor(1.0f, 1.0f, 0.0f, 0.9f); // Yellow for gun
                        shader_->setScale(0.2f, 0.2f);
                        // Position in front of player based on rotation
                        float indicatorX = relX + std::cos(remotePlayer.rotation) * 1.0f;
                        float indicatorY = relY + std::sin(remotePlayer.rotation) * 1.0f;
                        shader_->setOffset(indicatorX, indicatorY);
                        shader_->drawModel(*projectileModel_);
                    }
                }

                // Draw direction indicator (small triangle in front)
                shader_->setIsCircle(true);
                shader_->setColor(1.0f, 1.0f, 1.0f, 0.5f);
                shader_->setScale(0.15f, 0.15f);
                float dirX = relX + std::cos(remotePlayer.rotation) * 0.6f;
                float dirY = relY + std::sin(remotePlayer.rotation) * 0.6f;
                shader_->setOffset(dirX, dirY);
                shader_->drawModel(*projectileModel_);
            }
        }
    }

    // Draw Joystick
    if (joystickActive_) {
        shader_->setIsCircle(true);
        shader_->setScale(2.0f, 2.0f);
        shader_->setRotation(0.0f);
        shader_->setColor(0.0f, 0.0f, 0.0f, 0.3f);
        shader_->setOffset(joystickCenter_.x, joystickCenter_.y);
        shader_->drawModel(*joystickBaseModel_);
        shader_->setColor(1.0f, 1.0f, 1.0f, 0.5f);
        shader_->setOffset(joystickCenter_.x + joystickStick_.x, joystickCenter_.y + joystickStick_.y);
        shader_->drawModel(*joystickStickModel_);
    }

    auto swapResult = eglSwapBuffers(display_, surface_);
    assert(swapResult == EGL_TRUE);
}

/**
 * Server-Authoritative Multiplayer State Update
 * - Gets player position from server (not local physics)
 * - Captures joystick input to send to server
 * - Uses server-controlled map, enemies, projectiles
 *
 * COORDINATE SYSTEM NOTE:
 * Server uses cell-based coordinates: (x, y) where x=column, y=row, origin at top-left
 * Client uses world coordinates: origin at center, Y increases up
 * Conversion: worldX = (serverX - mapWidth/2 + 0.5) * cellSize
 *             worldY = (mapHeight/2 - serverY - 0.5) * cellSize
 */
void Renderer::updateMultiplayerState() {
    auto& mp = MultiplayerState::getInstance();

    // Use server map if available - must do this FIRST to get correct dimensions
    if (mp.hasServerMap()) {
        int serverMapWidth = mp.getMapWidth();
        int serverMapHeight = mp.getMapHeight();

        // Update local map dimensions
        if (serverMapWidth != mapWidth_ || serverMapHeight != mapHeight_) {
            mapWidth_ = serverMapWidth;
            mapHeight_ = serverMapHeight;
            mapData_.resize(mapWidth_ * mapHeight_);
        }

        // Copy map data from server
        const auto& serverMapData = mp.getMapData();
        for (size_t i = 0; i < serverMapData.size() && i < mapData_.size(); i++) {
            mapData_[i] = serverMapData[i];
        }
    }

    // Get local player state from server (authoritative position)
    auto playerState = mp.getLocalPlayerState();

    // Convert server cell coordinates to client world coordinates
    circlePosition_.x = serverToWorldX(playerState.positionX);
    circlePosition_.y = serverToWorldY(playerState.positionY);
    playerRotation_ = playerState.rotation;
    coins_ = playerState.coins;

    // Capture joystick input to send to server
    if (joystickActive_) {
        float inputX = joystickStick_.x / joystickBaseRadius_;
        float inputY = joystickStick_.y / joystickBaseRadius_;
        mp.setJoystickInput(inputX, inputY);
    } else {
        mp.setJoystickInput(0.0f, 0.0f);
    }

    // Capture ability button state
    mp.setAbilityPressed(abilityActive_);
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

    cellSize_ = 1.0f; 

    updateRenderArea();

    shader_ = std::unique_ptr<Shader>(
            Shader::loadShader(vertex, fragment, "inPosition", "inUV", "uProjection", "uOffset", "uScale", "uRotation", "uColor", "uIsCircle"));
    assert(shader_);

    shader_->activate();
    glClearColor(CORNFLOWER_BLUE);
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);

    std::srand(std::time(nullptr));
    int initialSize = 30 + (std::rand() % 31); // 30 to 60
    generateMap(initialSize, initialSize);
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
    }
}

void Renderer::generateMap(int width, int height, bool isBossLevel) {
    mapWidth_ = width;
    mapHeight_ = height;
    mapData_.assign(width * height, 0);

    // In multiplayer mode, server provides the map - don't generate locally
    if (MultiplayerState::getInstance().isInGame() && MultiplayerState::getInstance().hasServerMap()) {
        // Use server-provided map instead of generating
        mapWidth_ = MultiplayerState::getInstance().getMapWidth();
        mapHeight_ = MultiplayerState::getInstance().getMapHeight();
        const auto& serverMap = MultiplayerState::getInstance().getMapData();
        mapData_.assign(serverMap.begin(), serverMap.end());
        return;
    }

    auto is_accessible = [&](int start_x, int start_y) {
        std::vector<bool> visited(mapWidth_ * mapHeight_, false);
        std::queue<std::pair<int, int>> q;
        q.push({start_x, start_y});
        visited[start_y * mapWidth_ + start_x] = true;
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
                if(nx >= 0 && nx < mapWidth_ && ny >= 0 && ny < mapHeight_ && !visited[ny * mapWidth_ + nx] && getMapCell(nx, ny) != 1) {
                    visited[ny * mapWidth_ + nx] = true;
                    q.push({nx, ny});
                }
            }
        }
        
        int total_navigable = 0;
        for(int i=0; i<mapWidth_; ++i)
            for(int j=0; j<mapHeight_; ++j)
                if(getMapCell(i, j) != 1) total_navigable++;
                
        return count == total_navigable;
    };

    int startI = mapWidth_ / 2;
    int startJ = mapHeight_ / 2;
    
    bool valid_map = false;
    while(!valid_map) {
        for (int i = 0; i < mapWidth_; ++i) {
            for (int j = 0; j < mapHeight_; ++j) {
                if (i == 0 || i == mapWidth_ - 1 || j == 0 || j == mapHeight_ - 1) {
                    setMapCell(i, j, 1);
                } else {
                    setMapCell(i, j, (std::rand() % 10 < 2) ? 1 : 0);
                }
            }
        }
        
        for(int i = startI - 1; i <= startI + 1; ++i) {
            for(int j = startJ - 1; j <= startJ + 1; ++j) {
                if(i > 0 && i < mapWidth_ - 1 && j > 0 && j < mapHeight_ - 1) {
                    setMapCell(i, j, 0);
                }
            }
        }
        
        if (!isBossLevel) {
            for (int p=0; p<4; ++p) {
                int pi = std::rand() % (mapWidth_-2) + 1;
                int pj = std::rand() % (mapHeight_-2) + 1;
                if (getMapCell(pi, pj) == 0) setMapCell(pi, pj, 2);
            }
            int ri = std::rand() % (mapWidth_-2) + 1;
            int rj = std::rand() % (mapHeight_-2) + 1;
            if (getMapCell(ri, rj) == 0) setMapCell(ri, rj, 4);
        } else {
            for (int p=0; p<2; ++p) {
                int pi = std::rand() % (mapWidth_-2) + 1;
                int pj = std::rand() % (mapHeight_-2) + 1;
                if (getMapCell(pi, pj) == 0) setMapCell(pi, pj, 2);
            }
        }

        for (int c=0; c<20; ++c) {
            int ci = std::rand() % (mapWidth_-2) + 1;
            int cj = std::rand() % (mapHeight_-2) + 1;
            if (getMapCell(ci, cj) == 0) setMapCell(ci, cj, 3);
        }

        if(is_accessible(startI, startJ)) valid_map = true;
    }

    circlePosition_.x = (startI - mapWidth_ / 2.0f + 0.5f) * cellSize_;
    circlePosition_.y = (mapHeight_ / 2.0f - startJ - 0.5f) * cellSize_;

    enemies_.clear();
    projectiles_.clear();
    auto now = std::chrono::steady_clock::now();

    // Scale difficulty based on difficulty level
    // Base enemy count increases with difficulty
    int baseEnemyCount = 3 + difficultyLevel_;
    // Enemy speed increases with difficulty (up to 2x at difficulty 10)
    float difficultySpeedMult = 1.0f + (difficultyLevel_ * 0.1f);
    if (difficultySpeedMult > 2.0f) difficultySpeedMult = 2.0f;

    if (!isBossLevel) {
        int enemyCount = baseEnemyCount + (std::rand() % 5); // base + 0-4 random enemies
        for (int e=0; e<enemyCount; ++e) {
            int ei = std::rand() % (mapWidth_-2) + 1;
            int ej = std::rand() % (mapHeight_-2) + 1;
            if (getMapCell(ei, ej) == 0 && (std::abs(ei - startI) > 5 || std::abs(ej - startJ) > 5)) {
                float ex = (ei - mapWidth_ / 2.0f + 0.5f) * cellSize_;
                float ey = (mapHeight_ / 2.0f - ej - 0.5f) * cellSize_;
                // Scale enemy health with difficulty
                float enemyHealth = 1.0f + (difficultyLevel_ * 0.2f);
                enemies_.push_back({{ex, ey}, true, now, false, enemyHealth});
            }
        }
    } else {
        int bi = std::rand() % (mapWidth_-2) + 1;
        int bj = std::rand() % (mapHeight_-2) + 1;
        float bx = (bi - mapWidth_ / 2.0f + 0.5f) * cellSize_;
        float by = (mapHeight_ / 2.0f - bj - 0.5f) * cellSize_;
        // Boss health scales with difficulty
        float bossHealth = 20.0f + (difficultyLevel_ * 5.0f);
        enemies_.push_back({{bx, by}, true, now, true, bossHealth});

        // Add minions in boss levels at higher difficulties
        if (difficultyLevel_ >= 3) {
            int minionCount = difficultyLevel_ / 2;
            for (int m = 0; m < minionCount; ++m) {
                int mi = std::rand() % (mapWidth_-2) + 1;
                int mj = std::rand() % (mapHeight_-2) + 1;
                if (getMapCell(mi, mj) == 0 && (std::abs(mi - startI) > 3 || std::abs(mj - startJ) > 3)) {
                    float mx = (mi - mapWidth_ / 2.0f + 0.5f) * cellSize_;
                    float my = (mapHeight_ / 2.0f - mj - 0.5f) * cellSize_;
                    enemies_.push_back({{mx, my}, true, now, false, 1.0f + (difficultyLevel_ * 0.2f)});
                }
            }
        }
    }

    // Store the difficulty speed multiplier for use in updateEnemies
    enemySpeed_ = 0.06f * difficultySpeedMult;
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
    float r = circleRadius_;
    float angles[] = {0, 0.785f, 1.57f, 2.356f, 3.14f, 3.926f, 4.71f, 5.497f};
    
    for (int k = -1; k < 8; ++k) {
        float px = x, py = y;
        if (k >= 0) {
            px += std::cos(angles[k]) * r;
            py += std::sin(angles[k]) * r;
        }
        
        int i = (int)std::floor(px / cellSize_ + mapWidth_ / 2.0f);
        int j = (int)std::floor(mapHeight_ / 2.0f - py / cellSize_);
        
        if (getMapCell(i, j) == 1) return true;
    }
    return false;
}

bool Renderer::isCollidingWithWalls(float x, float y) {
    float r = cellSize_ * 0.4f;
    float angles[] = {0, 1.57f, 3.14f, 4.71f};
    for (int k = -1; k < 4; ++k) {
        float px = x, py = y;
        if (k >= 0) {
            px += std::cos(angles[k]) * r;
            py += std::sin(angles[k]) * r;
        }
        int i = (int)std::floor(px / cellSize_ + mapWidth_ / 2.0f);
        int j = (int)std::floor(mapHeight_ / 2.0f - py / cellSize_);
        if (getMapCell(i, j) == 1) return true;
    }
    return false;
}

void Renderer::checkPortal(float x, float y) {
    int i = (int)std::floor(x / cellSize_ + mapWidth_ / 2.0f);
    int j = (int)std::floor(mapHeight_ / 2.0f - y / cellSize_);

    int cellType = getMapCell(i, j);
    if (cellType == 2) {
        // Regular portal - increase difficulty
        difficultyLevel_++;
        int newSize = 30 + (std::rand() % 31); // Random size between 30 and 60
        generateMap(newSize, newSize, false);
    } else if (cellType == 4) {
        // Boss portal - significant difficulty increase
        difficultyLevel_ += 2;
        int bossSize = 15 + (std::rand() % 11); // Random boss size between 15 and 25
        generateMap(bossSize, bossSize, true);
    } else if (cellType == 3) {
        setMapCell(i, j, 0);
        coins_ += coinMultiplier_;
    }
}

void Renderer::updatePhysics() {
    float velX = 0.0f, velY = 0.0f;

    // In multiplayer, physics are handled by server
    // Just capture input and let updateMultiplayerState handle the rest
    if (MultiplayerState::getInstance().isInGame()) {
        // Input is captured in updateMultiplayerState
        return;
    }

    if (!joystickActive_) {
        return;
    }
    float speed = 0.12f;
    float dx = joystickStick_.x / joystickBaseRadius_;
    float dy = joystickStick_.y / joystickBaseRadius_;
    float dist = std::sqrt(dx * dx + dy * dy);
    if (dist > 0.1f) playerRotation_ = std::atan2(dy, dx);
    float moveX = dx * speed, moveY = dy * speed;
    velX = moveX;
    velY = moveY;

    float nextX = circlePosition_.x + moveX;
    float nextY = circlePosition_.y + moveY;
    
    if (!isColliding(nextX, circlePosition_.y)) {
        circlePosition_.x = nextX;
    }
    if (!isColliding(circlePosition_.x, nextY)) {
        circlePosition_.y = nextY;
    }

    checkPortal(circlePosition_.x, circlePosition_.y);
}

void Renderer::updateEnemies() {
    auto now = std::chrono::steady_clock::now();

    for (auto& enemy : enemies_) {
        if (!enemy.active) continue;

        float dx = circlePosition_.x - enemy.position.x;
        float dy = circlePosition_.y - enemy.position.y;
        float dist = std::sqrt(dx * dx + dy * dy);

        float range = enemy.isBoss ? enemyDetectionRange_ * 2.0f : enemyDetectionRange_;
        float speed = enemy.isBoss ? enemySpeed_ * 0.8f : enemySpeed_;

        if (dist < range) {
            float moveX = (dx / dist) * speed;
            float moveY = (dy / dist) * speed;

            float nextX = enemy.position.x + moveX;
            float nextY = enemy.position.y + moveY;

            bool blockedX = isCollidingWithWalls(nextX, enemy.position.y);
            bool blockedY = isCollidingWithWalls(enemy.position.x, nextY);

            if (!blockedX) enemy.position.x = nextX;
            if (!blockedY) enemy.position.y = nextY;

            if (blockedX || blockedY) {
                int cooldown = enemy.isBoss ? bossWallDestroyCooldownSeconds_ : enemyWallDestroyCooldownSeconds_;
                if (std::chrono::duration_cast<std::chrono::seconds>(now - enemy.lastWallDestroyTime).count() >= cooldown) {
                    int i = (int)std::floor((enemy.position.x + (dx/dist)*cellSize_*0.6f) / cellSize_ + mapWidth_ / 2.0f);
                    int j = (int)std::floor(mapHeight_ / 2.0f - (enemy.position.y + (dy/dist)*cellSize_*0.6f) / cellSize_);
                    if (getMapCell(i, j) == 1) {
                        setMapCell(i, j, 0);
                        enemy.lastWallDestroyTime = now;
                    }
                }
            }
        }

        float playerHitDist = enemy.isBoss ? (circleRadius_ + cellSize_ * 1.5f) : (circleRadius_ + cellSize_ * 0.7f);
        if (dist < playerHitDist) {
            // Player takes damage from enemy collision
            static auto lastDamageTime = std::chrono::steady_clock::now() - std::chrono::seconds(2);
            auto currentTime = std::chrono::steady_clock::now();

            // Invincibility frames: can only take damage every 1 second
            if (std::chrono::duration_cast<std::chrono::milliseconds>(currentTime - lastDamageTime).count() >= 1000) {
                int damage = enemy.isBoss ? 2 : 1;
                takeDamage(damage);
                lastDamageTime = currentTime;

                // If player is still alive, apply knockback
                if (playerAlive_) {
                    float knockbackForce = enemy.isBoss ? 1.2f : 0.6f;
                    float kx = (dx / dist) * knockbackForce;
                    float ky = (dy / dist) * knockbackForce;

                    if (!isColliding(circlePosition_.x + kx, circlePosition_.y)) circlePosition_.x += kx;
                    if (!isColliding(circlePosition_.x, circlePosition_.y + ky)) circlePosition_.y += ky;
                }
            }
        }
    }
}

void Renderer::updateProjectiles() {
    std::lock_guard<std::mutex> lock(projectileMutex_);
    for (auto& p : projectiles_) {
        if (!p.active) continue;

        p.position.x += p.velocity.x;
        p.position.y += p.velocity.y;

        int i = (int)std::floor(p.position.x / cellSize_ + mapWidth_ / 2.0f);
        int j = (int)std::floor(mapHeight_ / 2.0f - p.position.y / cellSize_);
        if (getMapCell(i, j) == 1) {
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
                float lookX = circlePosition_.x + std::cos(playerRotation_) * cellSize_;
                float lookY = circlePosition_.y + std::sin(playerRotation_) * cellSize_;
                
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

                int i = (int)std::floor(lookX / cellSize_ + mapWidth_ / 2.0f);
                int j = (int)std::floor(mapHeight_ / 2.0f - lookY / cellSize_);
                if (getMapCell(i, j) == 1) {
                    setMapCell(i, j, 0); lastDrillTime_ = now;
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

void Renderer::startGame() {
    if (gameStarted_ && playerAlive_) return; // Already playing

    gameStarted_ = true;
    playerAlive_ = true;
    playerHealth_ = maxPlayerHealth_;
    difficultyLevel_ = 0;

    // Generate a fresh map
    int initialSize = 30 + (std::rand() % 31);
    generateMap(initialSize, initialSize, false);
}

void Renderer::resetGame() {
    gameStarted_ = false;
    playerAlive_ = true;
    playerHealth_ = maxPlayerHealth_;
    difficultyLevel_ = 0;
    enemies_.clear();
    projectiles_.clear();

    // Generate a fresh map for next game
    int initialSize = 30 + (std::rand() % 31);
    generateMap(initialSize, initialSize, false);
}

void Renderer::takeDamage(int amount) {
    if (!playerAlive_) return;

    playerHealth_ -= amount;
    if (playerHealth_ <= 0) {
        playerHealth_ = 0;
        playerAlive_ = false;
        gameStarted_ = false; // Game ends
    }
}

