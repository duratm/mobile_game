package com.example.game

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.serialization.Serializable

val Context.dataStore by preferencesDataStore(name = "settings")

object DataStoreKeys {
    val COINS_KEY = intPreferencesKey("coins")
    val MULTIPLIER_KEY = intPreferencesKey("multiplier")
    val OWNED_ITEMS_KEY = stringSetPreferencesKey("owned_items")
    val IS_LOGGED_IN_KEY = booleanPreferencesKey("is_logged_in")
    val HAS_ENTERED_GAME_KEY = booleanPreferencesKey("has_entered_game")
    val ACTIVE_UPGRADE_ID_KEY = intPreferencesKey("active_upgrade_id")
    val ACTIVE_SKIN_ID_KEY = intPreferencesKey("active_skin_id")
    val LAST_SYNC_TIMESTAMP_KEY = longPreferencesKey("last_sync_timestamp")
}

@Serializable
data class LoginRequest(val id_token: String)

@Serializable
data class GameState(
    val coins: Int,
    val multiplier: Int,
    val owned_items: List<Int>,
    val active_skin_id: Int,
    val active_upgrade_id: Int,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
data class PurchaseRequest(val item_id: Int, val price: Int)

@Serializable
data class GenericResponse(val status: String)

data class GameItem(
    val id: Int,
    val name: String,
    val r: Float,
    val g: Float,
    val b: Float,
    val price: Int,
    val upgradeId: Int = 0,
    val isOwned: MutableState<Boolean> = mutableStateOf(false)
)
