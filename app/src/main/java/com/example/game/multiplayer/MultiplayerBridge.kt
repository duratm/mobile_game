package com.example.game.multiplayer

/**
 * Native bridge for multiplayer functionality.
 * Server-Authoritative Architecture: Clients only send inputs and render server state.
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

    // === SERVER-AUTHORITATIVE STATE ===

    // --- Map (Server-controlled) ---
    external fun setMapDataNative(width: Int, height: Int, cells: IntArray)
    external fun setMapCellNative(x: Int, y: Int, type: Int)
    external fun getMapCellNative(x: Int, y: Int): Int

    // --- Local Player State (Server-authoritative) ---
    external fun setLocalPlayerStateNative(
        posX: Float, posY: Float, rotation: Float,
        health: Int, maxHealth: Int, score: Int, coins: Int,
        isAlive: Boolean, abilityCooldown: Float
    )

    // --- Remote Players (Server-controlled) ---
    external fun updateRemotePlayersNative(data: FloatArray)
    external fun getRemotePlayerCountNative(): Int

    // --- Enemies (Server-controlled) ---
    external fun updateEnemiesNative(data: FloatArray)
    external fun getEnemyCountNative(): Int

    // --- Projectiles (Server-controlled) ---
    external fun updateProjectilesNative(data: FloatArray)
    external fun getProjectileCountNative(): Int

    // === CLIENT INPUT (to send to server) ===

    // --- Joystick Input ---
    external fun setJoystickInputNative(inputX: Float, inputY: Float)
    external fun getJoystickInputNative(): FloatArray

    // --- Ability Button ---
    external fun setAbilityPressedNative(pressed: Boolean)
    external fun isAbilityPressedNative(): Boolean

    // --- Game State ---
    external fun setGameStartTimeNative(time: Long)
    external fun setTimeLimitNative(seconds: Int)
    external fun getRemainingTimeNative(): Int
    external fun setGameTimeNative(gameTime: Float, timeRemaining: Float)

    // --- Events ---
    external fun addEventNative(type: Int, playerId: Int, targetId: Int, data: Int)
    external fun consumeEventsNative(): IntArray

    // --- Reset ---
    external fun resetNative()

    // === HIGH-LEVEL CONVENIENCE METHODS ===

    /**
     * Set the full map from server (called at game start)
     */
    fun setMap(map: MapState) {
        val cells = IntArray(map.width * map.height)
        for (cell in map.cells) {
            val index = cell.y * map.width + cell.x
            if (index >= 0 && index < cells.size) {
                cells[index] = cell.type
            }
        }
        setMapDataNative(map.width, map.height, cells)
    }

    /**
     * Apply map changes (delta updates from server)
     */
    fun applyMapChanges(changes: List<MapCell>) {
        for (cell in changes) {
            setMapCellNative(cell.x, cell.y, cell.type)
        }
    }

    /**
     * Set local player state from server (authoritative)
     */
    fun setLocalPlayerState(player: PlayerState) {
        setLocalPlayerStateNative(
            player.positionX,
            player.positionY,
            player.rotation,
            player.health,
            player.maxHealth,
            player.score,
            player.coins,
            player.isAlive,
            player.abilityCooldown
        )
    }

    /**
     * Sync remote players from server state
     * Format: [id, x, y, rotation, health, isAlive, isAbilityActive, upgradeId, colorR, colorG, colorB, colorA] per player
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
            data.add(if (player.isAbilityActive) 1f else 0f)
            data.add(player.activeUpgradeId.toFloat())
            data.add(player.colorR)
            data.add(player.colorG)
            data.add(player.colorB)
            data.add(player.colorA)
        }
        updateRemotePlayersNative(data.toFloatArray())
    }

    /**
     * Sync enemies from server state
     * Format: [id_hash, x, y, rotation, health, maxHealth, isActive, isBoss] per enemy
     */
    fun syncEnemies(enemies: List<EnemyState>) {
        val data = mutableListOf<Float>()
        for (enemy in enemies) {
            data.add(enemy.id.hashCode().toFloat())
            data.add(enemy.positionX)
            data.add(enemy.positionY)
            data.add(enemy.rotation)
            data.add(enemy.health)
            data.add(enemy.maxHealth)
            data.add(if (enemy.isActive) 1f else 0f)
            data.add(if (enemy.isBoss) 1f else 0f)
        }
        updateEnemiesNative(data.toFloatArray())
    }

    /**
     * Sync projectiles from server state
     * Format: [id_hash, owner_hash, x, y, vx, vy, isActive] per projectile
     */
    fun syncProjectiles(projectiles: List<ProjectileState>) {
        val data = mutableListOf<Float>()
        for (proj in projectiles) {
            data.add(proj.id.hashCode().toFloat())
            data.add(proj.ownerId.hashCode().toFloat())
            data.add(proj.positionX)
            data.add(proj.positionY)
            data.add(proj.velocityX)
            data.add(proj.velocityY)
            data.add(if (proj.isActive) 1f else 0f)
        }
        updateProjectilesNative(data.toFloatArray())
    }

    /**
     * Get joystick input to send to server
     */
    fun getJoystickInput(): JoystickInput {
        val data = getJoystickInputNative()
        return JoystickInput(
            inputX = data[0],
            inputY = data[1]
        )
    }

    /**
     * Check if ability button is pressed
     */
    fun isAbilityPressed(): Boolean {
        return isAbilityPressedNative()
    }

    /**
     * Process server game events for sound/visual effects
     */
    fun processServerEvents(events: List<ServerGameEvent>) {
        for (event in events) {
            val typeOrdinal = try {
                NativeEventType.valueOf(event.type).ordinal
            } catch (e: Exception) {
                continue
            }
            val playerId = event.data["playerId"]?.hashCode() ?: 0
            val targetId = event.data["targetId"]?.hashCode() ?: 0
            val dataValue = event.data["value"]?.toIntOrNull() ?: 0
            addEventNative(typeOrdinal, playerId, targetId, dataValue)
        }
    }

    /**
     * Consume native events (for local effects)
     */
    fun consumeEvents(): List<NativeEvent> {
        val data = consumeEventsNative()
        val events = mutableListOf<NativeEvent>()
        val INTS_PER_EVENT = 4

        for (i in 0 until data.size step INTS_PER_EVENT) {
            if (i + 3 < data.size) {
                events.add(NativeEvent(
                    type = NativeEventType.entries.getOrElse(data[i]) { NativeEventType.GAME_STARTED },
                    playerId = data[i + 1],
                    targetId = data[i + 2],
                    data = data[i + 3]
                ))
            }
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
     * Start the game with initial state from server
     */
    fun startGame(initialState: MultiplayerGameState?) {
        setGameStartTimeNative(System.currentTimeMillis())
        setInGameNative(true)

        // Set initial map from server
        initialState?.map?.let { setMap(it) }

        // Set initial game time
        initialState?.let {
            setGameTimeNative(it.gameTime, it.timeRemaining)
        }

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

/**
 * Joystick input to send to server
 */
data class JoystickInput(
    val inputX: Float,  // -1.0 to 1.0
    val inputY: Float   // -1.0 to 1.0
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
    PLAYER_DAMAGED,
    ENEMY_DAMAGED,
    ENEMY_KILLED,
    COIN_COLLECTED,
    WALL_DESTROYED,
    PROJECTILE_FIRED,
    ABILITY_USED,
    GAME_STARTED,
    GAME_ENDED
}

