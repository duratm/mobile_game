package com.example.game.multiplayer

import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.Json
import okhttp3.*
import java.util.concurrent.TimeUnit

/**
 * WebSocket client for real-time multiplayer communication.
 * Handles connection management, message sending/receiving, and auto-reconnection.
 */
class MultiplayerWebSocket(
    private val serverUrl: String,
    private val authToken: String
) {
    companion object {
        private const val TAG = "MultiplayerWS"
        private const val RECONNECT_DELAY_MS = 3000L
        private const val MAX_RECONNECT_ATTEMPTS = 5
        private const val PING_INTERVAL_MS = 30000L
    }

    // Connection state
    private var webSocket: WebSocket? = null
    private var isConnected = false
    private var reconnectAttempts = 0
    private var scope: CoroutineScope? = null

    // Message channels and flows
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _incomingMessages = MutableSharedFlow<WebSocketMessage>(replay = 0, extraBufferCapacity = 64)
    val incomingMessages: SharedFlow<WebSocketMessage> = _incomingMessages.asSharedFlow()

    private val _roomUpdates = MutableSharedFlow<GameRoom>(replay = 1, extraBufferCapacity = 16)
    val roomUpdates: SharedFlow<GameRoom> = _roomUpdates.asSharedFlow()

    private val _playerJoined = MutableSharedFlow<PlayerJoinedMessage>(replay = 0, extraBufferCapacity = 16)
    val playerJoined: SharedFlow<PlayerJoinedMessage> = _playerJoined.asSharedFlow()

    private val _playerLeft = MutableSharedFlow<PlayerLeftMessage>(replay = 0, extraBufferCapacity = 16)
    val playerLeft: SharedFlow<PlayerLeftMessage> = _playerLeft.asSharedFlow()

    private val _playerReadyChanged = MutableSharedFlow<PlayerReadyChangedMessage>(replay = 0, extraBufferCapacity = 16)
    val playerReadyChanged: SharedFlow<PlayerReadyChangedMessage> = _playerReadyChanged.asSharedFlow()

    private val _gameStarted = MutableSharedFlow<GameStartedMessage>(replay = 0, extraBufferCapacity = 16)
    val gameStarted: SharedFlow<GameStartedMessage> = _gameStarted.asSharedFlow()

    private val _gameStateUpdates = MutableSharedFlow<MultiplayerGameState>(replay = 1, extraBufferCapacity = 64)
    val gameStateUpdates: SharedFlow<MultiplayerGameState> = _gameStateUpdates.asSharedFlow()

    private val _chatMessages = MutableSharedFlow<ChatMessage>(replay = 10, extraBufferCapacity = 32)
    val chatMessages: SharedFlow<ChatMessage> = _chatMessages.asSharedFlow()

    private val outgoingQueue = Channel<String>(Channel.BUFFERED)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // No timeout for WebSocket
        .pingInterval(PING_INTERVAL_MS, TimeUnit.MILLISECONDS)
        .build()

    /**
     * Connect to the multiplayer server
     */
    fun connect() {
        if (isConnected || _connectionState.value == ConnectionState.CONNECTING) {
            Log.d(TAG, "Already connected or connecting")
            return
        }

        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

        _connectionState.value = ConnectionState.CONNECTING

        val request = Request.Builder()
            .url("$serverUrl/ws?token=$authToken")
            .addHeader("Authorization", "Bearer $authToken")
            .build()

        webSocket = client.newWebSocket(request, createWebSocketListener())

        // Start outgoing message processor
        scope?.launch {
            processOutgoingMessages()
        }
    }

    /**
     * Disconnect from the server
     */
    fun disconnect() {
        reconnectAttempts = MAX_RECONNECT_ATTEMPTS // Prevent auto-reconnect
        webSocket?.close(1000, "Client disconnecting")
        webSocket = null
        isConnected = false
        _connectionState.value = ConnectionState.DISCONNECTED
        scope?.cancel()
        scope = null
    }

    /**
     * Send a message to the server
     */
    fun send(message: WebSocketMessage) {
        scope?.launch {
            try {
                val jsonString = when (message) {
                    is JoinRoomMessage -> json.encodeToString(JoinRoomMessage.serializer(), message)
                    is LeaveRoomMessage -> json.encodeToString(LeaveRoomMessage.serializer(), message)
                    is PlayerReadyMessage -> json.encodeToString(PlayerReadyMessage.serializer(), message)
                    is PlayerInputMessage -> json.encodeToString(PlayerInputMessage.serializer(), message)
                    is ChatMessage -> json.encodeToString(ChatMessage.serializer(), message)
                    is GameStateUpdateMessage -> json.encodeToString(GameStateUpdateMessage.serializer(), message)
                    else -> return@launch
                }
                outgoingQueue.send(jsonString)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to serialize message", e)
            }
        }
    }

    /**
     * Send player input (optimized for frequent updates)
     * Server-authoritative: only send raw joystick input, server calculates position
     */
    fun sendPlayerInput(
        roomId: String,
        playerId: String,
        inputX: Float,      // Joystick X axis (-1.0 to 1.0)
        inputY: Float,      // Joystick Y axis (-1.0 to 1.0)
        abilityPressed: Boolean = false,
        sequenceNumber: Int = 0
    ) {
        val message = PlayerInputMessage(
            roomId = roomId,
            playerId = playerId,
            inputX = inputX,
            inputY = inputY * -1,
            abilityPressed = abilityPressed,
            sequenceNumber = sequenceNumber,
            timestamp = System.currentTimeMillis()
        )
        send(message)
    }

    /**
     * Join a room via WebSocket
     */
    fun joinRoom(roomId: String, player: MultiplayerPlayer) {
        send(JoinRoomMessage(roomId = roomId, player = player))
    }

    /**
     * Leave a room via WebSocket
     */
    fun leaveRoom(roomId: String, playerId: String) {
        send(LeaveRoomMessage(roomId = roomId, playerId = playerId))
    }

    /**
     * Set ready status
     */
    fun setReady(roomId: String, playerId: String, isReady: Boolean) {
        send(PlayerReadyMessage(roomId = roomId, playerId = playerId, isReady = isReady))
    }

    /**
     * Send a chat message
     */
    fun sendChat(roomId: String, playerId: String, playerName: String, message: String) {
        send(ChatMessage(
            roomId = roomId,
            playerId = playerId,
            playerName = playerName,
            message = message,
            timestamp = System.currentTimeMillis()
        ))
    }

    private fun createWebSocketListener() = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            Log.d(TAG, "WebSocket connected")
            isConnected = true
            reconnectAttempts = 0
            _connectionState.value = ConnectionState.CONNECTED
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            scope?.launch {
                handleIncomingMessage(text)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            Log.d(TAG, "WebSocket closing: $code - $reason")
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            Log.d(TAG, "WebSocket closed: $code - $reason")
            isConnected = false
            _connectionState.value = ConnectionState.DISCONNECTED

            if (code != 1000 && reconnectAttempts < MAX_RECONNECT_ATTEMPTS) {
                scheduleReconnect()
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            Log.e(TAG, "WebSocket failure", t)
            isConnected = false
            _connectionState.value = ConnectionState.ERROR

            if (reconnectAttempts < MAX_RECONNECT_ATTEMPTS) {
                scheduleReconnect()
            }
        }
    }

    private suspend fun handleIncomingMessage(text: String) {
        try {
            // Parse the type first to determine how to decode
            val typeRegex = """"type"\s*:\s*"([^"]+)"""".toRegex()
            val typeMatch = typeRegex.find(text)
            val type = typeMatch?.groupValues?.get(1) ?: return

            Log.d(TAG, "Received message type: $type")

            when (type) {
                "game_state_update_v2" -> {
                    val message = json.decodeFromString(GameStateUpdateMessage.serializer(), text)
                    _gameStateUpdates.emit(message.state)
                    _incomingMessages.emit(message)
                }
                "room_update" -> {
                    try {
                        val message = json.decodeFromString(RoomUpdateMessage.serializer(), text)
                        _roomUpdates.emit(message.room)
                        _incomingMessages.emit(message)
                        Log.d(TAG, "Room update received: ${message.room.players.size} players")
                    } catch (e: Exception) {
                        // Fallback: try parsing room directly if wrapped differently
                        Log.e(TAG, "Failed to parse RoomUpdateMessage, trying direct room parse", e)
                    }
                }
                "player_joined" -> {
                    val message = json.decodeFromString(PlayerJoinedMessage.serializer(), text)
                    _playerJoined.emit(message)
                    _incomingMessages.emit(message)
                    Log.d(TAG, "Player joined: ${message.player.displayName}")
                }
                "player_left" -> {
                    val message = json.decodeFromString(PlayerLeftMessage.serializer(), text)
                    _playerLeft.emit(message)
                    _incomingMessages.emit(message)
                    Log.d(TAG, "Player left: ${message.playerId}")
                }
                "player_ready", "player_ready_changed" -> {
                    val message = json.decodeFromString(PlayerReadyChangedMessage.serializer(), text)
                    _playerReadyChanged.emit(message)
                    _incomingMessages.emit(message)
                    Log.d(TAG, "Player ready changed: ${message.playerId} -> ${message.isReady}")
                }
                "game_started_v2" -> {
                    val message = json.decodeFromString(GameStartedMessage.serializer(), text)
                    _gameStarted.emit(message)
                    _incomingMessages.emit(message)
                    // Also emit initial game state if provided
                    message.initialState?.let { _gameStateUpdates.emit(it) }
                    // Also emit room update if provided
                    message.room?.let { _roomUpdates.emit(it) }
                    Log.d(TAG, "Game started for room: ${message.roomId}")
                }
                "chat" -> {
                    val message = json.decodeFromString(ChatMessage.serializer(), text)
                    _chatMessages.emit(message)
                    _incomingMessages.emit(message)
                }
                "error" -> {
                    val message = json.decodeFromString(ErrorMessage.serializer(), text)
                    _incomingMessages.emit(message)
                    Log.e(TAG, "Server error: ${message.code} - ${message.message}")
                }
                else -> {
                    Log.d(TAG, "Unknown message type: $type")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse message: $text", e)
        }
    }

    private suspend fun processOutgoingMessages() {
        for (message in outgoingQueue) {
            if (isConnected) {
                webSocket?.send(message)
            }
        }
    }

    private fun scheduleReconnect() {
        scope?.launch {
            reconnectAttempts++
            _connectionState.value = ConnectionState.RECONNECTING
            Log.d(TAG, "Reconnecting in ${RECONNECT_DELAY_MS}ms (attempt $reconnectAttempts/$MAX_RECONNECT_ATTEMPTS)")
            delay(RECONNECT_DELAY_MS)
            connect()
        }
    }
}

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

