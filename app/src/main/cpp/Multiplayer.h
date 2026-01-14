#ifndef MULTIPLAYER_H
#define MULTIPLAYER_H

#include <vector>
#include <string>
#include <mutex>
#include <cstdint>
#include <chrono>
#include <algorithm>

/**
 * Represents another player in the multiplayer game.
 * Used for rendering and collision detection of remote players.
 */
struct RemotePlayer {
    int32_t playerId;      // Hashed player ID
    float positionX;
    float positionY;
    float velocityX;
    float velocityY;
    float rotation;
    int health;
    int score;
    bool isAlive;
    int activeAbility;

    // Interpolation data for smooth movement
    float targetX;
    float targetY;
    float targetRotation;
    int64_t lastUpdateTime;

    // Visual customization
    float colorR;
    float colorG;
    float colorB;
    float colorA;
    int skinId;
};

/**
 * Local player input state to be sent to server
 */
struct LocalPlayerInput {
    float inputX;
    float inputY;
    int action;  // 0=none, 1=ability, 2=jump, etc.
    int64_t timestamp;
};

/**
 * Game event from multiplayer
 */
struct MultiplayerEvent {
    enum class Type {
        PLAYER_JOINED,
        PLAYER_LEFT,
        PLAYER_DIED,
        PLAYER_SCORED,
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
 * Multiplayer state manager for the C++ game engine.
 * Handles synchronization of remote players and local input.
 */
class MultiplayerState {
public:
    static MultiplayerState& getInstance() {
        static MultiplayerState instance;
        return instance;
    }

    // --- Connection State ---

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

    // --- Room Info ---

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

    // --- Remote Players ---

    /**
     * Update remote players data from Kotlin side.
     * Data format: [playerId, x, y, rotation, health, isAlive, ...]
     */
    void updateRemotePlayers(const float* data, int count) {
        std::lock_guard<std::mutex> lock(mutex_);
        remotePlayers_.clear();

        // Each player has 6 floats: id, x, y, rotation, health, isAlive
        const int FLOATS_PER_PLAYER = 6;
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

            // Set interpolation targets
            player.targetX = player.positionX;
            player.targetY = player.positionY;
            player.targetRotation = player.rotation;
            player.lastUpdateTime = getCurrentTime();

            // Default colors (will be overridden by skin data)
            player.colorR = 0.0f;
            player.colorG = 0.5f;
            player.colorB = 1.0f;
            player.colorA = 1.0f;

            remotePlayers_.push_back(player);
        }
    }

    /**
     * Get remote players for rendering.
     * Applies interpolation for smooth movement.
     */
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

    /**
     * Get number of remote players
     */
    int getRemotePlayerCount() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return static_cast<int>(remotePlayers_.size());
    }

    // --- Local Input ---

    /**
     * Set local player input to be sent to server
     */
    void setLocalInput(float inputX, float inputY, int action) {
        std::lock_guard<std::mutex> lock(mutex_);
        localInput_.inputX = inputX;
        localInput_.inputY = inputY;
        localInput_.action = action;
        localInput_.timestamp = getCurrentTime();
    }

    /**
     * Get local input for Kotlin side to send
     */
    LocalPlayerInput getLocalInput() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return localInput_;
    }

    // --- Events ---

    /**
     * Add an event from Kotlin side
     */
    void addEvent(int type, int32_t playerId, int32_t targetId, int data) {
        std::lock_guard<std::mutex> lock(mutex_);
        MultiplayerEvent event;
        event.type = static_cast<MultiplayerEvent::Type>(type);
        event.playerId = playerId;
        event.targetId = targetId;
        event.data = data;
        event.timestamp = getCurrentTime();
        events_.push_back(event);

        // Keep only last 100 events
        if (events_.size() > 100) {
            events_.erase(events_.begin());
        }
    }

    /**
     * Get and clear pending events
     */
    std::vector<MultiplayerEvent> consumeEvents() {
        std::lock_guard<std::mutex> lock(mutex_);
        std::vector<MultiplayerEvent> events = std::move(events_);
        events_.clear();
        return events;
    }

    // --- Game State ---

    void setGameStartTime(int64_t time) {
        std::lock_guard<std::mutex> lock(mutex_);
        gameStartTime_ = time;
    }

    int64_t getGameStartTime() const { return gameStartTime_; }

    void setTimeLimit(int seconds) {
        std::lock_guard<std::mutex> lock(mutex_);
        timeLimit_ = seconds;
    }

    int getTimeLimit() const { return timeLimit_; }

    int getRemainingTime() const {
        if (!isInGame_ || timeLimit_ <= 0) return -1;
        int64_t elapsed = (getCurrentTime() - gameStartTime_) / 1000;
        return std::max(0, timeLimit_ - static_cast<int>(elapsed));
    }

    // --- Reset ---

    void reset() {
        std::lock_guard<std::mutex> lock(mutex_);
        isConnected_ = false;
        isInGame_ = false;
        roomId_.clear();
        localPlayerId_ = 0;
        remotePlayers_.clear();
        events_.clear();
        localInput_ = {};
        gameStartTime_ = 0;
        timeLimit_ = 0;
    }

private:
    MultiplayerState() = default;
    ~MultiplayerState() = default;
    MultiplayerState(const MultiplayerState&) = delete;
    MultiplayerState& operator=(const MultiplayerState&) = delete;

    int64_t getCurrentTime() const {
        // Returns current time in milliseconds
        // This is a placeholder - actual implementation depends on platform
        return std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::system_clock::now().time_since_epoch()
        ).count();
    }

    float calculateInterpolation(int64_t lastUpdate, int64_t current) const {
        // Smooth interpolation factor (0.0 to 1.0)
        // Adjust this for smoother or more responsive movement
        const float INTERPOLATION_SPEED = 0.15f;
        int64_t delta = current - lastUpdate;
        if (delta <= 0) return 0.0f;
        return std::min(1.0f, INTERPOLATION_SPEED * (delta / 16.0f)); // Normalized to ~60fps
    }

    mutable std::mutex mutex_;

    bool isConnected_ = false;
    bool isInGame_ = false;
    std::string roomId_;
    int32_t localPlayerId_ = 0;

    std::vector<RemotePlayer> remotePlayers_;
    std::vector<MultiplayerEvent> events_;
    LocalPlayerInput localInput_;

    int64_t gameStartTime_ = 0;
    int timeLimit_ = 0;
};

#endif // MULTIPLAYER_H

