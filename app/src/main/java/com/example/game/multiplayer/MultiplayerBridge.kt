package com.example.game.multiplayer

/**
 * Native bridge for multiplayer functionality.
 * Provides JNI methods to communicate with the C++ multiplayer state.
 */
object MultiplayerBridge {

    init {
        System.loadLibrary("game")
    }

    // --- Connection State ---

    external fun setConnectedNative(connected: Boolean)
    external fun isConnectedNative(): Boolean
    external fun setInGameNative(inGame: Boolean)
    external fun isInGameNative(): Boolean

    // --- Room Info ---

    external fun setRoomIdNative(roomId: String)
    external fun setLocalPlayerIdNative(playerId: Int)

    // --- Remote Players ---

    /**
     * Update remote players data in native engine.
     * Data format: [playerId, x, y, rotation, health, isAlive, ...]
     */
    external fun updateRemotePlayersNative(data: FloatArray)
    external fun getRemotePlayerCountNative(): Int

    /**
     * Get remote players data from native engine for rendering.
     * Returns: [id, x, y, rotation, health, isAlive, colorR, colorG, colorB, colorA] per player
     */
    external fun getRemotePlayersDataNative(): FloatArray

    // --- Local Input ---

    /**
     * Get local player input from native engine.
     * Returns: [inputX, inputY, action, timestamp]
     */
    external fun getLocalInputNative(): FloatArray
    external fun setLocalInputNative(inputX: Float, inputY: Float, action: Int)

    // --- Events ---

    /**
     * Add a multiplayer event to native engine.
     * Types: 0=PLAYER_JOINED, 1=PLAYER_LEFT, 2=PLAYER_DIED, 3=PLAYER_SCORED,
     *        4=ABILITY_USED, 5=GAME_STARTED, 6=GAME_ENDED
     */
    external fun addEventNative(type: Int, playerId: Int, targetId: Int, data: Int)

    /**
     * Consume events from native engine.
     * Returns: [type, playerId, targetId, data] per event
     */
    external fun consumeEventsNative(): IntArray

    // --- Game State ---

    external fun setGameStartTimeNative(time: Long)
    external fun setTimeLimitNative(seconds: Int)
    external fun getRemainingTimeNative(): Int

    // --- Reset ---

    external fun resetNative()

    // --- High-level convenience methods ---

    /**
     * Sync remote players from Kotlin ViewModel to native engine
     */
    fun syncRemotePlayers(players: List<PlayerState>) {
        val data = mutableListOf<Float>()
        for (player in players) {
            data.add(player.playerId.hashCode().toFloat())
            data.add(player.positionX)
            data.add(player.positionY)
            data.add(player.rotation)
            data.add(player.health.toFloat())
            data.add(if (player.isAlive) 1f else 0f)
        }
        updateRemotePlayersNative(data.toFloatArray())
    }

    /**
     * Get local input as a data class
     */
    fun getLocalInput(): LocalInput {
        val data = getLocalInputNative()
        return LocalInput(
            inputX = data[0],
            inputY = data[1],
            action = data[2].toInt(),
            timestamp = data[3].toLong()
        )
    }

    /**
     * Process events from native and convert to Kotlin types
     */
    fun consumeEvents(): List<NativeEvent> {
        val data = consumeEventsNative()
        val events = mutableListOf<NativeEvent>()
        val INTS_PER_EVENT = 4

        for (i in 0 until data.size step INTS_PER_EVENT) {
            events.add(NativeEvent(
                type = NativeEventType.entries[data[i]],
                playerId = data[i + 1],
                targetId = data[i + 2],
                data = data[i + 3]
            ))
        }
        return events
    }

    /**
     * Setup multiplayer session
     */
    fun setupSession(roomId: String, localPlayerId: String, timeLimit: Int) {
        setRoomIdNative(roomId)
        setLocalPlayerIdNative(localPlayerId.hashCode())
        setTimeLimitNative(timeLimit)
        setConnectedNative(true)
    }

    /**
     * Start the game
     */
    fun startGame() {
        setGameStartTimeNative(System.currentTimeMillis())
        setInGameNative(true)
        addEventNative(NativeEventType.GAME_STARTED.ordinal, 0, 0, 0)
    }

    /**
     * End the game
     */
    fun endGame() {
        setInGameNative(false)
        addEventNative(NativeEventType.GAME_ENDED.ordinal, 0, 0, 0)
    }

    /**
     * Full cleanup
     */
    fun cleanup() {
        resetNative()
    }
}

data class LocalInput(
    val inputX: Float,
    val inputY: Float,
    val action: Int,
    val timestamp: Long
)

data class NativeEvent(
    val type: NativeEventType,
    val playerId: Int,
    val targetId: Int,
    val data: Int
)

enum class NativeEventType {
    PLAYER_JOINED,
    PLAYER_LEFT,
    PLAYER_DIED,
    PLAYER_SCORED,
    ABILITY_USED,
    GAME_STARTED,
    GAME_ENDED
}

