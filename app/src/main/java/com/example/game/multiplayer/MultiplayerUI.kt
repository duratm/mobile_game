package com.example.game.multiplayer

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Main multiplayer menu screen
 */
@Composable
fun MultiplayerMenuScreen(
    viewModel: MultiplayerViewModel,
    onBack: () -> Unit,
    onGameStart: (() -> Unit)? = null
) {
    var showCreateRoom by remember { mutableStateOf(false) }
    var showMatchmaking by remember { mutableStateOf(false) }

    // Observe isInGame and trigger callback when game starts
    LaunchedEffect(viewModel.isInGame) {
        if (viewModel.isInGame) {
            onGameStart?.invoke()
        }
    }

    // If in game, only show the minimal in-game HUD overlay
    if (viewModel.isInGame) {
        MultiplayerInGameScreen(
            viewModel = viewModel,
            onLeaveGame = {
                viewModel.leaveRoom()
            }
        )
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF1A1A2E))
    ) {
        // Show authentication screen if not authenticated
        if (!viewModel.isAuthenticated) {
            MultiplayerAuthScreen(
                viewModel = viewModel,
                onBack = onBack
            )
            return@Box
        }

        // Show lobby screen if in room
        if (viewModel.isInRoom) {
            viewModel.currentRoom?.let { room ->
                LobbyScreen(
                    room = room,
                    localPlayerId = viewModel.localPlayerId,
                    isReady = viewModel.isReady,
                    chatHistory = viewModel.chatHistory,
                    onToggleReady = { viewModel.toggleReady() },
                    onStartGame = { viewModel.startGameAsHost() },
                    onLeaveRoom = { viewModel.leaveRoom() },
                    onSendChat = { viewModel.sendChatMessage(it) },
                    onInvite = { viewModel.getInvitationData() }
                )
            }
            return@Box
        }

        // Main menu content (when not in room and not in game)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
                }
                Text(
                    "MULTIPLAYER",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center
                )
                // Connection status indicator
                ConnectionStatusIndicator(viewModel.connectionState)
            }

            Spacer(modifier = Modifier.height(32.dp))

            // Error message
            viewModel.errorMessage?.let { error ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF8B0000))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Warning, "Error", tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(error, color = Color.White, modifier = Modifier.weight(1f))
                        IconButton(onClick = { viewModel.clearError() }) {
                            Icon(Icons.Default.Close, "Dismiss", tint = Color.White)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

            // Main menu buttons
            if (!viewModel.isMatchmaking) {
                MultiplayerMenuButtons(
                    onQuickPlay = { showMatchmaking = true },
                    onCreateRoom = { showCreateRoom = true },
                    onBrowseRooms = { viewModel.loadAvailableRooms() }
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Available rooms list
                if (viewModel.availableRooms.isNotEmpty()) {
                    Text(
                        "AVAILABLE ROOMS",
                        color = Color.Gray,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(viewModel.availableRooms) { room ->
                            RoomListItem(
                                room = room,
                                onClick = { viewModel.joinRoom(room.id) }
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Default.Search,
                                "No rooms",
                                tint = Color.Gray,
                                modifier = Modifier.size(64.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("No rooms available", color = Color.Gray)
                            TextButton(onClick = { viewModel.loadAvailableRooms() }) {
                                Text("Refresh")
                            }
                        }
                    }
                }
            }

            // Player stats
            viewModel.playerStats?.let { stats ->
                Spacer(modifier = Modifier.height(16.dp))
                PlayerStatsCard(stats)
            }
        }

        // Create room dialog
        if (showCreateRoom) {
            CreateRoomDialog(
                onDismiss = { showCreateRoom = false },
                onCreate = { name, maxPlayers, gameMode ->
                    viewModel.createRoom(name, maxPlayers, gameMode)
                    showCreateRoom = false
                }
            )
        }

        // Matchmaking dialog
        if (showMatchmaking || viewModel.isMatchmaking) {
            MatchmakingDialog(
                isSearching = viewModel.isMatchmaking,
                onStartSearch = { gameMode ->
                    viewModel.startMatchmaking(gameMode)
                },
                onCancel = {
                    viewModel.cancelMatchmaking()
                    showMatchmaking = false
                }
            )
        }
    }
}

@Composable
fun MultiplayerMenuButtons(
    onQuickPlay: () -> Unit,
    onCreateRoom: () -> Unit,
    onBrowseRooms: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Quick Play button
        Button(
            onClick = onQuickPlay,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00D4AA)),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(Icons.Default.PlayArrow, "Quick Play")
            Spacer(modifier = Modifier.width(8.dp))
            Text("QUICK PLAY", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Create Room button
            Button(
                onClick = onCreateRoom,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A90D9)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Add, "Create")
                Spacer(modifier = Modifier.width(4.dp))
                Text("CREATE")
            }

            // Browse Rooms button
            Button(
                onClick = onBrowseRooms,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF9B59B6)),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Refresh, "Refresh")
                Spacer(modifier = Modifier.width(4.dp))
                Text("REFRESH")
            }
        }
    }
}

/**
 * Authentication screen for multiplayer
 */
@Composable
fun MultiplayerAuthScreen(
    viewModel: MultiplayerViewModel,
    onBack: () -> Unit
) {
    var guestName by remember { mutableStateOf("") }
    var showGuestLogin by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White)
            }
            Text(
                "SIGN IN TO PLAY",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.width(48.dp)) // Balance the back button
        }

        Spacer(modifier = Modifier.weight(0.3f))

        // Icon
        Icon(
            Icons.Default.Person,
            contentDescription = "Sign In",
            tint = Color(0xFF00D4AA),
            modifier = Modifier.size(80.dp)
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            "Sign in to access multiplayer",
            color = Color.Gray,
            fontSize = 16.sp,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(32.dp))

        // Error message
        viewModel.authError?.let { error ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF8B0000))
            ) {
                Text(
                    error,
                    color = Color.White,
                    modifier = Modifier.padding(12.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        if (viewModel.isAuthenticating) {
            CircularProgressIndicator(color = Color(0xFF00D4AA))
            Spacer(modifier = Modifier.height(16.dp))
            Text("Signing in...", color = Color.Gray)
        } else if (showGuestLogin) {
            // Guest login form
            OutlinedTextField(
                value = guestName,
                onValueChange = { guestName = it },
                label = { Text("Display Name") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedBorderColor = Color(0xFF00D4AA),
                    unfocusedBorderColor = Color.Gray,
                    focusedLabelColor = Color(0xFF00D4AA),
                    unfocusedLabelColor = Color.Gray
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = { showGuestLogin = false },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        if (guestName.isNotBlank()) {
                            viewModel.signInAsGuest(guestName.trim())
                        }
                    },
                    enabled = guestName.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A90D9))
                ) {
                    Text("Continue")
                }
            }
        } else {
            // Sign in buttons
            Button(
                onClick = { viewModel.signInWithGoogle() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    "Sign in with Google",
                    color = Color.Black,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedButton(
                onClick = { showGuestLogin = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Person, "Guest", modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "Play as Guest",
                    fontSize = 16.sp
                )
            }
        }

        Spacer(modifier = Modifier.weight(0.5f))

        Text(
            "Guest accounts have limited features.\nSign in with Google for full access.",
            color = Color.Gray,
            fontSize = 12.sp,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun ConnectionStatusIndicator(state: ConnectionState) {
    val (color, icon) = when (state) {
        ConnectionState.CONNECTED -> Color.Green to Icons.Default.CheckCircle
        ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> Color.Yellow to Icons.Default.Refresh
        ConnectionState.ERROR -> Color.Red to Icons.Default.Warning
        ConnectionState.DISCONNECTED -> Color.Gray to Icons.Default.Close
    }

    Icon(
        icon,
        contentDescription = "Connection: $state",
        tint = color,
        modifier = Modifier.size(24.dp)
    )
}

@Composable
fun RoomListItem(
    room: GameRoom,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2D2D44)),
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Game mode icon
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF4A90D9)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    when (room.gameMode) {
                        GameMode.FREE_FOR_ALL -> Icons.Default.Person
                        GameMode.TEAM_DEATHMATCH -> Icons.Default.AccountCircle
                        GameMode.COOPERATIVE -> Icons.Default.Favorite
                        GameMode.RACE -> Icons.Default.Star
                    },
                    contentDescription = room.gameMode.name,
                    tint = Color.White
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    room.name,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    room.gameMode.name.replace("_", " "),
                    color = Color.Gray,
                    fontSize = 12.sp
                )
            }

            // Player count
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Person, "Players", tint = Color.Gray, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    "${room.players.size}/${room.maxPlayers}",
                    color = if (room.players.size < room.maxPlayers) Color.Green else Color.Red
                )
            }
        }
    }
}

@Composable
fun CreateRoomDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, maxPlayers: Int, gameMode: GameMode) -> Unit
) {
    var roomName by remember { mutableStateOf("") }
    var maxPlayers by remember { mutableIntStateOf(4) }
    var selectedMode by remember { mutableStateOf(GameMode.FREE_FOR_ALL) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Room") },
        containerColor = Color(0xFF2D2D44),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        text = {
            Column {
                OutlinedTextField(
                    value = roomName,
                    onValueChange = { roomName = it },
                    label = { Text("Room Name") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text("Max Players: $maxPlayers")
                Slider(
                    value = maxPlayers.toFloat(),
                    onValueChange = { maxPlayers = it.toInt() },
                    valueRange = 2f..8f,
                    steps = 5
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text("Game Mode")
                GameMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedMode = mode }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode }
                        )
                        Text(mode.name.replace("_", " "), color = Color.White)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(roomName.ifEmpty { "Game Room" }, maxPlayers, selectedMode) }
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun MatchmakingDialog(
    isSearching: Boolean,
    onStartSearch: (GameMode) -> Unit,
    onCancel: () -> Unit
) {
    var selectedMode by remember { mutableStateOf(GameMode.FREE_FOR_ALL) }

    AlertDialog(
        onDismissRequest = { if (!isSearching) onCancel() },
        containerColor = Color(0xFF2D2D44),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = {
            Text(if (isSearching) "Finding Match..." else "Quick Play")
        },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isSearching) {
                    CircularProgressIndicator(color = Color.Cyan)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Searching for players...", color = Color.Gray)
                } else {
                    Text("Select Game Mode")
                    Spacer(modifier = Modifier.height(8.dp))
                    GameMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedMode = mode }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedMode == mode,
                                onClick = { selectedMode = mode }
                            )
                            Text(mode.name.replace("_", " "), color = Color.White)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!isSearching) {
                Button(onClick = { onStartSearch(selectedMode) }) {
                    Text("Find Match")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(if (isSearching) "Cancel Search" else "Back")
            }
        }
    )
}

@Composable
fun LobbyScreen(
    room: GameRoom,
    localPlayerId: String,
    isReady: Boolean,
    chatHistory: List<ChatMessage>,
    onToggleReady: () -> Unit,
    onStartGame: () -> Unit,
    onLeaveRoom: () -> Unit,
    onSendChat: (String) -> Unit,
    onInvite: (() -> MultiplayerViewModel.InvitationData?)? = null
) {
    var chatInput by remember { mutableStateOf("") }
    var showShareDialog by remember { mutableStateOf(false) }
    val isHost = room.players.find { it.id == localPlayerId }?.isHost == true
    val allReady = room.players.all { it.isReady || it.isHost }
    val context = androidx.compose.ui.platform.LocalContext.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF1A1A2E))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onLeaveRoom) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Leave", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        room.name,
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        room.gameMode.name.replace("_", " "),
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
                // Invite button
                if (onInvite != null && room.players.size < room.maxPlayers) {
                    IconButton(onClick = { showShareDialog = true }) {
                        Icon(Icons.Default.Share, "Invite", tint = Color(0xFF00D4AA))
                    }
                }
                Text(
                    "${room.players.size}/${room.maxPlayers}",
                    color = Color.White
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Players list
            Text("PLAYERS", color = Color.Gray, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier.weight(0.4f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(room.players) { player ->
                    PlayerListItem(
                        player = player,
                        isLocal = player.id == localPlayerId
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Chat
            Text("CHAT", color = Color.Gray, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.4f),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF2D2D44))
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    reverseLayout = true
                ) {
                    items(chatHistory.reversed()) { message ->
                        Text(
                            "${message.playerName}: ${message.message}",
                            color = if (message.playerId == localPlayerId) Color.Cyan else Color.White,
                            fontSize = 14.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Chat input
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = chatInput,
                    onValueChange = { chatInput = it },
                    placeholder = { Text("Type a message...") },
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (chatInput.isNotBlank()) {
                            onSendChat(chatInput)
                            chatInput = ""
                        }
                    }),
                    singleLine = true
                )
                IconButton(onClick = {
                    if (chatInput.isNotBlank()) {
                        onSendChat(chatInput)
                        chatInput = ""
                    }
                }) {
                    Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = Color.Cyan)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Ready button
                Button(
                    onClick = onToggleReady,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isReady) Color.Green else Color.Gray
                    )
                ) {
                    Text(if (isReady) "READY ✓" else "NOT READY")
                }

                // Start button (host only)
                if (isHost) {
                    Button(
                        onClick = onStartGame,
                        modifier = Modifier.weight(1f),
                        enabled = allReady && room.players.size >= 2,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00D4AA))
                    ) {
                        Text("START GAME")
                    }
                }
            }
        }

        // Share invitation dialog
        if (showShareDialog && onInvite != null) {
            ShareInvitationDialog(
                invitationData = onInvite(),
                onDismiss = { showShareDialog = false },
                onShare = { invitation ->
                    val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/html"
                        putExtra(android.content.Intent.EXTRA_SUBJECT, "Join my game in Maze Explorer!")
                        // Include both plain text and HTML for maximum compatibility
                        putExtra(android.content.Intent.EXTRA_TEXT, invitation.message)
                        putExtra(android.content.Intent.EXTRA_HTML_TEXT, invitation.messageHtml)
                    }
                    context.startActivity(android.content.Intent.createChooser(shareIntent, "Share Invitation"))
                    showShareDialog = false
                },
                onCopyLink = { invitation ->
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val clip = android.content.ClipData.newPlainText("Game Invite Link", invitation.webLink)
                    clipboard.setPrimaryClip(clip)
                    showShareDialog = false
                }
            )
        }
    }
}

@Composable
fun PlayerListItem(
    player: MultiplayerPlayer,
    isLocal: Boolean
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isLocal) Color(0xFF3D3D5C) else Color(0xFF2D2D44)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Player avatar
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF4A90D9)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    player.displayName.firstOrNull()?.uppercase() ?: "?",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        player.displayName,
                        color = Color.White,
                        fontWeight = if (isLocal) FontWeight.Bold else FontWeight.Normal
                    )
                    if (player.isHost) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            Icons.Default.Star,
                            "Host",
                            tint = Color.Yellow,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Ready status
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(if (player.isReady) Color.Green else Color.Gray),
                contentAlignment = Alignment.Center
            ) {
                if (player.isReady) {
                    Icon(
                        Icons.Default.Check,
                        "Ready",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun PlayerStatsCard(stats: PlayerMultiplayerStats) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF2D2D44))
    ) {
        Row(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            StatItem("Rank", stats.rank)
            StatItem("Wins", stats.totalWins.toString())
            StatItem("Win Rate", "${(stats.winRate * 100).toInt()}%")
            StatItem("Rating", stats.skillRating.toString())
        }
    }
}

@Composable
fun StatItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(label, color = Color.Gray, fontSize = 12.sp)
    }
}

/**
 * In-game multiplayer screen overlay
 * Shows game status, other players, and chat during multiplayer game
 */
@Composable
fun MultiplayerInGameScreen(
    viewModel: MultiplayerViewModel,
    onLeaveGame: () -> Unit
) {
    var showChat by remember { mutableStateOf(false) }
    var chatMessage by remember { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
    ) {
        // Top bar with game info
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.5f))
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Room name and player count
            Column {
                Text(
                    viewModel.currentRoom?.name ?: "Game",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
                Text(
                    "${viewModel.otherPlayers.size + 1} players",
                    color = Color.Gray,
                    fontSize = 12.sp
                )
            }

            // Game mode
            viewModel.currentRoom?.let { room ->
                Text(
                    room.gameMode.name.replace("_", " "),
                    color = Color(0xFF00D4AA),
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp
                )
            }

            // Leave button
            IconButton(
                onClick = onLeaveGame,
                modifier = Modifier
                    .background(Color.Red.copy(alpha = 0.3f), CircleShape)
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Leave Game",
                    tint = Color.White
                )
            }
        }

        // Other players list (right side)
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 8.dp, top = 60.dp)
                .width(150.dp)
        ) {
            Text(
                "Players",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            viewModel.otherPlayers.forEach { player ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (player.isAlive) Color(0xFF2D2D44).copy(alpha = 0.8f)
                        else Color.Red.copy(alpha = 0.3f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Health indicator
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(
                                    if (player.isAlive) Color.Green else Color.Red,
                                    CircleShape
                                )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                player.playerId.take(8),
                                color = Color.White,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                            Text(
                                "HP: ${player.health}",
                                color = if (player.isAlive) Color.Green else Color.Red,
                                fontSize = 10.sp
                            )
                        }
                        Text(
                            "${player.score}",
                            color = Color.Yellow,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // Chat toggle button
        IconButton(
            onClick = { showChat = !showChat },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(16.dp)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = "Chat",
                tint = Color.White
            )
        }

        // Chat panel
        AnimatedVisibility(
            visible = showChat,
            enter = slideInHorizontally() + fadeIn(),
            exit = slideOutHorizontally() + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, bottom = 72.dp)
        ) {
            Card(
                modifier = Modifier
                    .width(300.dp)
                    .height(200.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A2E).copy(alpha = 0.9f))
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Chat messages
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .padding(8.dp),
                        reverseLayout = true
                    ) {
                        items(viewModel.chatHistory.reversed()) { msg ->
                            Text(
                                "${msg.playerName}: ${msg.message}",
                                color = Color.White,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                        }
                    }

                    // Chat input
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = chatMessage,
                            onValueChange = { chatMessage = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Message...", color = Color.Gray, fontSize = 12.sp) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = Color(0xFF00D4AA),
                                unfocusedBorderColor = Color.Gray
                            ),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (chatMessage.isNotBlank()) {
                                        viewModel.sendChatMessage(chatMessage)
                                        chatMessage = ""
                                    }
                                }
                            )
                        )
                        IconButton(
                            onClick = {
                                if (chatMessage.isNotBlank()) {
                                    viewModel.sendChatMessage(chatMessage)
                                    chatMessage = ""
                                }
                            }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send",
                                tint = Color(0xFF00D4AA)
                            )
                        }
                    }
                }
            }
        }

        // Connection status indicator
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 60.dp, end = 8.dp)
                .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(
                        when (viewModel.connectionState) {
                            ConnectionState.CONNECTED -> Color.Green
                            ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> Color.Yellow
                            else -> Color.Red
                        },
                        CircleShape
                    )
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                viewModel.connectionState.name,
                color = Color.White,
                fontSize = 10.sp
            )
        }
    }
}

/**
 * Dialog for sharing game invitations via various methods
 */
@Composable
fun ShareInvitationDialog(
    invitationData: MultiplayerViewModel.InvitationData?,
    onDismiss: () -> Unit,
    onShare: (MultiplayerViewModel.InvitationData) -> Unit,
    onCopyLink: (MultiplayerViewModel.InvitationData) -> Unit
) {
    if (invitationData == null) {
        onDismiss()
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF2D2D44),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Share,
                    contentDescription = "Invite",
                    tint = Color(0xFF00D4AA),
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text("Invite Friends", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Room info card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A2E))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            invitationData.roomName,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row {
                            Text("Host: ", color = Color.Gray, fontSize = 14.sp)
                            Text(invitationData.hostName, color = Color.Cyan, fontSize = 14.sp)
                        }
                        Row {
                            Text("Mode: ", color = Color.Gray, fontSize = 14.sp)
                            Text(invitationData.gameMode, color = Color.White, fontSize = 14.sp)
                        }
                        Row {
                            Text("Players: ", color = Color.Gray, fontSize = 14.sp)
                            Text(
                                "${invitationData.playerCount}/${invitationData.maxPlayers}",
                                color = if (invitationData.playerCount < invitationData.maxPlayers) Color.Green else Color.Red,
                                fontSize = 14.sp
                            )
                        }
                    }
                }

                // Share options
                Text(
                    "Share via:",
                    color = Color.Gray,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )

                // Share button (opens Android share sheet)
                Button(
                    onClick = { onShare(invitationData) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4A90D9))
                ) {
                    Icon(Icons.Default.Share, "Share", modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Share via Apps")
                }

                // Copy web link button (primary - works universally)
                OutlinedButton(
                    onClick = { onCopyLink(invitationData) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                ) {
                    Icon(Icons.Default.Add, "Copy", modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Copy Web Link")
                }

                // Link preview showing web link
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A2E))
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Text("Web Link (tap to copy):", color = Color.Gray, fontSize = 10.sp)
                        Text(
                            invitationData.webLink,
                            color = Color.Cyan,
                            fontSize = 11.sp,
                            maxLines = 2
                        )
                    }
                }

                // Room ID for manual entry
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1A2E))
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Text("Room ID (for manual join):", color = Color.Gray, fontSize = 10.sp)
                        Text(
                            invitationData.roomId,
                            color = Color.Yellow,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = Color.Gray)
            }
        }
    )
}
