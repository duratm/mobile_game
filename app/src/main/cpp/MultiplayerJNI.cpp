#include "Multiplayer.h"
#include <jni.h>
#include <android/log.h>

#define LOG_TAG "MultiplayerJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

extern "C" {

// === CONNECTION STATE ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setConnectedNative(
        JNIEnv *env, jobject thiz, jboolean connected) {
    MultiplayerState::getInstance().setConnected(connected);
    LOGI("Multiplayer connected: %s", connected ? "true" : "false");
}

JNIEXPORT jboolean JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_isConnectedNative(
        JNIEnv *env, jobject thiz) {
    return MultiplayerState::getInstance().isConnected();
}

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setInGameNative(
        JNIEnv *env, jobject thiz, jboolean inGame) {
    MultiplayerState::getInstance().setInGame(inGame);
    LOGI("Multiplayer in game: %s", inGame ? "true" : "false");
}

JNIEXPORT jboolean JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_isInGameNative(
        JNIEnv *env, jobject thiz) {
    return MultiplayerState::getInstance().isInGame();
}

// === ROOM INFO ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setRoomIdNative(
        JNIEnv *env, jobject thiz, jstring roomId) {
    const char *roomIdStr = env->GetStringUTFChars(roomId, nullptr);
    MultiplayerState::getInstance().setRoomId(roomIdStr);
    env->ReleaseStringUTFChars(roomId, roomIdStr);
}

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setLocalPlayerIdNative(
        JNIEnv *env, jobject thiz, jint playerId) {
    MultiplayerState::getInstance().setLocalPlayerId(playerId);
}

// === MAP (Server-controlled) ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setMapDataNative(
        JNIEnv *env, jobject thiz, jint width, jint height, jintArray cells) {
    jsize length = env->GetArrayLength(cells);
    jint *cellsPtr = env->GetIntArrayElements(cells, nullptr);

    MultiplayerState::getInstance().setMapData(width, height, cellsPtr);
    LOGI("Map data set: %dx%d (%d cells)", width, height, length);

    env->ReleaseIntArrayElements(cells, cellsPtr, 0);
}

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setMapCellNative(
        JNIEnv *env, jobject thiz, jint x, jint y, jint type) {
    MultiplayerState::getInstance().setMapCell(x, y, type);
}

JNIEXPORT jint JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_getMapCellNative(
        JNIEnv *env, jobject thiz, jint x, jint y) {
    return MultiplayerState::getInstance().getMapCell(x, y);
}

// === LOCAL PLAYER STATE (Server-authoritative) ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setLocalPlayerStateNative(
        JNIEnv *env, jobject thiz,
        jfloat posX, jfloat posY, jfloat rotation,
        jint health, jint maxHealth, jint score, jint coins,
        jboolean isAlive, jfloat abilityCooldown) {
    MultiplayerState::getInstance().setLocalPlayerState(
        posX, posY, rotation,
        health, maxHealth, score, coins,
        isAlive, abilityCooldown
    );
}

// === REMOTE PLAYERS (Server-controlled) ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_updateRemotePlayersNative(
        JNIEnv *env, jobject thiz, jfloatArray data) {
    jsize length = env->GetArrayLength(data);
    jfloat *dataPtr = env->GetFloatArrayElements(data, nullptr);

    MultiplayerState::getInstance().updateRemotePlayers(dataPtr, length);

    env->ReleaseFloatArrayElements(data, dataPtr, 0);
}

JNIEXPORT jint JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_getRemotePlayerCountNative(
        JNIEnv *env, jobject thiz) {
    return MultiplayerState::getInstance().getRemotePlayerCount();
}

// === ENEMIES (Server-controlled) ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_updateEnemiesNative(
        JNIEnv *env, jobject thiz, jfloatArray data) {
    jsize length = env->GetArrayLength(data);
    jfloat *dataPtr = env->GetFloatArrayElements(data, nullptr);

    MultiplayerState::getInstance().updateEnemies(dataPtr, length);
    LOGI("Enemies updated: %d entries", length / 8);

    env->ReleaseFloatArrayElements(data, dataPtr, 0);
}

JNIEXPORT jint JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_getEnemyCountNative(
        JNIEnv *env, jobject thiz) {
    return MultiplayerState::getInstance().getEnemyCount();
}

// === PROJECTILES (Server-controlled) ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_updateProjectilesNative(
        JNIEnv *env, jobject thiz, jfloatArray data) {
    jsize length = env->GetArrayLength(data);
    jfloat *dataPtr = env->GetFloatArrayElements(data, nullptr);

    MultiplayerState::getInstance().updateProjectiles(dataPtr, length);

    env->ReleaseFloatArrayElements(data, dataPtr, 0);
}

JNIEXPORT jint JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_getProjectileCountNative(
        JNIEnv *env, jobject thiz) {
    return MultiplayerState::getInstance().getProjectileCount();
}

// === CLIENT INPUT ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setJoystickInputNative(
        JNIEnv *env, jobject thiz, jfloat inputX, jfloat inputY) {
    MultiplayerState::getInstance().setJoystickInput(inputX, inputY);
}

JNIEXPORT jfloatArray JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_getJoystickInputNative(
        JNIEnv *env, jobject thiz) {
    auto input = MultiplayerState::getInstance().getJoystickInput();

    jfloatArray result = env->NewFloatArray(2);
    if (result == nullptr) return nullptr;

    float data[2] = { input.inputX, input.inputY };
    env->SetFloatArrayRegion(result, 0, 2, data);
    return result;
}

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setAbilityPressedNative(
        JNIEnv *env, jobject thiz, jboolean pressed) {
    MultiplayerState::getInstance().setAbilityPressed(pressed);
}

JNIEXPORT jboolean JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_isAbilityPressedNative(
        JNIEnv *env, jobject thiz) {
    return MultiplayerState::getInstance().isAbilityPressed();
}

// === GAME STATE ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setGameStartTimeNative(
        JNIEnv *env, jobject thiz, jlong time) {
    MultiplayerState::getInstance().setGameStartTime(time);
}

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setTimeLimitNative(
        JNIEnv *env, jobject thiz, jint seconds) {
    MultiplayerState::getInstance().setTimeLimit(seconds);
}

JNIEXPORT jint JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_getRemainingTimeNative(
        JNIEnv *env, jobject thiz) {
    return MultiplayerState::getInstance().getRemainingTime();
}

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setGameTimeNative(
        JNIEnv *env, jobject thiz, jfloat gameTime, jfloat timeRemaining) {
    MultiplayerState::getInstance().setGameTime(gameTime, timeRemaining);
}

// === EVENTS ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_addEventNative(
        JNIEnv *env, jobject thiz, jint type, jint playerId, jint targetId, jint data) {
    MultiplayerState::getInstance().addEvent(type, playerId, targetId, data);
}

JNIEXPORT jintArray JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_consumeEventsNative(
        JNIEnv *env, jobject thiz) {
    auto events = MultiplayerState::getInstance().consumeEvents();

    const int INTS_PER_EVENT = 4;
    int totalInts = events.size() * INTS_PER_EVENT;

    jintArray result = env->NewIntArray(totalInts);
    if (result == nullptr) return nullptr;

    std::vector<int> data;
    data.reserve(totalInts);

    for (const auto& event : events) {
        data.push_back(static_cast<int>(event.type));
        data.push_back(event.playerId);
        data.push_back(event.targetId);
        data.push_back(event.data);
    }

    env->SetIntArrayRegion(result, 0, totalInts, data.data());
    return result;
}

// === RESET ===

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_resetNative(
        JNIEnv *env, jobject thiz) {
    MultiplayerState::getInstance().reset();
    LOGI("Multiplayer state reset");
}

} // extern "C"

