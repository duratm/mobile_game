package com.example.game

import android.content.Context
import android.util.Log
import androidx.compose.runtime.*
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.game.auth.AuthRepository
import com.example.game.auth.AuthState
import com.example.game.auth.AuthType
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GameViewModel(
    private val api: GameApi,
    private val authRepository: AuthRepository
) : ViewModel() {

    // --- State ---
    var coins by mutableIntStateOf(0)
    var multiplier by mutableIntStateOf(1)
    var drillCooldown by mutableIntStateOf(0)
    var hasDrill by mutableStateOf(false)
    
    var isInitializing by mutableStateOf(true)
    var isGameStarted by mutableStateOf(false)
    var isAuthenticated by mutableStateOf(false)
    var isConnecting by mutableStateOf(false)
    var playerName by mutableStateOf("")

    var activeUpgradeId by mutableIntStateOf(0)
    var activeSkinId by mutableIntStateOf(0)
    
    // Solo game state
    var isSoloGameActive by mutableStateOf(false)
    var isPlayerAlive by mutableStateOf(true)
    var difficultyLevel by mutableIntStateOf(0)
    var playerHealth by mutableIntStateOf(3)
    var maxPlayerHealth by mutableIntStateOf(3)

    private var authToken: String? = null
    private var syncJob: Job? = null

    val itemsList = listOf(
        GameItem(1, "Green Skin", 0f, 1f, 0f, 10),
        GameItem(2, "Blue Skin", 0f, 0f, 1f, 20),
        GameItem(3, "Pink Skin", 1f, 0f, 1f, 50),
        GameItem(4, "Drill Upgrade", 0.5f, 0.5f, 0.5f, 30, upgradeId = 1),
        GameItem(5, "Gun Upgrade", 1f, 1f, 0f, 100, upgradeId = 2)
    )

    // --- Initialization ---

    fun initialize(context: Context) {
        viewModelScope.launch {
            // 1. Start observing auth state
            observeAuthState(context)

            // 2. Load from phone storage into memory
            loadPersistedData(context)
            
            // 3. Start polling and sync tasks
            startEnginePolling()
            startPeriodicSync(context)

            // 4. Try silent sign-in if previously authenticated
            if (isAuthenticated) {
                attemptSilentSignIn(context)
            }
            
            isInitializing = false
        }
    }

    /**
     * Observe auth state changes from shared AuthRepository
     */
    private fun observeAuthState(context: Context) {
        viewModelScope.launch {
            authRepository.authState.collect { state ->
                when (state) {
                    is AuthState.Authenticated -> {
                        authToken = state.token
                        playerName = state.playerName
                        isAuthenticated = true
                        Log.d("GameVM", "Authenticated as ${state.playerName}")
                    }
                    is AuthState.TokenExpired -> {
                        isAuthenticated = false
                        attemptSilentSignIn(context)
                    }
                    AuthState.Unauthenticated -> {
                        authToken = null
                        playerName = ""
                        isAuthenticated = false
                    }
                }
            }
        }
    }

    /**
     * Attempt silent sign-in to refresh authentication
     */
    private suspend fun attemptSilentSignIn(context: Context) {
        val result = authRepository.silentSignIn()
        result.onSuccess { credential ->
            loginToServer(credential.idToken, context)
        }
    }

    /**
     * Pushes the current ViewModel state (coins, multiplier, skins) to the C++ Engine.
     */
    private fun syncToEngine() {
        if (!NativeBridge.isEngineReady()) return
        
        try {
            Log.d("GameVM", "Syncing state to Engine: $coins coins, x$multiplier")
            NativeBridge.setCoinsNative(coins)
            NativeBridge.setMultiplierNative(multiplier)
            
            if (activeUpgradeId != 0) {
                NativeBridge.setUpgradeNative(activeUpgradeId)
                hasDrill = (activeUpgradeId == 1 || activeUpgradeId == 2)
            }
            
            if (activeSkinId != 0) {
                val activeSkin = itemsList.find { it.id == activeSkinId }
                activeSkin?.let { 
                    NativeBridge.setPlayerColorNative(it.r, it.g, it.b, 1.0f)
                }
            } else {
                NativeBridge.setPlayerColorNative(1.0f, 0.0f, 0.0f, 1.0f)
            }
        } catch (e: UnsatisfiedLinkError) {
            Log.e("GameVM", "Native methods not ready")
        }
    }

    private suspend fun loadPersistedData(context: Context) {
        try {
            val prefs: Preferences = context.dataStore.data.first()
            isGameStarted = prefs[DataStoreKeys.HAS_ENTERED_GAME_KEY] ?: false
            isAuthenticated = prefs[DataStoreKeys.IS_LOGGED_IN_KEY] ?: false
            coins = prefs[DataStoreKeys.COINS_KEY] ?: 0
            multiplier = prefs[DataStoreKeys.MULTIPLIER_KEY] ?: 1
            activeUpgradeId = prefs[DataStoreKeys.ACTIVE_UPGRADE_ID_KEY] ?: 0
            activeSkinId = prefs[DataStoreKeys.ACTIVE_SKIN_ID_KEY] ?: 0
            
            val ownedSet = prefs[DataStoreKeys.OWNED_ITEMS_KEY] ?: emptySet()
            ownedSet.forEach { idStr ->
                itemsList.find { it.id == idStr.toInt() }?.isOwned?.value = true
            }
            Log.d("GameVM", "Loaded from DataStore: $coins coins, x$multiplier")
        } catch (e: Exception) {
            Log.e("GameVM", "Persistence load failed")
        }
    }

    // --- Actions ---

    fun toggleItem(item: GameItem, context: Context) {
        viewModelScope.launch {
            if (item.upgradeId != 0) {
                if (activeUpgradeId == item.upgradeId) {
                    activeUpgradeId = 0
                    hasDrill = false
                    NativeBridge.setUpgradeNative(0)
                } else {
                    activeUpgradeId = item.upgradeId
                    hasDrill = true
                    NativeBridge.setUpgradeNative(item.upgradeId)
                }
            } else {
                if (activeSkinId == item.id) {
                    activeSkinId = 0
                    NativeBridge.setPlayerColorNative(1.0f, 0.0f, 0.0f, 1.0f)
                } else {
                    activeSkinId = item.id
                    NativeBridge.setPlayerColorNative(item.r, item.g, item.b, 1.0f)
                }
            }
            if (NativeBridge.isEngineReady()) {
                persistState(context, NativeBridge.getCoinsNative(), NativeBridge.getMultiplierNative())
            }
        }
    }

    private fun startPeriodicSync(context: Context) {
        syncJob?.cancel()
        syncJob = viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                delay(15000)
                if (NativeBridge.isEngineReady()) {
                    val currentCoins = NativeBridge.getCoinsNative()
                    val currentMultiplier = NativeBridge.getMultiplierNative()
                    persistState(context, currentCoins, currentMultiplier)
                    
                    if (isAuthenticated && authToken != null) {
                        try {
                            val currentState = GameState(
                                coins = currentCoins,
                                multiplier = currentMultiplier,
                                ownedItems = itemsList.filter { it.isOwned.value }.map { it.id },
                                activeSkinId = activeSkinId,
                                activeUpgradeId = activeUpgradeId
                            )
                            val remoteState = api.syncState("Bearer $authToken", currentState)
                            
                            withContext(Dispatchers.Main) {
                                if (remoteState.coins > currentCoins) {
                                    NativeBridge.setCoinsNative(remoteState.coins)
                                }
                                if (remoteState.multiplier > currentMultiplier) {
                                    NativeBridge.setMultiplierNative(remoteState.multiplier)
                                }
                                remoteState.ownedItems.forEach { id ->
                                    itemsList.find { it.id == id }?.isOwned?.value = true
                                }
                            }
                        } catch (e: Exception) {}
                    }
                }
            }
        }
    }

    private suspend fun persistState(context: Context, coinsValue: Int, multValue: Int) {
        try {
            context.dataStore.edit { prefs: MutablePreferences ->
                prefs[DataStoreKeys.COINS_KEY] = coinsValue
                prefs[DataStoreKeys.MULTIPLIER_KEY] = multValue
                val ownedIds = itemsList.filter { it.isOwned.value }.map { it.id.toString() }.toSet()
                prefs[DataStoreKeys.OWNED_ITEMS_KEY] = ownedIds
                prefs[DataStoreKeys.IS_LOGGED_IN_KEY] = isAuthenticated
                prefs[DataStoreKeys.HAS_ENTERED_GAME_KEY] = isGameStarted
                prefs[DataStoreKeys.ACTIVE_UPGRADE_ID_KEY] = activeUpgradeId
                prefs[DataStoreKeys.ACTIVE_SKIN_ID_KEY] = activeSkinId
            }
        } catch (e: Exception) {}
    }

    private fun startEnginePolling() {
        viewModelScope.launch {
            var wasReady = false
            while (true) {
                val isReady = NativeBridge.isEngineReady()
                
                // If the engine JUST became ready (recreated or first time), push VM state to it
                if (isReady && !wasReady) {
                    syncToEngine()
                }
                
                if (isReady) {
                    try {
                        coins = NativeBridge.getCoinsNative()
                        multiplier = NativeBridge.getMultiplierNative()
                        drillCooldown = NativeBridge.getDrillCooldownNative()

                        // Poll solo game state
                        isSoloGameActive = NativeBridge.isGameStartedNative()
                        isPlayerAlive = NativeBridge.isPlayerAliveNative()
                        difficultyLevel = NativeBridge.getDifficultyLevelNative()
                        playerHealth = NativeBridge.getPlayerHealthNative()
                        maxPlayerHealth = NativeBridge.getMaxPlayerHealthNative()
                    } catch (e: Exception) {}
                }
                
                wasReady = isReady
                delay(100)
            }
        }
    }

    /**
     * Start a new solo game
     */
    fun startSoloGame() {
        if (NativeBridge.isEngineReady()) {
            NativeBridge.startGameNative()
        }
    }

    /**
     * Reset the solo game (after death)
     */
    fun resetSoloGame() {
        if (NativeBridge.isEngineReady()) {
            NativeBridge.resetGameNative()
        }
    }

    fun handlePurchase(item: GameItem, context: Context) {
        viewModelScope.launch {
            if (NativeBridge.isEngineReady()) {
                val currentCoins = NativeBridge.getCoinsNative()
                if (currentCoins >= item.price) {
                    if (isAuthenticated && authToken != null) {
                        try {
                            val remoteState = api.purchaseItem("Bearer $authToken", PurchaseRequest(item.id, item.price))
                            NativeBridge.setCoinsNative(remoteState.coins)
                        } catch (e: Exception) {
                            NativeBridge.spendCoinsNative(item.price)
                        }
                    } else {
                        NativeBridge.spendCoinsNative(item.price)
                    }
                    item.isOwned.value = true
                    persistState(context, NativeBridge.getCoinsNative(), NativeBridge.getMultiplierNative())
                }
            }
        }
    }

    fun handleMultiplierPurchase(context: Context) {
        viewModelScope.launch {
            if (NativeBridge.isEngineReady()) {
                val currentMult = NativeBridge.getMultiplierNative()
                val price = currentMult * 50
                if (NativeBridge.getCoinsNative() >= price) {
                    if (isAuthenticated && authToken != null) {
                        try {
                            val remoteState = api.purchaseItem("Bearer $authToken", PurchaseRequest(99, price))
                            NativeBridge.setCoinsNative(remoteState.coins)
                            NativeBridge.setMultiplierNative(remoteState.multiplier)
                        } catch (e: Exception) {
                            NativeBridge.spendCoinsNative(price)
                            NativeBridge.incrementMultiplierNative()
                        }
                    } else {
                        NativeBridge.spendCoinsNative(price)
                        NativeBridge.incrementMultiplierNative()
                    }
                    persistState(context, NativeBridge.getCoinsNative(), NativeBridge.getMultiplierNative())
                }
            }
        }
    }

    /**
     * Add coins to the player's balance (used for ad rewards)
     */
    fun addCoins(amount: Int, context: Context) {
        viewModelScope.launch {
            if (NativeBridge.isEngineReady()) {
                val currentCoins = NativeBridge.getCoinsNative()
                val newCoins = currentCoins + amount

                // Update locally
                NativeBridge.setCoinsNative(newCoins)
                coins = newCoins

                // Sync with server if authenticated
                if (isAuthenticated && authToken != null) {
                    try {
                        api.syncState(
                            "Bearer $authToken",
                            GameState(
                                coins = newCoins,
                                multiplier = NativeBridge.getMultiplierNative(),
                                ownedItems = itemsList.filter { it.isOwned.value }.map { it.id },
                                activeSkinId = activeSkinId,
                                activeUpgradeId = activeUpgradeId
                            )
                        )
                    } catch (e: Exception) {
                        Log.e("GameVM", "Failed to sync ad reward coins", e)
                    }
                }

                // Persist locally
                persistState(context, newCoins, NativeBridge.getMultiplierNative())

                Log.d("GameVM", "Added $amount coins from ad reward. New balance: $newCoins")
            }
        }
    }

    /**
     * Sign in with Google (interactive)
     */
    fun signIn(context: Context, isSilent: Boolean = false) {
        viewModelScope.launch {
            try {
                isConnecting = !isSilent

                val result = if (isSilent) {
                    authRepository.silentSignIn()
                } else {
                    authRepository.signInWithGoogle()
                }

                result.onSuccess { credential: GoogleIdTokenCredential ->
                    loginToServer(credential.idToken, context)
                }.onFailure { error: Throwable ->
                    if (isSilent) {
                        isGameStarted = true
                    }
                    Log.e("GameVM", "Sign in failed: ${error.message}")
                }
            } catch (e: Exception) {
                if (isSilent) isGameStarted = true
                Log.e("GameVM", "Sign in error", e)
            } finally {
                isConnecting = false
            }
        }
    }

    /**
     * Sign in as guest
     */
    fun signInAsGuest(displayName: String, context: Context) {
        viewModelScope.launch {
            try {
                isConnecting = true

                val response = api.guestLogin(GuestLoginRequest(displayName))

                // Save auth data
                authRepository.saveAuthData(
                    serverToken = response.token,
                    googleIdToken = null,
                    playerId = response.playerId,
                    playerName = response.playerName,
                    expiresInSeconds = response.expiresIn,
                    authType = AuthType.GUEST
                )

                isGameStarted = true
                persistData(context)
            } catch (e: Exception) {
                Log.e("GameVM", "Guest login failed", e)
                // Continue offline
                isGameStarted = true
            } finally {
                isConnecting = false
            }
        }
    }

    /**
     * Sign out
     */
    fun signOut(context: Context) {
        viewModelScope.launch {
            authRepository.signOut()
            isAuthenticated = false
            authToken = null
            playerName = ""
            persistData(context)
        }
    }

    private fun loginToServer(idToken: String, context: Context) {
        isConnecting = true
        viewModelScope.launch {
            try {
                // Use the new unified auth endpoint
                val authResponse = api.loginWithGoogle(GoogleAuthRequest(googleIdToken = idToken))

                // Save to shared AuthRepository
                authRepository.saveAuthData(
                    serverToken = authResponse.token,
                    googleIdToken = idToken,
                    playerId = authResponse.playerId,
                    playerName = authResponse.playerName,
                    expiresInSeconds = authResponse.expiresIn,
                    authType = AuthType.GOOGLE
                )

                // Try to get game state from server
                try {
                    val profileState = api.syncState(
                        "Bearer ${authResponse.token}",
                        GameState(
                            coins = coins,
                            multiplier = multiplier,
                            ownedItems = itemsList.filter { it.isOwned.value }.map { it.id },
                            activeSkinId = activeSkinId,
                            activeUpgradeId = activeUpgradeId,
                        )
                    )

                    withContext(Dispatchers.Main) {
                        coins = profileState.coins
                        multiplier = profileState.multiplier
                        activeSkinId = profileState.activeSkinId
                        activeUpgradeId = profileState.activeUpgradeId
                        profileState.ownedItems.forEach { id ->
                            itemsList.find { it.id == id }?.isOwned?.value = true
                        }
                        syncToEngine()
                    }
                } catch (e: Exception) {
                    Log.w("GameVM", "Could not sync state from server, using local state")
                }

                isGameStarted = true
                persistState(context, coins, multiplier)
            } catch (e: Exception) {
                Log.e("GameAuth", "Server login failed: ${e.message}")
                // Fallback: try legacy login
                try {
                    val profileState = api.login(LoginRequest(idToken))

                    // Save with the id token as the server token (legacy behavior)
                    authRepository.saveAuthData(
                        serverToken = idToken,
                        googleIdToken = idToken,
                        playerId = "legacy",
                        playerName = "Player",
                        expiresInSeconds = 3600,
                        authType = AuthType.GOOGLE
                    )

                    withContext(Dispatchers.Main) {
                        coins = profileState.coins
                        multiplier = profileState.multiplier
                        activeSkinId = profileState.activeSkinId
                        activeUpgradeId = profileState.activeUpgradeId
                        profileState.ownedItems.forEach { id ->
                            itemsList.find { it.id == id }?.isOwned?.value = true
                        }
                        syncToEngine()
                    }

                    isGameStarted = true
                    persistState(context, profileState.coins, profileState.multiplier)
                } catch (legacyError: Exception) {
                    Log.e("GameAuth", "Legacy login also failed, staying offline")
                    isGameStarted = true
                }
            } finally {
                isConnecting = false
            }
        }
    }

    fun persistData(context: Context) {
        viewModelScope.launch {
            if (NativeBridge.isEngineReady()) {
                persistState(context, NativeBridge.getCoinsNative(), NativeBridge.getMultiplierNative())
            }
        }
    }
}
