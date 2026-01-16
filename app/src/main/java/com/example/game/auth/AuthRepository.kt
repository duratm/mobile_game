package com.example.game.auth

import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.authDataStore by preferencesDataStore(name = "app_auth_prefs")

/**
 * Unified Authentication Repository for the entire application.
 * Handles Google Sign-In, guest login, token persistence, and auth state management.
 * Used by both single-player (GameViewModel) and multiplayer (MultiplayerViewModel).
 */
class AuthRepository(private val context: Context) {

    companion object {
        private const val TAG = "AuthRepository"
        const val GOOGLE_CLIENT_ID = "56053128066-dkv7fifj55fsjp0nkja035kn2e1an71l.apps.googleusercontent.com"
        private const val TOKEN_EXPIRY_BUFFER_MS = 60_000L // Refresh 1 minute before expiry

        private val TOKEN_KEY = stringPreferencesKey("auth_token")
        private val GOOGLE_ID_TOKEN_KEY = stringPreferencesKey("google_id_token")
        private val PLAYER_ID_KEY = stringPreferencesKey("player_id")
        private val PLAYER_NAME_KEY = stringPreferencesKey("player_name")
        private val TOKEN_EXPIRY_KEY = longPreferencesKey("token_expiry")
        private val AUTH_TYPE_KEY = stringPreferencesKey("auth_type")
    }

    /**
     * Observable auth state flow - observe this in ViewModels
     */
    val authState: Flow<AuthState> = context.authDataStore.data.map { prefs ->
        val token = prefs[TOKEN_KEY]
        val googleIdToken = prefs[GOOGLE_ID_TOKEN_KEY]
        val playerId = prefs[PLAYER_ID_KEY]
        val playerName = prefs[PLAYER_NAME_KEY]
        val expiry = prefs[TOKEN_EXPIRY_KEY] ?: 0L
        val authType = prefs[AUTH_TYPE_KEY]?.let { AuthType.valueOf(it) } ?: AuthType.NONE

        when {
            token != null && playerId != null && playerName != null -> {
                if (System.currentTimeMillis() < expiry - TOKEN_EXPIRY_BUFFER_MS) {
                    AuthState.Authenticated(
                        token = token,
                        googleIdToken = googleIdToken,
                        playerId = playerId,
                        playerName = playerName,
                        tokenExpiry = expiry,
                        authType = authType
                    )
                } else {
                    AuthState.TokenExpired(playerId, playerName, authType)
                }
            }
            else -> AuthState.Unauthenticated
        }
    }

    /**
     * Get current auth state synchronously
     */
    suspend fun getCurrentAuthState(): AuthState {
        return authState.first()
    }

    /**
     * Check if user is authenticated (valid, non-expired token)
     */
    suspend fun isAuthenticated(): Boolean {
        return getCurrentAuthState() is AuthState.Authenticated
    }

    /**
     * Get valid server token for API calls, returning null if not authenticated
     */
    suspend fun getValidToken(): String? {
        return when (val state = getCurrentAuthState()) {
            is AuthState.Authenticated -> state.token
            else -> null
        }
    }

    /**
     * Get Google ID token for legacy API that expects it
     */
    suspend fun getGoogleIdToken(): String? {
        return when (val state = getCurrentAuthState()) {
            is AuthState.Authenticated -> state.googleIdToken
            else -> null
        }
    }

    /**
     * Interactive Google Sign-In
     */
    suspend fun signInWithGoogle(): Result<GoogleIdTokenCredential> {
        return try {
            val credentialManager = CredentialManager.create(context)
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(GOOGLE_CLIENT_ID)
                .setAutoSelectEnabled(false)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val result = credentialManager.getCredential(request = request, context = context)
            val credential = result.credential

            when (credential) {
                is GoogleIdTokenCredential -> {
                    Log.d(TAG, "Google sign-in successful (direct)")
                    Result.success(credential)
                }

                is CustomCredential -> {
                    if (credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                        val googleIdTokenCredential =
                            GoogleIdTokenCredential.createFrom(credential.data)

                        Log.d(TAG, "Google sign-in successful (from CustomCredential)")
                        Result.success(googleIdTokenCredential)
                    } else {
                        Result.failure(IllegalArgumentException("Unexpected credential type"))
                    }
                }

                else -> {
                    Result.failure(AuthException("Invalid credential type"))
                }
            }
        } catch (e: GetCredentialException) {
            Log.e(TAG, "Google sign in failed", e)
            Result.failure(AuthException("Google sign in failed: ${e.message}"))
        } catch (e: Exception) {
            Log.e(TAG, "Sign in error", e)
            Result.failure(e)
        }
    }

    /**
     * Silent Google Sign-In (for returning users)
     */
    suspend fun silentSignIn(): Result<GoogleIdTokenCredential> {
        return try {
            val credentialManager = CredentialManager.create(context)
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(true)
                .setServerClientId(GOOGLE_CLIENT_ID)
                .setAutoSelectEnabled(true)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val result = credentialManager.getCredential(request = request, context = context)
            val credential = result.credential

            if (credential is GoogleIdTokenCredential) {
                Log.d(TAG, "Silent sign in successful")
                Result.success(credential)
            } else {
                Result.failure(AuthException("Invalid credential type"))
            }
        } catch (e: GetCredentialException) {
            Log.d(TAG, "Silent sign in not available")
            Result.failure(AuthException("Silent sign in failed"))
        } catch (e: Exception) {
            Log.e(TAG, "Silent sign in error", e)
            Result.failure(e)
        }
    }

    /**
     * Save successful authentication data
     */
    suspend fun saveAuthData(
        serverToken: String,
        googleIdToken: String?,
        playerId: String,
        playerName: String,
        expiresInSeconds: Long,
        authType: AuthType
    ) {
        context.authDataStore.edit { prefs ->
            prefs[TOKEN_KEY] = serverToken
            if (googleIdToken != null) {
                prefs[GOOGLE_ID_TOKEN_KEY] = googleIdToken
            }
            prefs[PLAYER_ID_KEY] = playerId
            prefs[PLAYER_NAME_KEY] = playerName
            prefs[TOKEN_EXPIRY_KEY] = System.currentTimeMillis() + (expiresInSeconds * 1000)
            prefs[AUTH_TYPE_KEY] = authType.name
        }
        Log.d(TAG, "Auth data saved for $playerName")
    }

    /**
     * Update only the server token (after refresh)
     */
    suspend fun updateToken(newToken: String, expiresInSeconds: Long) {
        context.authDataStore.edit { prefs ->
            prefs[TOKEN_KEY] = newToken
            prefs[TOKEN_EXPIRY_KEY] = System.currentTimeMillis() + (expiresInSeconds * 1000)
        }
    }

    /**
     * Sign out and clear all auth data
     */
    suspend fun signOut() {
        try {
            context.authDataStore.edit { prefs ->
                prefs.clear()
            }
            Log.d(TAG, "Signed out")
        } catch (e: Exception) {
            Log.e(TAG, "Sign out error", e)
        }
    }
}

/**
 * Authentication type
 */
enum class AuthType {
    NONE,
    GOOGLE,
    GUEST
}

/**
 * Represents the current authentication state
 */
sealed class AuthState {
    object Unauthenticated : AuthState()

    data class Authenticated(
        val token: String,
        val googleIdToken: String?,
        val playerId: String,
        val playerName: String,
        val tokenExpiry: Long,
        val authType: AuthType
    ) : AuthState()

    data class TokenExpired(
        val playerId: String,
        val playerName: String,
        val authType: AuthType
    ) : AuthState()
}

/**
 * Custom exception for authentication errors
 */
class AuthException(message: String) : Exception(message)

