package com.example.game

import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

interface GameApi {
    @POST("/auth/login")
    suspend fun login(@Body request: LoginRequest): GameState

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