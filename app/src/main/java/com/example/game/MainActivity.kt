package com.example.game

import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.game.ads.AdManager
import com.example.game.auth.AuthRepository
import com.example.game.multiplayer.MultiplayerApi
import com.example.game.multiplayer.MultiplayerMenuScreen
import com.example.game.multiplayer.MultiplayerViewModel
import com.google.androidgamesdk.GameActivity
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.serialization.json.Json
import kotlinx.coroutines.launch

private var json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

class MainActivity : GameActivity() {

    private val serverUrl = "http://172.20.10.5:3000"

    // Ad Manager for showing interstitial ads
    private lateinit var adManager: AdManager

    // Shared AuthRepository for the entire application
    private val authRepository: AuthRepository by lazy {
        AuthRepository(this)
    }

    // Shared OkHttpClient and Retrofit instance
    private val okHttpClient: OkHttpClient by lazy {
        val logging = HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BODY }
        OkHttpClient.Builder().addInterceptor(logging).build()
    }

    private val retrofit: Retrofit by lazy {
        Retrofit.Builder()
            .baseUrl(serverUrl)
            .client(okHttpClient)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
    }

    private val viewModel: GameViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val api = retrofit.create(GameApi::class.java)
                return GameViewModel(api, authRepository) as T
            }
        }
    }

    private val multiplayerViewModel: MultiplayerViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val api = retrofit.create(MultiplayerApi::class.java)
                return MultiplayerViewModel(api, serverUrl, authRepository) as T
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Initialize Ad Manager
        adManager = AdManager(this)
        adManager.initialize()

        viewModel.initialize(this)

        // Handle deep link if the app was launched from an invitation
        handleDeepLink(intent)

        val composeView = ComposeView(this).apply {
            setContent {
                if (viewModel.isInitializing) {
                    Box(Modifier.fillMaxSize().background(Color.Black))
                } else if (!viewModel.isGameStarted) {
                    LoginScreen()
                } else {
                    GameUI()
                }
            }
        }
        
        addContentView(composeView, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Update the intent to the new one
        setIntent(intent)
        // Handle deep link when app is already running
        handleDeepLink(intent)
    }

    /**
     * Handle deep link invitations
     */
    private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data
        val action = intent?.action

        android.util.Log.d("MainActivity", "handleDeepLink: action=$action, uri=$uri")

        if (uri == null) {
            android.util.Log.d("MainActivity", "No URI in intent")
            return
        }

        android.util.Log.d("MainActivity", "Deep link URI: scheme=${uri.scheme}, host=${uri.host}, path=${uri.path}, query=${uri.query}")

        // Let the multiplayer view model handle the deep link
        if (multiplayerViewModel.handleInviteDeepLink(uri)) {
            android.util.Log.d("MainActivity", "Deep link handled successfully")
            // Deep link was handled - navigate to multiplayer screen
            // The GameUI will show multiplayer when there's a pending room
            viewModel.isGameStarted = true
        } else {
            android.util.Log.d("MainActivity", "Deep link NOT handled")
        }
    }

    /**
     * Share an invitation to the current multiplayer game
     */
    fun shareInvitation() {
        val invitation = multiplayerViewModel.getInvitationData() ?: return

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/html"
            putExtra(Intent.EXTRA_SUBJECT, "Join my game in Maze Explorer!")
            // Include both plain text and HTML for maximum compatibility
//            putExtra(Intent.EXTRA_TEXT, invitation.message)
            putExtra(Intent.EXTRA_HTML_TEXT, invitation.messageHtml)
        }

        startActivity(Intent.createChooser(shareIntent, "Share Invitation"))
    }

    /**
     * Show an interstitial ad (called when player dies)
     */
    fun showGameOverAd(onDismissed: (() -> Unit)? = null) {
        adManager.showInterstitialAd(this, onDismissed)
    }

    /**
     * Show a rewarded ad (called from shop to earn coins)
     */
    fun showRewardedAd(onRewardEarned: ((Int) -> Unit)? = null) {
        adManager.showRewardedAd(this, onRewardEarned)
    }

    /**
     * Check if a rewarded ad is ready
     */
    fun isRewardedAdReady(): Boolean = adManager.isRewardedAdReady()

    @Composable
    fun LoginScreen() {
        val scope = rememberCoroutineScope()
        var showGuestDialog by remember { mutableStateOf(false) }
        var guestName by remember { mutableStateOf("") }

        Box(modifier = Modifier.fillMaxSize().background(Color(0xFF121212)), contentAlignment = Alignment.Center) {
            val ctx = this@MainActivity
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("C++ MAZE GAME", color = Color.White, fontSize = 32.sp, modifier = Modifier.padding(bottom = 40.dp))
                if (viewModel.isConnecting) {
                    CircularProgressIndicator(color = Color.Cyan)
                    Text("Connecting...", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                } else {
                    Button(
                        onClick = { viewModel.signIn(ctx, isSilent = false) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White),
                        modifier = Modifier.height(50.dp).fillMaxWidth(0.7f)
                    ) {
                        Text("Sign In with Google", color = Color.Black)
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    OutlinedButton(
                        onClick = { showGuestDialog = true },
                        modifier = Modifier.height(50.dp).fillMaxWidth(0.7f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) {
                        Text("Play as Guest")
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    TextButton(onClick = {
                        viewModel.isGameStarted = true 
                        scope.launch {
                            viewModel.persistData(ctx)
                        }
                    }) {
                        Text("Play Offline", color = Color.Gray)
                    }
                }
            }
        }

        // Guest name dialog
        if (showGuestDialog) {
            AlertDialog(
                onDismissRequest = { showGuestDialog = false },
                title = { Text("Enter your name") },
                text = {
                    OutlinedTextField(
                        value = guestName,
                        onValueChange = { guestName = it },
                        label = { Text("Display Name") },
                        singleLine = true
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            if (guestName.isNotBlank()) {
                                viewModel.signInAsGuest(guestName.trim(), this@MainActivity)
                                showGuestDialog = false
                            }
                        }
                    ) {
                        Text("Play")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showGuestDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }

    @Composable
    fun GameUI() {
        var currentTab by remember { mutableIntStateOf(0) }
        // Show multiplayer screen if there's a pending room from deep link
        var showMultiplayer by remember { mutableStateOf(multiplayerViewModel.pendingRoomId != null) }

        // Check if we're in a multiplayer game
        val isInMultiplayerGame = multiplayerViewModel.isInGame

        // Auto-show multiplayer if pending room exists
        LaunchedEffect(multiplayerViewModel.pendingRoomId) {
            if (multiplayerViewModel.pendingRoomId != null) {
                showMultiplayer = true
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            // Always show the game content when in a multiplayer game or on the game tab
            if (isInMultiplayerGame || (!showMultiplayer && currentTab == 0)) {
                // Game rendering happens in native layer, just show HUD
                if (!isInMultiplayerGame) {
                    HUD(viewModel.coins, viewModel.multiplier, viewModel.drillCooldown, viewModel.activeUpgradeId)
                }
            }

            // Show multiplayer in-game HUD overlay when playing multiplayer
            if (isInMultiplayerGame) {
                MultiplayerMenuScreen(
                    viewModel = multiplayerViewModel,
                    onBack = {
                        // Leave game and go back to menu
                        multiplayerViewModel.leaveRoom()
                        showMultiplayer = false
                    },
                    onGameStart = {
                        // Game started - the MultiplayerInGameScreen will show as overlay
                    }
                )
            }
            // Show full multiplayer menu/lobby when not in game
            else if (showMultiplayer) {
                MultiplayerMenuScreen(
                    viewModel = multiplayerViewModel,
                    onBack = { showMultiplayer = false },
                    onGameStart = {
                        // Game is starting - will switch to in-game overlay
                    }
                )
            }
            // Show regular UI when not in multiplayer
            else {
                when (currentTab) {
                    1 -> ShopScreen(viewModel.coins)
                    2 -> BagScreen()
                }

                NavigationBar(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(80.dp),
                    containerColor = Color.Black.copy(alpha = 0.5f),
                    contentColor = Color.White
                ) {
                    NavigationBarItem(selected = currentTab == 0, onClick = { currentTab = 0 }, icon = { Icon(Icons.Default.Home, "Game") }, label = { Text("Game") })
                    NavigationBarItem(selected = currentTab == 1, onClick = { currentTab = 1 }, icon = { Icon(Icons.Default.ShoppingCart, "Shop") }, label = { Text("Shop") })
                    NavigationBarItem(selected = currentTab == 2, onClick = { currentTab = 2 }, icon = { Icon(Icons.Default.Person, "Bag") }, label = { Text("Bag") })
                    NavigationBarItem(selected = false, onClick = { showMultiplayer = true }, icon = { Icon(Icons.Default.PlayArrow, "Multiplayer") }, label = { Text("Online") })
                }
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun HUD(coins: Int, multiplier: Int, cooldown: Int, activeUpgrade: Int) {
        // Check solo game state
        val isSoloGameActive = viewModel.isSoloGameActive
        val isPlayerAlive = viewModel.isPlayerAlive
        val difficultyLevel = viewModel.difficultyLevel
        val playerHealth = viewModel.playerHealth
        val maxPlayerHealth = viewModel.maxPlayerHealth

        // Game Start Screen Overlay
        if (!isSoloGameActive && isPlayerAlive) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        "MAZE EXPLORER",
                        color = Color.Cyan,
                        fontSize = 36.sp,
                        style = MaterialTheme.typography.headlineLarge
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Text(
                        "Survive the maze, collect coins, avoid enemies!",
                        color = Color.White,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.height(40.dp))
                    Button(
                        onClick = { viewModel.startSoloGame() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Green),
                        modifier = Modifier.height(60.dp).fillMaxWidth(0.6f)
                    ) {
                        Text("START GAME", fontSize = 20.sp, color = Color.White)
                    }
                }
            }
            return
        }

        // Game Over Screen Overlay
        if (!isPlayerAlive) {
            // Track if we've already shown the ad for this death
            var hasShownAd by remember { mutableStateOf(false) }
            val activity = this@MainActivity

            // Show ad automatically when player dies (only once per death)
            LaunchedEffect(Unit) {
                if (!hasShownAd) {
                    hasShownAd = true
                    activity.showGameOverAd()
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.8f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        "GAME OVER",
                        color = Color.Red,
                        fontSize = 48.sp,
                        style = MaterialTheme.typography.headlineLarge
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Text(
                        "You reached level $difficultyLevel",
                        color = Color.White,
                        fontSize = 20.sp
                    )
                    Text(
                        "Coins collected: $coins",
                        color = Color.Yellow,
                        fontSize = 18.sp
                    )
                    Spacer(modifier = Modifier.height(40.dp))
                    Button(
                        onClick = { viewModel.resetSoloGame() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Cyan),
                        modifier = Modifier.height(60.dp).fillMaxWidth(0.6f)
                    ) {
                        Text("PLAY AGAIN", fontSize = 20.sp, color = Color.Black)
                    }
                }
            }
            return
        }

        // Normal HUD when game is active
        Column(modifier = Modifier.fillMaxWidth().padding(20.dp).padding(top = 30.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Coins: $coins (x$multiplier)", color = Color.Yellow, fontSize = 24.sp, style = MaterialTheme.typography.headlineMedium)
                    Text("Level: $difficultyLevel", color = Color.Cyan, fontSize = 16.sp)
                }
                if (!viewModel.isAuthenticated) {
                    Button(
                        onClick = { viewModel.signIn(this@MainActivity, isSilent = false) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Red.copy(alpha = 0.5f)),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text("Offline - Link Account", fontSize = 10.sp)
                    }
                }
            }

            // Health Bar
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("HP: ", color = Color.White, fontSize = 14.sp)
                repeat(maxPlayerHealth) { index ->
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .padding(2.dp)
                            .background(
                                if (index < playerHealth) Color.Red else Color.Gray,
                                shape = CircleShape
                            )
                    )
                }
            }
        }
        
        if (activeUpgrade != 0) {
            val label = if (activeUpgrade == 1) "DRILL" else "SHOOT"
            
            Box(modifier = Modifier.fillMaxSize().padding(bottom = 100.dp, end = 20.dp), contentAlignment = Alignment.BottomEnd) {
                Button(
                    onClick = { },
                    enabled = true,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.2f),
                        disabledContainerColor = Color.Gray.copy(alpha = 0.1f)
                    ),
                    shape = CircleShape,
                    modifier = Modifier
                        .size(80.dp)
                        .onGloballyPositioned { coordinates ->
                            val pos = coordinates.positionInWindow()
                            val size = coordinates.size
                            NativeBridge.setUIZone(pos.x, pos.y, pos.x + size.width, pos.y + size.height)
                        }
                        .pointerInteropFilter { motionEvent ->
                            when (motionEvent.action) {
                                MotionEvent.ACTION_DOWN -> {
                                    NativeBridge.setAbilityActiveNative(true)
                                    true
                                }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    NativeBridge.setAbilityActiveNative(false)
                                    true
                                }
                                else -> true
                            }
                        },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text(
                        if (activeUpgrade == 1 && cooldown > 0) "$cooldown" else label,
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 14.sp
                    )
                }
            }
        }
    }

    @Composable
    fun ShopScreen(coins: Int) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)).padding(bottom = 80.dp)) {
            val ctx = this@MainActivity
            val scope = rememberCoroutineScope()
            val isRewardedAdReady by adManager.isRewardedAdLoaded.collectAsState()

            Column(modifier = Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("SHOP", color = Color.White, fontSize = 32.sp, modifier = Modifier.padding(bottom = 20.dp))

                // Watch Ad for Coins button
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF9C27B0))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "🎬 FREE COINS!",
                            color = Color.White,
                            fontSize = 20.sp,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            "Watch a short video to earn ${com.example.game.ads.AdManager.REWARD_COINS} coins",
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                ctx.showRewardedAd { rewardCoins ->
                                    // Add coins to the player's balance
                                    scope.launch {
                                        viewModel.addCoins(rewardCoins, ctx)
                                    }
                                }
                            },
                            enabled = isRewardedAdReady,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFFD700),
                                disabledContainerColor = Color.Gray
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (isRewardedAdReady) "📺 Watch Ad (+${com.example.game.ads.AdManager.REWARD_COINS} Coins)"
                                else "Loading Ad...",
                                color = if (isRewardedAdReady) Color.Black else Color.White,
                                fontSize = 16.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Items for purchase
                viewModel.itemsList.filter { !it.isOwned.value }.forEach { item ->
                    Button(onClick = { if (coins >= item.price) viewModel.handlePurchase(item, ctx) }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text("${item.name} (${item.price} Coins)")
                    }
                }
                val currentMult = viewModel.multiplier
                val price = currentMult * 50
                Button(onClick = { if (coins >= price) viewModel.handleMultiplierPurchase(ctx) }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4CAF50))) {
                    Text("Increase Multiplier to x${currentMult + 1} ($price Coins)")
                }
            }
        }
    }

    @Composable
    fun BagScreen() {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)).padding(bottom = 80.dp)) {
            val ctx = this@MainActivity
            Column(modifier = Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("MY BAG", color = Color.White, fontSize = 32.sp, modifier = Modifier.padding(bottom = 20.dp))

                // Auth status section
                if (viewModel.isAuthenticated) {
                    Text(
                        "Signed in as: ${viewModel.playerName}",
                        color = Color.Green,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    TextButton(onClick = { viewModel.signOut(ctx) }) {
                        Text("Sign Out", color = Color.Red.copy(alpha = 0.7f))
                    }
                } else {
                    Text("You are playing offline.", color = Color.Yellow, fontSize = 12.sp)
                    Button(onClick = { viewModel.signIn(ctx, isSilent = false) }) { Text("Sign In to Sync") }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Owned items
                val owned = viewModel.itemsList.filter { it.isOwned.value }
                if (owned.isEmpty()) {
                    Text("Your bag is empty", color = Color.Gray)
                }
                owned.forEach { item ->
                    val isActive = if (item.upgradeId != 0) viewModel.activeUpgradeId == item.upgradeId else viewModel.activeSkinId == item.id
                    Button(
                        onClick = { viewModel.toggleItem(item, ctx) }, 
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        colors = if (isActive) ButtonDefaults.buttonColors(containerColor = Color.Red.copy(alpha = 0.6f)) else ButtonDefaults.buttonColors()
                    ) {
                        Text(if (isActive) "Deactivate ${item.name}" else "Activate ${item.name}")
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    private fun hideSystemUi() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN)
    }
}
