package com.example.game

import android.content.Context
import android.util.Log
import androidx.compose.runtime.*
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialException
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GameViewModel(
    private val api: GameApi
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

    var activeUpgradeId by mutableIntStateOf(0)
    var activeSkinId by mutableIntStateOf(0)
    
    private var authToken: String? = null
    private var tokenExpirationTime: Long = 0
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
            // 1. First, load from phone storage into memory
            loadPersistedData(context)
            
            // 2. Start polling and sync tasks
            // They handle engine readiness internally and will push state as soon as it's ready
            startEnginePolling()
            startPeriodicSync(context)

            if (isAuthenticated) {
                signIn(context, isSilent = true)
            }
            
            isInitializing = false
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
                                owned_items = itemsList.filter { it.isOwned.value }.map { it.id },
                                active_skin_id = activeSkinId,
                                active_upgrade_id = activeUpgradeId
                            )
                            val remoteState = api.syncState("Bearer $authToken", currentState)
                            
                            withContext(Dispatchers.Main) {
                                if (remoteState.coins > currentCoins) {
                                    NativeBridge.setCoinsNative(remoteState.coins)
                                }
                                if (remoteState.multiplier > currentMultiplier) {
                                    NativeBridge.setMultiplierNative(remoteState.multiplier)
                                }
                                remoteState.owned_items.forEach { id ->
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
                    } catch (e: Exception) {}
                }
                
                wasReady = isReady
                delay(100)
            }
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
                    if (isAuthenticated) {
                        val token = getValidAuthToken(context)
                        if (token != null) {
                            try {
                                val remoteState = api.purchaseItem("Bearer $token", PurchaseRequest(99, price))
                                NativeBridge.setCoinsNative(remoteState.coins)
                                NativeBridge.setMultiplierNative(remoteState.multiplier)
                            } catch (e: Exception) {
                                NativeBridge.spendCoinsNative(price)
                                NativeBridge.incrementMultiplierNative()
                            }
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

    fun signIn(context: Context, isSilent: Boolean = false) {
        val credentialManager = CredentialManager.create(context)
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(isSilent)
            .setServerClientId("56053128066-dkv7fifj55fsjp0nkja035kn2e1an71l.apps.googleusercontent.com")
            .setAutoSelectEnabled(isSilent)
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(googleIdOption).build()
        viewModelScope.launch {
            try {
                isConnecting = !isSilent
                val result = credentialManager.getCredential(request = request, context = context)
                handleSignInResult(result, context)
            } catch (e: GetCredentialException) {
                if (isSilent) isGameStarted = true
            } finally {
                isConnecting = false
            }
        }
    }

    fun handleSignInResult(result: GetCredentialResponse, context: Context) {
        val credential = result.credential
        if (credential is GoogleIdTokenCredential) {
            loginToServer(credential.idToken, context)
        }
    }

    private suspend fun getValidAuthToken(context: Context): String? {
        if (isAuthenticated && authToken != null && System.currentTimeMillis() < tokenExpirationTime) {
            return authToken
        }
        return try {
            val credentialManager = CredentialManager.create(context)
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setServerClientId("56053128066-dkv7fifj55fsjp0nkja035kn2e1an71l.apps.googleusercontent.com")
                .setAutoSelectEnabled(true)
                .build()
            val request = GetCredentialRequest.Builder().addCredentialOption(googleIdOption).build()
            val result = credentialManager.getCredential(request = request, context = context)
            val credential = result.credential
            if (credential is GoogleIdTokenCredential) {
                authToken = credential.idToken
                tokenExpirationTime = System.currentTimeMillis() + 3000 * 1000
                credential.idToken
            } else null
        } catch (e: Exception) {
            null
        }
    }

    private fun loginToServer(idToken: String, context: Context) {
        isConnecting = true
        viewModelScope.launch {
            try {
                val profileState = api.login(LoginRequest(idToken))
                authToken = idToken
                tokenExpirationTime = System.currentTimeMillis() + 3000 * 1000
                isAuthenticated = true
                
                withContext(Dispatchers.Main) {
                    coins = profileState.coins
                    multiplier = profileState.multiplier
                    activeSkinId = profileState.active_skin_id
                    activeUpgradeId = profileState.active_upgrade_id
                    profileState.owned_items.forEach { id ->
                        itemsList.find { it.id == id }?.isOwned?.value = true
                    }
                    syncToEngine()
                }
                
                isGameStarted = true
                persistState(context, profileState.coins, profileState.multiplier)
            } catch (e: Exception) {
                Log.e("GameAuth", "Server login failed, staying in offline mode")
                isGameStarted = true 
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
