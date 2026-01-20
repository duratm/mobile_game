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
            circleRadius_(0.15f),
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
            abilityPointerId_(-1),
            mapWidth_(40),
            mapHeight_(40) {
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

    // Solo game mode methods
    bool isGameStarted() const { return gameStarted_; }
    bool isPlayerAlive() const { return playerAlive_; }
    int getDifficultyLevel() const { return difficultyLevel_; }
    int getPlayerHealth() const { return playerHealth_; }
    int getMaxPlayerHealth() const { return maxPlayerHealth_; }
    void startGame();
    void resetGame();
    void takeDamage(int amount = 1);

    void setUIZone(float left, float top, float right, float bottom);

private:
    void initRenderer();
    void updateRenderArea();
    void createModels();

    void generateMap(int width, int height, bool isBossLevel = false);
    bool isColliding(float x, float y);
    bool isCollidingWithWalls(float x, float y);
    void checkPortal(float x, float y);
    void updatePhysics();
    void updateEnemies();
    void updateProjectiles();
    void fireProjectile();
    void processAbility();

    // Multiplayer (Server-Authoritative)
    void updateMultiplayerState();

    // Coordinate conversion modes:
    // 0 = No conversion (server uses same world coordinates as client)
    // 1 = Cell-based with Y-down (origin top-left, Y increases down)
    // 2 = Cell-based with Y-up (origin top-left, Y increases up)
    static constexpr int COORD_MODE = 1;  // Try 0, 1, or 2 if positions are wrong

    // Coordinate conversion: Server <-> Client
    float serverToWorldX(float serverX) const {
        if (COORD_MODE == 0) return serverX;  // Direct pass-through
        return (serverX - mapWidth_ / 2.0f) * cellSize_;
    }
    float serverToWorldY(float serverY) const {
        if (COORD_MODE == 0) return serverY;  // Direct pass-through
        if (COORD_MODE == 1) return (mapHeight_ / 2.0f - serverY) * cellSize_;  // Y-down to Y-up
        return (serverY - mapHeight_ / 2.0f) * cellSize_;  // Y-up, just offset
    }

    // Helper for map access
    int getMapCell(int i, int j) const;
    void setMapCell(int i, int j, int value);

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

    int mapWidth_;
    int mapHeight_;
    std::vector<int> mapData_;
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

    // Solo game state
    bool gameStarted_ = false;    // Has the player started the current game
    bool playerAlive_ = true;     // Is the player currently alive
    int difficultyLevel_ = 0;     // Increases with each portal taken
    int playerHealth_ = 3;        // Player health points
    int maxPlayerHealth_ = 3;     // Maximum health

    UpgradeType activeUpgrade_;
    std::chrono::steady_clock::time_point lastDrillTime_;
    std::chrono::steady_clock::time_point lastShootTime_;

    // Enemies - Buffed for larger scale
    std::vector<Enemy> enemies_;
    float enemyDetectionRange_ = 8.0f; // Can see player across half the screen
    float enemySpeed_ = 0.06f;        // Fast enough to be a threat
    int enemyWallDestroyCooldownSeconds_ = 3;
    int bossWallDestroyCooldownSeconds_ = 1;

    // Projectiles
    std::vector<Projectile> projectiles_;
    float projectileSpeed_ = 0.2f;
    std::mutex projectileMutex_;

    // UI Dead Zones
    UIRect uiZone_ = {0,0,0,0};
    std::atomic<bool> abilityActive_;
    int32_t abilityPointerId_;
};

#endif //ANDROIDGLINVESTIGATIONS_RENDERER_H