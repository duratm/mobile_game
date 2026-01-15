package com.example.game.multiplayer

import kotlinx.serialization.Serializable

/**
 * Represents a player in a multiplayer session
 */
@Serializable
data class MultiplayerPlayer(
    val id: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val skinId: Int = 0,
    val upgradeId: Int = 0,
    val isReady: Boolean = false,
    val isHost: Boolean = false,
    val score: Int = 0,
    val positionX: Float = 0f,
    val positionY: Float = 0f
)

/**
 * Represents a game room/lobby
 */
@Serializable
data class GameRoom(
    val id: String,
    val name: String,
    val hostId: String,
    val players: List<MultiplayerPlayer> = emptyList(),
    val maxPlayers: Int = 4,
    val status: RoomStatus = RoomStatus.WAITING,
    val gameMode: GameMode = GameMode.FREE_FOR_ALL,
    val createdAt: Long = System.currentTimeMillis(),
    val settings: RoomSettings = RoomSettings()
)

@Serializable
enum class RoomStatus {
    WAITING,      // Lobby is open, waiting for players
    STARTING,     // Game is about to start
    IN_PROGRESS,  // Game is running
    FINISHED      // Game has ended
}

@Serializable
enum class GameMode {
    FREE_FOR_ALL,   // Every player for themselves
    TEAM_DEATHMATCH, // Team-based competition
    COOPERATIVE,     // Players work together
    RACE            // First to reach goal wins
}

@Serializable
data class RoomSettings(
    val isPrivate: Boolean = false,
    val password: String? = null,
    val timeLimit: Int = 300, // seconds
    val scoreLimit: Int = 100,
    val mapId: Int = 1
)

/**
 * Real-time game state for synchronization
 */
@Serializable
data class MultiplayerGameState(
    val roomId: String,
    val timestamp: Long,
    val players: List<PlayerState>,
    val gameObjects: List<GameObjectState> = emptyList(),
    val events: List<GameEvent> = emptyList()
)

@Serializable
data class PlayerState(
    val playerId: String,
    val positionX: Float,
    val positionY: Float,
    val velocityX: Float = 0f,
    val velocityY: Float = 0f,
    val rotation: Float = 0f,
    val health: Int = 100,
    val score: Int = 0,
    val isAlive: Boolean = true,
    val activeAbility: Int = 0
)

@Serializable
data class GameObjectState(
    val id: String,
    val type: String,
    val positionX: Float,
    val positionY: Float,
    val isActive: Boolean = true,
    val data: Map<String, String> = emptyMap()
)

@Serializable
data class GameEvent(
    val id: String,
    val type: GameEventType,
    val playerId: String,
    val targetId: String? = null,
    val timestamp: Long,
    val data: Map<String, String> = emptyMap()
)

@Serializable
enum class GameEventType {
    PLAYER_JOINED,
    PLAYER_LEFT,
    PLAYER_DIED,
    PLAYER_RESPAWNED,
    PLAYER_SCORED,
    ABILITY_USED,
    ITEM_COLLECTED,
    GAME_STARTED,
    GAME_ENDED,
    CHAT_MESSAGE
}

// --- WebSocket Messages ---

@Serializable
sealed class WebSocketMessage {
    abstract val type: String
}

@Serializable
data class JoinRoomMessage(
    override val type: String = "join_room",
    val roomId: String,
    val player: MultiplayerPlayer
) : WebSocketMessage()

@Serializable
data class LeaveRoomMessage(
    override val type: String = "leave_room",
    val roomId: String,
    val playerId: String
) : WebSocketMessage()

@Serializable
data class PlayerReadyMessage(
    override val type: String = "player_ready",
    val roomId: String,
    val playerId: String,
    val isReady: Boolean
) : WebSocketMessage()

@Serializable
data class GameStateUpdateMessage(
    override val type: String = "game_state_update",
    val state: MultiplayerGameState
) : WebSocketMessage()

@Serializable
data class PlayerInputMessage(
    override val type: String = "player_input",
    val roomId: String,
    val playerId: String,
    val inputX: Float,
    val inputY: Float,
    val action: Int = 0, // 0=none, 1=ability, 2=jump, etc.
    val timestamp: Long
) : WebSocketMessage()

@Serializable
data class ChatMessage(
    override val type: String = "chat",
    val roomId: String,
    val playerId: String,
    val playerName: String,
    val message: String,
    val timestamp: Long
) : WebSocketMessage()

@Serializable
data class ErrorMessage(
    override val type: String = "error",
    val code: Int,
    val message: String
) : WebSocketMessage()

@Serializable
data class PlayerJoinedMessage(
    override val type: String = "player_joined",
    val roomId: String,
    val player: MultiplayerPlayer
) : WebSocketMessage()

@Serializable
data class PlayerLeftMessage(
    override val type: String = "player_left",
    val roomId: String,
    val playerId: String
) : WebSocketMessage()

@Serializable
data class PlayerReadyChangedMessage(
    override val type: String = "player_ready_changed",
    val roomId: String,
    val playerId: String,
    val isReady: Boolean
) : WebSocketMessage()

@Serializable
data class RoomUpdateMessage(
    override val type: String = "room_update",
    val room: GameRoom
) : WebSocketMessage()

@Serializable
data class GameStartedMessage(
    override val type: String = "game_started",
    val roomId: String,
    val room: GameRoom? = null,
    val initialState: MultiplayerGameState? = null
) : WebSocketMessage()

// --- API Request/Response models ---

@Serializable
data class CreateRoomRequest(
    val name: String,
    val maxPlayers: Int = 4,
    val gameMode: GameMode = GameMode.FREE_FOR_ALL,
    val settings: RoomSettings = RoomSettings()
)

@Serializable
data class JoinRoomRequest(
    val roomId: String,
    val password: String? = null
)

@Serializable
data class RoomListResponse(
    val rooms: List<GameRoom>,
    val totalCount: Int,
    val page: Int,
    val pageSize: Int
)

@Serializable
data class MatchmakingRequest(
    val gameMode: GameMode,
    val skillRating: Int? = null
)

@Serializable
data class MatchmakingResponse(
    val status: MatchmakingStatus,
    val room: GameRoom? = null,
    val estimatedWaitTime: Int? = null,
    val queuePosition: Int? = null
)

@Serializable
enum class MatchmakingStatus {
    SEARCHING,
    FOUND,
    CANCELLED,
    TIMEOUT
}

// --- Authentication Models ---

@Serializable
data class GoogleAuthRequest(
    val googleIdToken: String
)

@Serializable
data class GuestLoginRequest(
    val displayName: String
)

@Serializable
data class AuthResponse(
    val token: String,
    val playerId: String,
    val playerName: String,
    val expiresIn: Long = 3600 // Default 1 hour in seconds
)

// --- Stats & Leaderboard ---

@Serializable
data class PlayerMultiplayerStats(
    val playerId: String,
    val totalGamesPlayed: Int = 0,
    val totalWins: Int = 0,
    val totalLosses: Int = 0,
    val winRate: Float = 0f,
    val highScore: Int = 0,
    val totalScore: Int = 0,
    val skillRating: Int = 1000,
    val rank: String = "Bronze"
)

@Serializable
data class LeaderboardEntry(
    val rank: Int,
    val playerId: String,
    val playerName: String,
    val score: Int,
    val wins: Int,
    val skillRating: Int
)

