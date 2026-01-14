package com.example.game

import kotlinx.serialization.Serializable
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

interface GameApi {
    // --- Authentication ---

    @POST("/auth/google")
    suspend fun loginWithGoogle(@Body request: GoogleAuthRequest): AuthResponse

    @POST("/auth/guest")
    suspend fun guestLogin(@Body request: GuestLoginRequest): AuthResponse

    @POST("/auth/refresh")
    suspend fun refreshToken(@Header("Authorization") token: String): AuthResponse

    // --- Legacy login (kept for backward compatibility) ---
    @POST("/auth/login")
    suspend fun login(@Body request: LoginRequest): GameState

    // --- Game State ---

    @POST("/game/sync")
    suspend fun syncState(
        @Header("Authorization") token: String,
        @Body state: GameState
    ): GameState

    @POST("/game/purchase")
    suspend fun purchaseItem(
        @Header("Authorization") token: String,
        @Body request: PurchaseRequest
    ): GameState
}

@Serializable
data class GoogleAuthRequest(val googleIdToken: String)

@Serializable
data class GuestLoginRequest(val displayName: String)

@Serializable
data class AuthResponse(
    val token: String,
    val playerId: String,
    val playerName: String,
    val expiresIn: Long = 3600
)

