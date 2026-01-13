#ifndef ANDROIDGLINVESTIGATIONS_RENDERER_H
#define ANDROIDGLINVESTIGATIONS_RENDERER_H

#include <EGL/egl.h>
#include <memory>
#include <vector>
#include <chrono>
#include <mutex>
#include <atomic>

#include "Model.h"
#include "Shader.h"

struct android_app;

enum class UpgradeType {
    NONE = 0,
    DRILL = 1,
    GUN = 2
};

struct Enemy {
    Vector2 position;
    bool active;
    std::chrono::steady_clock::time_point lastWallDestroyTime;
    bool isBoss;
    float health;
};

struct Projectile {
    Vector2 position;
    Vector2 velocity;
    bool active;
};

struct UIRect {
    float left, top, right, bottom;
};

class Renderer {
public:
    inline Renderer(android_app *pApp) :
            app_(pApp),
            display_(EGL_NO_DISPLAY),
            surface_(EGL_NO_SURFACE),
            context_(EGL_NO_CONTEXT),
            width_(0),
            height_(0),
            shaderNeedsNewProjectionMatrix_(true),
            circlePosition_({0, 0}),
            circleRadius_(0.05f),
            playerRotation_(0.0f),
            joystickActive_(false),
            joystickPointerId_(-1),
            joystickCenter_({0, 0}),
            joystickStick_({0, 0}),
            velocity_({0, 0}),
            coins_(0),
            coinMultiplier_(1),
            playerColor_({1.0f, 0.0f, 0.0f, 1.0f}),
            activeUpgrade_(UpgradeType::NONE),
            lastDrillTime_(std::chrono::steady_clock::now() - std::chrono::seconds(20)),
            lastShootTime_(std::chrono::steady_clock::now() - std::chrono::seconds(1)),
            abilityActive_(false),
            abilityPointerId_(-1) {
        initRenderer();
    }

    virtual ~Renderer();

    void handleInput();
    void render();

    // JNI Accessible methods
    int getCoins() const { return coins_; }
    void setCoins(int amount) { coins_ = amount; }
    void addCoins(int count) { coins_ += count; }
    void spendCoins(int count) { if (coins_ >= count) coins_ -= count; }
    void setPlayerColor(float r, float g, float b, float a) {
        playerColor_ = {r, g, b, a};
    }
    void setUpgrade(int upgradeId) {
        activeUpgrade_ = static_cast<UpgradeType>(upgradeId);
    }
    void setAbilityActive(bool active) { abilityActive_ = active; }
    int getDrillCooldownSeconds();
    
    int getMultiplier() const { return coinMultiplier_; }
    void setMultiplier(int amount) { coinMultiplier_ = amount; }
    void incrementMultiplier() { coinMultiplier_++; }

    void setUIZone(float left, float top, float right, float bottom);

private:
    void initRenderer();
    void updateRenderArea();
    void createModels();

    void generateMap(bool resetPosition = false, bool isBossLevel = false);
    bool isColliding(float x, float y);
    bool isCollidingWithWalls(float x, float y);
    void checkPortal(float x, float y);
    void updatePhysics();
    void updateEnemies();
    void updateProjectiles();
    void fireProjectile();
    void processAbility();

    android_app *app_;
    EGLDisplay display_;
    EGLSurface surface_;
    EGLContext context_;
    EGLint width_;
    EGLint height_;

    bool shaderNeedsNewProjectionMatrix_;

    std::unique_ptr<Shader> shader_;
    
    std::unique_ptr<Model> playerModel_;
    std::unique_ptr<Model> wallModel_;
    std::unique_ptr<Model> portalModel_;
    std::unique_ptr<Model> joystickBaseModel_;
    std::unique_ptr<Model> joystickStickModel_;
    std::unique_ptr<Model> coinModel_;
    std::unique_ptr<Model> enemyModel_;
    std::unique_ptr<Model> projectileModel_;

    Vector2 circlePosition_;
    float circleRadius_;
    float playerRotation_;

    static const int MAP_WIDTH = 40;
    static const int MAP_HEIGHT = 40;
    int map_[MAP_WIDTH][MAP_HEIGHT]; 
    float cellWidth_;
    float cellHeight_;
    float cellSize_;

    // Joystick state
    bool joystickActive_;
    int32_t joystickPointerId_;
    Vector2 joystickCenter_;
    Vector2 joystickStick_;
    Vector2 velocity_;
    
    float joystickBaseRadius_ = 0.4f;
    float joystickStickRadius_ = 0.15f;

    // Game state data
    int coins_;
    int coinMultiplier_;
    struct Color { float r, g, b, a; } playerColor_;

    UpgradeType activeUpgrade_;
    std::chrono::steady_clock::time_point lastDrillTime_;
    std::chrono::steady_clock::time_point lastShootTime_;

    // Enemies
    std::vector<Enemy> enemies_;
    float enemyDetectionRange_ = 1.5f;
    float enemySpeed_ = 0.004f;
    int enemyWallDestroyCooldownSeconds_ = 5;
    int bossWallDestroyCooldownSeconds_ = 2;

    // Projectiles
    std::vector<Projectile> projectiles_;
    float projectileSpeed_ = 0.05f;
    std::mutex projectileMutex_;

    // UI Dead Zones
    UIRect uiZone_ = {0,0,0,0};
    std::atomic<bool> abilityActive_;
    int32_t abilityPointerId_;
};

#endif //ANDROIDGLINVESTIGATIONS_RENDERER_H