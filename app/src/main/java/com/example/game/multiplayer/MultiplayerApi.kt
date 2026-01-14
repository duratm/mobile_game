package com.example.game.multiplayer

import retrofit2.http.*

/**
 * REST API interface for multiplayer functionality
 * Used for room management, matchmaking, and authentication
 */
interface MultiplayerApi {

    // --- Authentication ---

    @POST("/auth/google")
    suspend fun loginWithGoogle(@Body request: GoogleAuthRequest): AuthResponse

    @POST("/auth/guest")
    suspend fun guestLogin(@Body request: GuestLoginRequest): AuthResponse

    @POST("/auth/refresh")
    suspend fun refreshToken(@Header("Authorization") token: String): AuthResponse

    // --- Room Management ---

    @POST("/multiplayer/rooms")
    suspend fun createRoom(
        @Header("Authorization") token: String,
        @Body request: CreateRoomRequest
    ): GameRoom

    @GET("/multiplayer/rooms")
    suspend fun listRooms(
        @Header("Authorization") token: String,
        @Query("page") page: Int = 0,
        @Query("pageSize") pageSize: Int = 20,
        @Query("gameMode") gameMode: GameMode? = null,
        @Query("status") status: RoomStatus? = null
    ): RoomListResponse

    @GET("/multiplayer/rooms/{roomId}")
    suspend fun getRoom(
        @Header("Authorization") token: String,
        @Path("roomId") roomId: String
    ): GameRoom

    @POST("/multiplayer/rooms/{roomId}/join")
    suspend fun joinRoom(
        @Header("Authorization") token: String,
        @Path("roomId") roomId: String,
        @Body request: JoinRoomRequest
    ): GameRoom

    @POST("/multiplayer/rooms/{roomId}/leave")
    suspend fun leaveRoom(
        @Header("Authorization") token: String,
        @Path("roomId") roomId: String
    ): Unit

    @POST("/multiplayer/rooms/{roomId}/ready")
    suspend fun setReady(
        @Header("Authorization") token: String,
        @Path("roomId") roomId: String,
        @Query("ready") ready: Boolean
    ): GameRoom

    @POST("/multiplayer/rooms/{roomId}/start")
    suspend fun startGame(
        @Header("Authorization") token: String,
        @Path("roomId") roomId: String
    ): GameRoom

    @DELETE("/multiplayer/rooms/{roomId}")
    suspend fun deleteRoom(
        @Header("Authorization") token: String,
        @Path("roomId") roomId: String
    ): Unit

    // --- Matchmaking ---

    @POST("/multiplayer/matchmaking/queue")
    suspend fun joinMatchmaking(
        @Header("Authorization") token: String,
        @Body request: MatchmakingRequest
    ): MatchmakingResponse

    @DELETE("/multiplayer/matchmaking/queue")
    suspend fun leaveMatchmaking(
        @Header("Authorization") token: String
    ): Unit

    @GET("/multiplayer/matchmaking/status")
    suspend fun getMatchmakingStatus(
        @Header("Authorization") token: String
    ): MatchmakingResponse

    // --- Player Stats ---

    @GET("/multiplayer/stats")
    suspend fun getPlayerStats(
        @Header("Authorization") token: String
    ): PlayerMultiplayerStats

    @GET("/multiplayer/leaderboard")
    suspend fun getLeaderboard(
        @Header("Authorization") token: String,
        @Query("gameMode") gameMode: GameMode? = null,
        @Query("limit") limit: Int = 100
    ): List<LeaderboardEntry>
}


