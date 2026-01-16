#ifndef MULTIPLAYER_H
#define MULTIPLAYER_H

#include <vector>
#include <string>
#include <mutex>
#include <cstdint>
#include <chrono>
#include <algorithm>

/**
 * Server-Authoritative Multiplayer State Manager
 *
 * In this architecture:
 * - Server is the single source of truth
 * - Client only sends inputs (joystick + ability)
 * - Client renders state received from server
 */

// === SERVER-CONTROLLED STATE ===

/**
 * Local player state (set by server, rendered by client)
 */
struct ServerPlayerState {
    float positionX = 0.0f;
    float positionY = 0.0f;
    float rotation = 0.0f;
    int health = 100;
    int maxHealth = 100;
    int score = 0;
    int coins = 0;
    bool isAlive = true;
    float abilityCooldown = 0.0f;
};

/**
 * Remote player state (controlled by server)
 */
struct RemotePlayer {
    int32_t playerId;
    float positionX;
    float positionY;
    float rotation;
    int health;
    bool isAlive;
    bool isAbilityActive;
    int activeUpgradeId;

    // Colors for rendering
    float colorR;
    float colorG;
    float colorB;
    float colorA;

    // Interpolation
    float targetX;
    float targetY;
    float targetRotation;
    int64_t lastUpdateTime;
};

/**
 * Enemy state (controlled by server)
 */
struct ServerEnemy {
    int32_t id;
    float positionX;
    float positionY;
    float rotation;
    float health;
    float maxHealth;
    bool isActive;
    bool isBoss;

    // Interpolation
    float targetX;
    float targetY;
    int64_t lastUpdateTime;
};

/**
 * Projectile state (controlled by server)
 */
struct ServerProjectile {
    int32_t id;
    int32_t ownerId;
    float positionX;
    float positionY;
    float velocityX;
    float velocityY;
    bool isActive;
};

/**
 * Map cell change from server
 */
struct MapChange {
    int x;
    int y;
    int type;
};

// === CLIENT INPUT (to send to server) ===

/**
 * Joystick input state
 */
struct JoystickInput {
    float inputX = 0.0f;  // -1.0 to 1.0
    float inputY = 0.0f;  // -1.0 to 1.0
};

/**
 * Game event for effects
 */
struct MultiplayerEvent {
    enum class Type {
        PLAYER_JOINED,
        PLAYER_LEFT,
        PLAYER_DIED,
        PLAYER_SCORED,
        PLAYER_DAMAGED,
        ENEMY_DAMAGED,
        ENEMY_KILLED,
        COIN_COLLECTED,
        WALL_DESTROYED,
        PROJECTILE_FIRED,
        ABILITY_USED,
        GAME_STARTED,
        GAME_ENDED
    };

    Type type;
    int32_t playerId;
    int32_t targetId;
    int data;
    int64_t timestamp;
};

/**
 * Server-Authoritative Multiplayer State Manager
 */
class MultiplayerState {
public:
    static MultiplayerState& getInstance() {
        static MultiplayerState instance;
        return instance;
    }

    // === CONNECTION STATE ===

    void setConnected(bool connected) {
        std::lock_guard<std::mutex> lock(mutex_);
        isConnected_ = connected;
    }
    bool isConnected() const { return isConnected_; }

    void setInGame(bool inGame) {
        std::lock_guard<std::mutex> lock(mutex_);
        isInGame_ = inGame;
    }
    bool isInGame() const { return isInGame_; }

    // === ROOM INFO ===

    void setRoomId(const std::string& roomId) {
        std::lock_guard<std::mutex> lock(mutex_);
        roomId_ = roomId;
    }
    const std::string& getRoomId() const { return roomId_; }

    void setLocalPlayerId(int32_t playerId) {
        std::lock_guard<std::mutex> lock(mutex_);
        localPlayerId_ = playerId;
    }
    int32_t getLocalPlayerId() const { return localPlayerId_; }

    // === MAP (Server-controlled) ===

    void setMapData(int width, int height, const int* cells) {
        std::lock_guard<std::mutex> lock(mutex_);
        mapWidth_ = width;
        mapHeight_ = height;
        mapData_.assign(cells, cells + (width * height));
        hasServerMap_ = true;
    }

    void setMapCell(int x, int y, int type) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (x >= 0 && x < mapWidth_ && y >= 0 && y < mapHeight_) {
            mapData_[y * mapWidth_ + x] = type;
        }
    }

    int getMapCell(int x, int y) const {
        std::lock_guard<std::mutex> lock(mutex_);
        if (x >= 0 && x < mapWidth_ && y >= 0 && y < mapHeight_) {
            return mapData_[y * mapWidth_ + x];
        }
        return 1; // Wall by default
    }

    bool hasServerMap() const { return hasServerMap_; }
    int getMapWidth() const { return mapWidth_; }
    int getMapHeight() const { return mapHeight_; }

    const std::vector<int>& getMapData() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return mapData_;
    }

    // === LOCAL PLAYER STATE (Server-authoritative) ===

    void setLocalPlayerState(float posX, float posY, float rotation,
                            int health, int maxHealth, int score, int coins,
                            bool isAlive, float abilityCooldown) {
        std::lock_guard<std::mutex> lock(mutex_);
        localPlayerState_.positionX = posX;
        localPlayerState_.positionY = posY;
        localPlayerState_.rotation = rotation;
        localPlayerState_.health = health;
        localPlayerState_.maxHealth = maxHealth;
        localPlayerState_.score = score;
        localPlayerState_.coins = coins;
        localPlayerState_.isAlive = isAlive;
        localPlayerState_.abilityCooldown = abilityCooldown;
    }

    ServerPlayerState getLocalPlayerState() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return localPlayerState_;
    }

    // === REMOTE PLAYERS (Server-controlled) ===

    void updateRemotePlayers(const float* data, int count) {
        std::lock_guard<std::mutex> lock(mutex_);
        remotePlayers_.clear();

        // Format: [id, x, y, rotation, health, isAlive, isAbilityActive, upgradeId, colorR, colorG, colorB, colorA]
        const int FLOATS_PER_PLAYER = 12;
        int playerCount = count / FLOATS_PER_PLAYER;

        for (int i = 0; i < playerCount; i++) {
            int offset = i * FLOATS_PER_PLAYER;
            RemotePlayer player;
            player.playerId = static_cast<int32_t>(data[offset]);
            player.positionX = data[offset + 1];
            player.positionY = data[offset + 2];
            player.rotation = data[offset + 3];
            player.health = static_cast<int>(data[offset + 4]);
            player.isAlive = data[offset + 5] > 0.5f;
            player.isAbilityActive = data[offset + 6] > 0.5f;
            player.activeUpgradeId = static_cast<int>(data[offset + 7]);
            player.colorR = data[offset + 8];
            player.colorG = data[offset + 9];
            player.colorB = data[offset + 10];
            player.colorA = data[offset + 11];

            player.targetX = player.positionX;
            player.targetY = player.positionY;
            player.targetRotation = player.rotation;
            player.lastUpdateTime = getCurrentTime();

            remotePlayers_.push_back(player);
        }
    }

    std::vector<RemotePlayer> getRemotePlayers() {
        std::lock_guard<std::mutex> lock(mutex_);

        // Apply interpolation
        int64_t currentTime = getCurrentTime();
        for (auto& player : remotePlayers_) {
            float t = calculateInterpolation(player.lastUpdateTime, currentTime);
            player.positionX += (player.targetX - player.positionX) * t;
            player.positionY += (player.targetY - player.positionY) * t;
            player.rotation += (player.targetRotation - player.rotation) * t;
        }

        return remotePlayers_;
    }

    int getRemotePlayerCount() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return static_cast<int>(remotePlayers_.size());
    }

    // === ENEMIES (Server-controlled) ===

    void updateEnemies(const float* data, int count) {
        std::lock_guard<std::mutex> lock(mutex_);
        enemies_.clear();

        // Format: [id, x, y, rotation, health, maxHealth, isActive, isBoss]
        const int FLOATS_PER_ENEMY = 8;
        int enemyCount = count / FLOATS_PER_ENEMY;

        for (int i = 0; i < enemyCount; i++) {
            int offset = i * FLOATS_PER_ENEMY;
            ServerEnemy enemy;
            enemy.id = static_cast<int32_t>(data[offset]);
            enemy.positionX = data[offset + 1];
            enemy.positionY = data[offset + 2];
            enemy.rotation = data[offset + 3];
            enemy.health = data[offset + 4];
            enemy.maxHealth = data[offset + 5];
            enemy.isActive = data[offset + 6] > 0.5f;
            enemy.isBoss = data[offset + 7] > 0.5f;

            enemy.targetX = enemy.positionX;
            enemy.targetY = enemy.positionY;
            enemy.lastUpdateTime = getCurrentTime();

            enemies_.push_back(enemy);
        }
    }

    std::vector<ServerEnemy> getEnemies() {
        std::lock_guard<std::mutex> lock(mutex_);

        // Apply interpolation
        int64_t currentTime = getCurrentTime();
        for (auto& enemy : enemies_) {
            float t = calculateInterpolation(enemy.lastUpdateTime, currentTime);
            enemy.positionX += (enemy.targetX - enemy.positionX) * t;
            enemy.positionY += (enemy.targetY - enemy.positionY) * t;
        }

        return enemies_;
    }

    int getEnemyCount() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return static_cast<int>(enemies_.size());
    }

    // === PROJECTILES (Server-controlled) ===

    void updateProjectiles(const float* data, int count) {
        std::lock_guard<std::mutex> lock(mutex_);
        projectiles_.clear();

        // Format: [id, ownerId, x, y, vx, vy, isActive]
        const int FLOATS_PER_PROJECTILE = 7;
        int projectileCount = count / FLOATS_PER_PROJECTILE;

        for (int i = 0; i < projectileCount; i++) {
            int offset = i * FLOATS_PER_PROJECTILE;
            ServerProjectile proj;
            proj.id = static_cast<int32_t>(data[offset]);
            proj.ownerId = static_cast<int32_t>(data[offset + 1]);
            proj.positionX = data[offset + 2];
            proj.positionY = data[offset + 3];
            proj.velocityX = data[offset + 4];
            proj.velocityY = data[offset + 5];
            proj.isActive = data[offset + 6] > 0.5f;

            projectiles_.push_back(proj);
        }
    }

    std::vector<ServerProjectile> getProjectiles() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return projectiles_;
    }

    int getProjectileCount() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return static_cast<int>(projectiles_.size());
    }

    // === CLIENT INPUT (to send to server) ===

    void setJoystickInput(float inputX, float inputY) {
        std::lock_guard<std::mutex> lock(mutex_);
        joystickInput_.inputX = inputX;
        joystickInput_.inputY = inputY;
    }

    JoystickInput getJoystickInput() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return joystickInput_;
    }

    void setAbilityPressed(bool pressed) {
        std::lock_guard<std::mutex> lock(mutex_);
        abilityPressed_ = pressed;
    }

    bool isAbilityPressed() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return abilityPressed_;
    }

    // === GAME TIME ===

    void setGameStartTime(int64_t time) {
        std::lock_guard<std::mutex> lock(mutex_);
        gameStartTime_ = time;
    }

    void setTimeLimit(int seconds) {
        std::lock_guard<std::mutex> lock(mutex_);
        timeLimit_ = seconds;
    }

    void setGameTime(float gameTime, float timeRemaining) {
        std::lock_guard<std::mutex> lock(mutex_);
        gameTime_ = gameTime;
        timeRemaining_ = timeRemaining;
    }

    float getGameTime() const { return gameTime_; }
    float getTimeRemaining() const { return timeRemaining_; }

    int getRemainingTime() const {
        if (!isInGame_ || timeLimit_ <= 0) return -1;
        return static_cast<int>(timeRemaining_);
    }

    // === EVENTS ===

    void addEvent(int type, int32_t playerId, int32_t targetId, int data) {
        std::lock_guard<std::mutex> lock(mutex_);
        MultiplayerEvent event;
        event.type = static_cast<MultiplayerEvent::Type>(type);
        event.playerId = playerId;
        event.targetId = targetId;
        event.data = data;
        event.timestamp = getCurrentTime();
        events_.push_back(event);

        if (events_.size() > 100) {
            events_.erase(events_.begin());
        }
    }

    std::vector<MultiplayerEvent> consumeEvents() {
        std::lock_guard<std::mutex> lock(mutex_);
        std::vector<MultiplayerEvent> events = std::move(events_);
        events_.clear();
        return events;
    }

    // === RESET ===

    void reset() {
        std::lock_guard<std::mutex> lock(mutex_);
        isConnected_ = false;
        isInGame_ = false;
        roomId_.clear();
        localPlayerId_ = 0;

        // Clear server state
        localPlayerState_ = ServerPlayerState();
        remotePlayers_.clear();
        enemies_.clear();
        projectiles_.clear();
        mapData_.clear();
        mapWidth_ = 0;
        mapHeight_ = 0;
        hasServerMap_ = false;

        // Clear input
        joystickInput_ = JoystickInput();
        abilityPressed_ = false;

        // Clear events
        events_.clear();

        // Reset time
        gameStartTime_ = 0;
        timeLimit_ = 0;
        gameTime_ = 0.0f;
        timeRemaining_ = 0.0f;
    }

private:
    MultiplayerState() = default;
    ~MultiplayerState() = default;
    MultiplayerState(const MultiplayerState&) = delete;
    MultiplayerState& operator=(const MultiplayerState&) = delete;

    int64_t getCurrentTime() const {
        return std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::system_clock::now().time_since_epoch()
        ).count();
    }

    float calculateInterpolation(int64_t lastUpdate, int64_t current) const {
        const float INTERPOLATION_SPEED = 0.15f;
        int64_t delta = current - lastUpdate;
        if (delta <= 0) return 0.0f;
        return std::min(1.0f, INTERPOLATION_SPEED * (delta / 16.0f));
    }

    mutable std::mutex mutex_;

    // Connection
    bool isConnected_ = false;
    bool isInGame_ = false;
    std::string roomId_;
    int32_t localPlayerId_ = 0;

    // Server-authoritative state
    ServerPlayerState localPlayerState_;
    std::vector<RemotePlayer> remotePlayers_;
    std::vector<ServerEnemy> enemies_;
    std::vector<ServerProjectile> projectiles_;

    // Map (server-controlled)
    std::vector<int> mapData_;
    int mapWidth_ = 0;
    int mapHeight_ = 0;
    bool hasServerMap_ = false;

    // Client input
    JoystickInput joystickInput_;
    bool abilityPressed_ = false;

    // Events
    std::vector<MultiplayerEvent> events_;

    // Time
    int64_t gameStartTime_ = 0;
    int timeLimit_ = 0;
    float gameTime_ = 0.0f;
    float timeRemaining_ = 0.0f;
};

#endif // MULTIPLAYER_H

