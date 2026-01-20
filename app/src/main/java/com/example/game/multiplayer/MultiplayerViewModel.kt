package com.example.game.multiplayer

import android.util.Log
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.game.auth.AuthRepository
import com.example.game.auth.AuthState
import com.example.game.auth.AuthType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/**
 * ViewModel for managing multiplayer game state.
 * Handles room management, matchmaking, and real-time game synchronization.
 */
class MultiplayerViewModel(
    private val api: MultiplayerApi,
    private val serverUrl: String,
    private val authRepository: AuthRepository
) : ViewModel() {

    companion object {
        private const val TAG = "MultiplayerVM"
        private const val INPUT_SEND_RATE_MS = 16L // 20 Hz input rate
        private const val STATE_SYNC_RATE_MS = 16L // ~60 Hz state sync
    }

    // --- Authentication State ---
    var isAuthenticating by mutableStateOf(false)
        private set

    var isAuthenticated by mutableStateOf(false)
        private set

    var authError by mutableStateOf<String?>(null)
        private set

    // --- Connection State ---
    var connectionState by mutableStateOf(ConnectionState.DISCONNECTED)
        private set

    var isInRoom by mutableStateOf(false)
        private set

    var isInGame by mutableStateOf(false)
        private set

    var isMatchmaking by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    // --- Player Info ---
    var localPlayerId by mutableStateOf("")
        private set

    var localPlayerName by mutableStateOf("")
        private set

    // --- Room State ---
    var currentRoom by mutableStateOf<GameRoom?>(null)
        private set

    var availableRooms by mutableStateOf<List<GameRoom>>(emptyList())
        private set

    var isReady by mutableStateOf(false)
        private set

    // --- Game State ---
    var gameState by mutableStateOf<MultiplayerGameState?>(null)
        private set

    var otherPlayers by mutableStateOf<List<PlayerState>>(emptyList())
        private set

    // --- Chat ---
    private val _chatHistory = mutableStateListOf<ChatMessage>()
    val chatHistory: List<ChatMessage> get() = _chatHistory

    // --- Stats ---
    var playerStats by mutableStateOf<PlayerMultiplayerStats?>(null)
        private set

    // --- Internal ---
    private var webSocket: MultiplayerWebSocket? = null
    private var authToken: String? = null
    private var inputJob: Job? = null
    private var lastInputX = 0f
    private var lastInputY = 0f
    private var lastAction = 0

    init {
        // Automatically check authentication state on creation
        checkAuthenticationState()
    }

    /**
     * Check current authentication state and initialize if authenticated
     */
    private fun checkAuthenticationState() {
        viewModelScope.launch {
            authRepository.authState.collect { state ->
                when (state) {
                    is AuthState.Authenticated -> {
                        authToken = state.token
                        localPlayerId = state.playerId
                        localPlayerName = state.playerName
                        isAuthenticated = true
                        authError = null

                        // Load initial data
                        loadPlayerStats()
                        loadAvailableRooms()

                        // Connect to WebSocket for real-time updates
                        connect()

                        // Check if there's a pending room to join from deep link
                        checkPendingRoomJoin()
                    }
                    is AuthState.TokenExpired -> {
                        // Try to silently refresh
                        isAuthenticated = false
                        attemptSilentRefresh()
                    }
                    AuthState.Unauthenticated -> {
                        authToken = null
                        localPlayerId = ""
                        localPlayerName = ""
                        isAuthenticated = false
                        // Disconnect WebSocket when unauthenticated
                        disconnect()
                    }
                }
            }
        }
    }

    /**
     * Attempt silent sign-in refresh
     */
    private fun attemptSilentRefresh() {
        viewModelScope.launch {
            val result = authRepository.silentSignIn()
            result.fold(
                onSuccess = { credential ->
                    // Authenticate with multiplayer server
                    authenticateWithServer(credential.idToken)
                },
                onFailure = {
                    Log.d(TAG, "Silent refresh failed, user needs to sign in again")
                }
            )
        }
    }

    /**
     * Sign in with Google (interactive)
     */
    fun signInWithGoogle() {
        viewModelScope.launch {
            isAuthenticating = true
            authError = null

            val result = authRepository.signInWithGoogle()
            result.fold(
                onSuccess = { credential ->
                    authenticateWithServer(credential.idToken)
                },
                onFailure = { error ->
                    authError = error.message
                    Log.e(TAG, "Sign in failed", error)
                }
            )

            isAuthenticating = false
        }
    }

    /**
     * Sign in as guest with a display name
     */
    fun signInAsGuest(displayName: String) {
        viewModelScope.launch {
            isAuthenticating = true
            authError = null

            try {
                val response = api.guestLogin(GuestLoginRequest(displayName))

                // Save to shared AuthRepository
                authRepository.saveAuthData(
                    serverToken = response.token,
                    googleIdToken = null,
                    playerId = response.playerId,
                    playerName = response.playerName,
                    expiresInSeconds = response.expiresIn,
                    authType = AuthType.GUEST
                )

                Log.d(TAG, "Guest signed in as ${response.playerName}")
            } catch (e: Exception) {
                authError = e.message
                Log.e(TAG, "Guest sign in failed", e)
            }

            isAuthenticating = false
        }
    }

    /**
     * Authenticate with the multiplayer server using Google ID token
     */
    private suspend fun authenticateWithServer(googleIdToken: String) {
        try {
            val response = api.loginWithGoogle(GoogleAuthRequest(googleIdToken))

            // Save to shared AuthRepository
            authRepository.saveAuthData(
                serverToken = response.token,
                googleIdToken = googleIdToken,
                playerId = response.playerId,
                playerName = response.playerName,
                expiresInSeconds = response.expiresIn,
                authType = AuthType.GOOGLE
            )

            Log.d(TAG, "Authenticated with server as ${response.playerName}")
        } catch (e: Exception) {
            authError = "Server authentication failed: ${e.message}"
            Log.e(TAG, "Server authentication failed", e)
        }
    }

    /**
     * Sign out
     */
    fun signOut() {
        viewModelScope.launch {
            disconnect()
            authRepository.signOut()
        }
    }

    /**
     * Legacy initialize method - kept for backward compatibility
     * Prefer using signInWithGoogle() or signInAsGuest() instead
     */
    @Deprecated("Use signInWithGoogle() or signInAsGuest() instead")
    fun initialize(token: String, playerId: String, playerName: String) {
        authToken = token
        localPlayerId = playerId
        localPlayerName = playerName
        isAuthenticated = true

        viewModelScope.launch {
            loadPlayerStats()
            loadAvailableRooms()
        }
    }

    /**
     * Connect to the multiplayer server via WebSocket
     */
    fun connect() {
        val token = authToken ?: run {
            errorMessage = "Not authenticated"
            return
        }

        webSocket = MultiplayerWebSocket(serverUrl, token).also { ws ->
            // Observe connection state
            viewModelScope.launch {
                ws.connectionState.collect { state ->
                    connectionState = state
                    if (state == ConnectionState.ERROR) {
                        errorMessage = "Connection failed"
                    }
                }
            }

            // Observe room updates
            viewModelScope.launch {
                ws.roomUpdates.collect { room ->
                    // Use copy() to create a new object instance and trigger recomposition
                    currentRoom = room.copy()
                    Log.d(TAG, "Room updated: ${room.players.size} players, status: ${room.status}")
                    if (room.status == RoomStatus.IN_PROGRESS && !isInGame) {
                        startGame()
                    }
                }
            }

            // Observe player joined events
            viewModelScope.launch {
                ws.playerJoined.collect { message ->
                    currentRoom?.let { room ->
                        // Add new player and create new room instance
                        val updatedPlayers = room.players.toMutableList()
                        if (updatedPlayers.none { it.id == message.player.id }) {
                            updatedPlayers.add(message.player)
                        }
                        currentRoom = room.copy(players = updatedPlayers.toList())
                        Log.d(TAG, "Player joined: ${message.player.displayName}, total: ${updatedPlayers.size}")
                    }
                }
            }

            // Observe player left events
            viewModelScope.launch {
                ws.playerLeft.collect { message ->
                    currentRoom?.let { room ->
                        // Remove player and create new room instance
                        val updatedPlayers = room.players.filter { it.id != message.playerId }
                        currentRoom = room.copy(players = updatedPlayers)
                        Log.d(TAG, "Player left: ${message.playerId}, remaining: ${updatedPlayers.size}")
                    }
                }
            }

            // Observe player ready changed events
            viewModelScope.launch {
                ws.playerReadyChanged.collect { message ->
                    currentRoom?.let { room ->
                        // Update player ready state and create new room instance
                        val updatedPlayers = room.players.map { player ->
                            if (player.id == message.playerId) {
                                player.copy(isReady = message.isReady)
                            } else {
                                player
                            }
                        }
                        currentRoom = room.copy(players = updatedPlayers)
                        Log.d(TAG, "Player ${message.playerId} ready: ${message.isReady}")
                    }
                }
            }

            // Observe game started events
            viewModelScope.launch {
                ws.gameStarted.collect { message ->
                    Log.d(TAG, "Game started event received for room: ${message.roomId}")
                    // Update room status if room data is provided
                    message.room?.let { room ->
                        currentRoom = room.copy(status = RoomStatus.IN_PROGRESS)
                    } ?: run {
                        // If no room data, just update current room status
                        currentRoom?.let { room ->
                            currentRoom = room.copy(status = RoomStatus.IN_PROGRESS)
                        }
                    }
                    // Start the game
                    if (!isInGame) {
                        startGame()
                    }
                }
            }

            // Observe game state updates (Server-Authoritative)
            viewModelScope.launch {
                ws.gameStateUpdates.collect { state ->
                    gameState = state

                    // Sync ALL state from server to native engine
                    syncGameStateFromServer(state)
                }
            }

            // Observe chat messages
            viewModelScope.launch {
                ws.chatMessages.collect { message ->
                    _chatHistory.add(message)
                    if (_chatHistory.size > 100) {
                        _chatHistory.removeAt(0)
                    }
                }
            }

            ws.connect()
        }
    }

    /**
     * Disconnect from the multiplayer server
     */
    fun disconnect() {
        stopInputSending()
        webSocket?.disconnect()
        webSocket = null
        isInRoom = false
        isInGame = false
        currentRoom = null
        gameState = null
        connectionState = ConnectionState.DISCONNECTED
    }

    /**
     * Ensure WebSocket is connected, connect if not
     */
    private fun ensureConnected() {
        if (webSocket == null || connectionState != ConnectionState.CONNECTED) {
            connect()
        }
    }

    // --- Room Management ---

    /**
     * Create a new game room
     */
    fun createRoom(name: String, maxPlayers: Int = 4, gameMode: GameMode = GameMode.FREE_FOR_ALL, settings: RoomSettings = RoomSettings()) {
        viewModelScope.launch {
            try {
                val token = authToken ?: return@launch

                // Ensure WebSocket is connected
                ensureConnected()

                val request = CreateRoomRequest(name, maxPlayers, gameMode, settings)
                val room = api.createRoom("Bearer $token", request)

                // Ensure local player is in the room
                val localPlayer = createLocalPlayer(isHost = true)
                val playersWithLocal = if (room.players.none { it.id == localPlayerId }) {
                    room.players + localPlayer
                } else {
                    room.players
                }
                currentRoom = room.copy(players = playersWithLocal)
                isInRoom = true
                isReady = false

                // Join via WebSocket for real-time updates
                webSocket?.joinRoom(room.id, localPlayer)

                Log.d(TAG, "Created room: ${room.id}")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create room", e)
                errorMessage = "Failed to create room: ${e.message}"
            }
        }
    }

    /**
     * Join an existing room
     */
    fun joinRoom(roomId: String, password: String? = null) {
        viewModelScope.launch {
            try {
                val token = authToken ?: return@launch

                // Ensure WebSocket is connected
                ensureConnected()

                val request = JoinRoomRequest(roomId, password)
                val room = api.joinRoom("Bearer $token", roomId, request)

                // Ensure local player is in the room
                val localPlayer = createLocalPlayer(isHost = false)
                val playersWithLocal = if (room.players.none { it.id == localPlayerId }) {
                    room.players + localPlayer
                } else {
                    room.players
                }
                currentRoom = room.copy(players = playersWithLocal)
                isInRoom = true
                isReady = false

                // Join via WebSocket for real-time updates
                webSocket?.joinRoom(room.id, localPlayer)

                Log.d(TAG, "Joined room: ${room.id}")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to join room", e)
                errorMessage = "Failed to join room: ${e.message}"
            }
        }
    }

    /**
     * Leave the current room
     */
    fun leaveRoom() {
        viewModelScope.launch {
            try {
                val token = authToken ?: return@launch
                val roomId = currentRoom?.id ?: return@launch

                // Stop input sending first
                stopInputSending()

                // Cleanup native multiplayer state
                if (isInGame) {
                    MultiplayerBridge.endGame()
                }
                MultiplayerBridge.cleanup()

                webSocket?.leaveRoom(roomId, localPlayerId)
                api.leaveRoom("Bearer $token", roomId)

                // Reset all room and game state
                currentRoom = null
                isInRoom = false
                isInGame = false
                isReady = false
                gameState = null
                otherPlayers = emptyList()
                _chatHistory.clear()

                Log.d(TAG, "Left room: $roomId")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to leave room", e)
                // Still reset local state even if API call fails
                stopInputSending()

                // Cleanup native multiplayer state
                try {
                    if (isInGame) {
                        MultiplayerBridge.endGame()
                    }
                    MultiplayerBridge.cleanup()
                } catch (bridgeError: Exception) {
                    Log.e(TAG, "Failed to cleanup native bridge", bridgeError)
                }

                currentRoom = null
                isInRoom = false
                isInGame = false
                isReady = false
                gameState = null
                otherPlayers = emptyList()
                _chatHistory.clear()
            }
        }
    }

    /**
     * Toggle ready status
     */
    fun toggleReady() {
        viewModelScope.launch {
            try {
                val token = authToken ?: return@launch
                val roomId = currentRoom?.id ?: return@launch

                val newReadyState = !isReady
                isReady = newReadyState

                // Update local room state immediately for responsive UI
                currentRoom?.let { room ->
                    val updatedPlayers = room.players.map { player ->
                        if (player.id == localPlayerId) {
                            player.copy(isReady = newReadyState)
                        } else {
                            player
                        }
                    }
                    currentRoom = room.copy(players = updatedPlayers)
                }

                webSocket?.setReady(roomId, localPlayerId, isReady)
                api.setReady("Bearer $token", roomId, isReady)

                Log.d(TAG, "Ready status: $isReady")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to set ready", e)
                isReady = !isReady // Revert

                // Revert local room state
                currentRoom?.let { room ->
                    val updatedPlayers = room.players.map { player ->
                        if (player.id == localPlayerId) {
                            player.copy(isReady = isReady)
                        } else {
                            player
                        }
                    }
                    currentRoom = room.copy(players = updatedPlayers)
                }
            }
        }
    }

    /**
     * Start the game (host only)
     */
    fun startGameAsHost() {
        viewModelScope.launch {
            try {
                val token = authToken ?: return@launch
                val roomId = currentRoom?.id ?: return@launch

                Log.d(TAG, "Starting game for room: $roomId")

                // Make API call to start game
                api.startGame("Bearer $token", roomId)
                Log.d(TAG, "Game start API call successful")

                // Update local room status immediately (server should also send room_update or game_started)
                currentRoom?.let { room ->
                    currentRoom = room.copy(status = RoomStatus.IN_PROGRESS)
                    Log.d(TAG, "Room status updated to IN_PROGRESS locally")
                }

                // Start the game locally (this will be confirmed by WebSocket message)
                // Adding a small delay to allow WebSocket message to arrive first
                delay(500)

                // If game hasn't started from WebSocket message, start it now
                if (!isInGame) {
                    Log.d(TAG, "Starting game locally (WebSocket message not received)")
                    startGame()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start game", e)
                errorMessage = "Failed to start game: ${e.message}"
            }
        }
    }

    /**
     * Refresh available rooms list
     */
    fun loadAvailableRooms(gameMode: GameMode? = null) {
        viewModelScope.launch {
            try {
                val token = authToken ?: return@launch
                val response = api.listRooms("Bearer $token", gameMode = gameMode, status = RoomStatus.WAITING)
                availableRooms = response.rooms
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load rooms", e)
            }
        }
    }

    // --- Matchmaking ---

    /**
     * Start matchmaking
     */
    fun startMatchmaking(gameMode: GameMode) {
        viewModelScope.launch {
            try {
                val token = authToken ?: return@launch
                isMatchmaking = true

                val request = MatchmakingRequest(gameMode, playerStats?.skillRating)
                val response = api.joinMatchmaking("Bearer $token", request)

                if (response.status == MatchmakingStatus.FOUND && response.room != null) {
                    isMatchmaking = false
                    joinRoom(response.room.id)
                } else {
                    // Poll for match
                    pollMatchmaking()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start matchmaking", e)
                isMatchmaking = false
                errorMessage = "Matchmaking failed: ${e.message}"
            }
        }
    }

    /**
     * Cancel matchmaking
     */
    fun cancelMatchmaking() {
        viewModelScope.launch {
            try {
                val token = authToken ?: return@launch
                api.leaveMatchmaking("Bearer $token")
                isMatchmaking = false
            } catch (e: Exception) {
                Log.e(TAG, "Failed to cancel matchmaking", e)
            }
        }
    }

    private fun pollMatchmaking() {
        viewModelScope.launch {
            while (isMatchmaking) {
                try {
                    val token = authToken ?: break
                    val response = api.getMatchmakingStatus("Bearer $token")

                    when (response.status) {
                        MatchmakingStatus.FOUND -> {
                            isMatchmaking = false
                            response.room?.let { joinRoom(it.id) }
                        }
                        MatchmakingStatus.TIMEOUT, MatchmakingStatus.CANCELLED -> {
                            isMatchmaking = false
                            errorMessage = "Matchmaking timed out"
                        }
                        MatchmakingStatus.SEARCHING -> {
                            delay(2000) // Poll every 2 seconds
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Matchmaking poll failed", e)
                    break
                }
            }
        }
    }

    // --- Game Input/State ---

    /**
     * Update local player input (call this from game loop)
     */
    fun updateInput(inputX: Float, inputY: Float, action: Int = 0) {
        lastInputX = inputX
        lastInputY = inputY
        lastAction = action
    }

    private fun startGame() {
        isInGame = true

        // Setup native multiplayer session
        currentRoom?.let { room ->
            val timeLimit = room.settings.timeLimit
            MultiplayerBridge.setupSession(room.id, localPlayerId, timeLimit)
        }

        // Start game with initial state from server (map, enemies, etc. will be set from game_started message)
        MultiplayerBridge.startGame(gameState)

        startInputSending()
        Log.d(TAG, "Game started!")
    }

    /**
     * Server-Authoritative: Only send raw joystick input to server
     */
    private fun startInputSending() {
        inputJob?.cancel()
        inputJob = viewModelScope.launch {
            var sequenceNumber = 0
            while (isActive && isInGame) {
                val roomId = currentRoom?.id
                if (roomId != null && connectionState == ConnectionState.CONNECTED) {
                    // Get raw joystick input from native (only -1 to 1 values)
                    val joystickInput = MultiplayerBridge.getJoystickInput()
                    val abilityPressed = MultiplayerBridge.isAbilityPressed()

                    // Send only input to server - server calculates position
                    webSocket?.sendPlayerInput(
                        roomId = roomId,
                        playerId = localPlayerId,
                        inputX = joystickInput.inputX,
                        inputY = joystickInput.inputY,
                        abilityPressed = abilityPressed,
                        sequenceNumber = sequenceNumber++
                    )
                }
                delay(INPUT_SEND_RATE_MS)
            }
        }
    }

    private fun stopInputSending() {
        inputJob?.cancel()
        inputJob = null
    }

    /**
     * Server-Authoritative: Sync ALL state from server to native engine
     */
    private fun syncGameStateFromServer(state: MultiplayerGameState) {
        // Update map if provided (initial) or changed (delta)
        state.map?.let { map ->
            MultiplayerBridge.setMap(map)
            Log.d(TAG, "Set initial map from server: ${map.width}x${map.height}")
        }

        // Apply map changes (delta updates for destroyed walls, collected coins, etc.)
        if (state.mapChanges.isNotEmpty()) {
            MultiplayerBridge.applyMapChanges(state.mapChanges)
            Log.d(TAG, "Applied ${state.mapChanges.size} map changes from server")
        }

        // Update local player state from server (authoritative position)
        state.players.find { it.playerId == localPlayerId }?.let { localPlayer ->
            MultiplayerBridge.setLocalPlayerState(localPlayer)
        }

        // Update other players
        val others = state.players.filter { it.playerId != localPlayerId }
        otherPlayers = others
        if (others.isNotEmpty()) {
            MultiplayerBridge.syncRemotePlayers(others)
        }

        // Update enemies from server
        if (state.enemies.isNotEmpty()) {
            MultiplayerBridge.syncEnemies(state.enemies)
        }

        // Update projectiles from server
        MultiplayerBridge.syncProjectiles(state.projectiles)

        // Process game events for sound/visual effects
        if (state.events.isNotEmpty()) {
            MultiplayerBridge.processServerEvents(state.events)
            handleServerEvents(state.events)
        }

        // Update game time
        MultiplayerBridge.setGameTimeNative(state.gameTime, state.timeRemaining)
    }

    /**
     * Handle server events for UI updates
     */
    private fun handleServerEvents(events: List<ServerGameEvent>) {
        for (event in events) {
            when (event.type) {
                "PLAYER_DIED" -> {
                    val playerId = event.data["playerId"]
                    if (playerId == localPlayerId) {
                        Log.d(TAG, "Local player died!")
                    }
                }
                "GAME_OVER" -> {
                    val winnerId = event.data["winnerId"]
                    Log.d(TAG, "Game over! Winner: $winnerId")
                }
                "COIN_COLLECTED" -> {
                    Log.d(TAG, "Coin collected by ${event.data["playerId"]}")
                }
                "ENEMY_KILLED" -> {
                    Log.d(TAG, "Enemy killed by ${event.data["killerId"]}")
                }
                else -> {
                    Log.d(TAG, "Server event: ${event.type}")
                }
            }
        }
    }

    /**
     * Get other players for native engine sync
     */
    fun getOtherPlayersForNative(): FloatArray {
        // Format: [playerId_hash, x, y, rotation, health, ...]
        val data = mutableListOf<Float>()
        for (player in otherPlayers) {
            data.add(player.playerId.hashCode().toFloat())
            data.add(player.positionX)
            data.add(player.positionY)
            data.add(player.rotation)
            data.add(player.health.toFloat())
            data.add(if (player.isAlive) 1f else 0f)
        }
        return data.toFloatArray()
    }

    // --- Chat ---

    /**
     * Send a chat message
     */
    fun sendChatMessage(message: String) {
        val roomId = currentRoom?.id ?: return
        webSocket?.sendChat(roomId, localPlayerId, localPlayerName, message)
    }

    // --- Stats ---

    private suspend fun loadPlayerStats() {
        try {
            val token = authToken ?: return
            playerStats = api.getPlayerStats("Bearer $token")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load player stats", e)
        }
    }

    // --- Helpers ---

    private fun createLocalPlayer(isHost: Boolean): MultiplayerPlayer {
        return MultiplayerPlayer(
            id = localPlayerId,
            displayName = localPlayerName,
            isHost = isHost,
            isReady = false
        )
    }

    fun clearError() {
        errorMessage = null
    }

    // --- Invitation System ---

    /**
     * Generate an invitation link for the current room
     * Returns both a deep link (for app users) and a web link (fallback)
     */
    fun generateInviteLink(): String? {
        val room = currentRoom ?: return null
        val roomName = java.net.URLEncoder.encode(room.name, "UTF-8")
        val hostName = java.net.URLEncoder.encode(localPlayerName, "UTF-8")
        // Use the custom scheme format: mazegame://join/ROOM_ID?name=xxx&host=xxx
        return "mazegame://join/${room.id}?name=$roomName&host=$hostName"
    }

    /**
     * Generate a web-based invitation link (works universally)
     */
    fun generateWebInviteLink(): String? {
        val room = currentRoom ?: return null
        val roomName = java.net.URLEncoder.encode(room.name, "UTF-8")
        val hostName = java.net.URLEncoder.encode(localPlayerName, "UTF-8")
        // Web link that can redirect to app or show download page
        return "https://mazegame.app/join/${room.id}?name=$roomName&host=$hostName"
    }

    /**
     * Generate a shareable invitation message (plain text fallback)
     */
    fun generateInviteMessage(): String? {
        val room = currentRoom ?: return null
        val webLink = generateWebInviteLink() ?: return null
        return """
🎮 Join my game in Maze Explorer!

Room: ${room.name}
Host: $localPlayerName
Players: ${room.players.size}/${room.maxPlayers}
Mode: ${room.gameMode.name.replace("_", " ")}

$webLink
        """.trim()
    }

    /**
     * Generate an HTML invitation message with clickable link
     */
    fun generateInviteMessageHtml(): String? {
        val room = currentRoom ?: return null
        val webLink = generateWebInviteLink() ?: return null
        return """
🎮 <b>Join my game!</b>

<b>Room:</b> ${room.name}
<b>Host:</b> $localPlayerName
<b>Players:</b> ${room.players.size}/${room.maxPlayers}
<b>Mode:</b> ${room.gameMode.name.replace("_", " ")}

<
<a href="$webLink">👉 Tap here to join!</a>
        """.trim()
    }

    /**
     * Generate invitation data for sharing
     */
    data class InvitationData(
        val roomId: String,
        val roomName: String,
        val hostName: String,
        val playerCount: Int,
        val maxPlayers: Int,
        val gameMode: String,
        val deepLink: String,
        val webLink: String,
        val message: String,
        val messageHtml: String
    )

    /**
     * Get complete invitation data for the current room
     */
    fun getInvitationData(): InvitationData? {
        val room = currentRoom ?: return null
        val appLink = generateInviteLink() ?: return null
        val webLink = generateWebInviteLink() ?: return null
        val message = generateInviteMessage() ?: return null
        val messageHtml = generateInviteMessageHtml() ?: return null

        return InvitationData(
            roomId = room.id,
            roomName = room.name,
            hostName = localPlayerName,
            playerCount = room.players.size,
            maxPlayers = room.maxPlayers,
            gameMode = room.gameMode.name.replace("_", " "),
            deepLink = appLink,
            webLink = webLink,
            message = message,
            messageHtml = messageHtml
        )
    }

    /**
     * Handle a deep link invitation
     * Returns true if the deep link was handled
     * Supports formats:
     * - mazegame://join/ROOM_ID?name=xxx
     * - mazegame://join?roomId=ROOM_ID
     * - https://mazegame.app/join/ROOM_ID?name=xxx
     * - https://mazegame.app/join?roomId=ROOM_ID
     */
    fun handleInviteDeepLink(uri: android.net.Uri): Boolean {
        val scheme = uri.scheme ?: return false
        val host = uri.host ?: return false
        val path = uri.path ?: ""

        Log.d(TAG, "Handling deep link: scheme=$scheme, host=$host, path=$path, query=${uri.query}")

        // Check if it's a valid invitation link
        val isValidScheme = when {
            // Custom scheme: mazegame://join/ROOM_ID or mazegame://join?roomId=xxx
            scheme == "mazegame" && host == "join" -> true
            // Web link: https://mazegame.app/join/ROOM_ID or https://mazegame.app/join?roomId=xxx
            scheme == "https" && host == "mazegame.app" && path.startsWith("/join") -> true
            else -> false
        }

        if (!isValidScheme) {
            Log.d(TAG, "Invalid deep link scheme")
            return false
        }

        // Extract room ID - try path segments first, then query parameter
        val roomId = when {
            // Path format: /join/ROOM_ID or just /ROOM_ID for custom scheme
            scheme == "mazegame" && path.isNotEmpty() -> {
                // For mazegame://join/ROOM_ID, path would be /ROOM_ID
                path.removePrefix("/").takeIf { it.isNotEmpty() }
            }
            scheme == "https" && path.startsWith("/join/") -> {
                // For https://mazegame.app/join/ROOM_ID
                path.removePrefix("/join/").split("?").firstOrNull()?.takeIf { it.isNotEmpty() }
            }
            else -> null
        } ?: uri.getQueryParameter("roomId") // Fallback to query parameter

        if (roomId.isNullOrEmpty()) {
            Log.e(TAG, "No room ID found in deep link")
            return false
        }

        Log.d(TAG, "Extracted room ID: $roomId")

        // If not authenticated, save the pending room and authenticate first
        if (!isAuthenticated) {
            Log.d(TAG, "Not authenticated, saving pending room: $roomId")
            pendingRoomId = roomId
            return true
        }

        // Join the room
        Log.d(TAG, "Joining room: $roomId")
        joinRoom(roomId)
        return true
    }

    /**
     * Pending room ID for joining after authentication
     */
    var pendingRoomId: String? = null
        private set

    /**
     * Clear and get the pending room ID (for joining after auth)
     */
    fun consumePendingRoom(): String? {
        val roomId = pendingRoomId
        pendingRoomId = null
        return roomId
    }

    /**
     * Check if there's a pending room to join after authentication
     * Call this after successful authentication
     */
    fun checkPendingRoomJoin() {
        val roomId = consumePendingRoom()
        if (roomId != null && isAuthenticated) {
            Log.d(TAG, "Joining pending room after auth: $roomId")
            joinRoom(roomId)
        }
    }

    override fun onCleared() {
        super.onCleared()
        disconnect()
    }
}

