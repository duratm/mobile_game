#include "Multiplayer.h"
#include <jni.h>
#include <android/log.h>

#define LOG_TAG "MultiplayerJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

extern "C" {

// --- Connection State ---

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

// --- Room Info ---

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

// --- Remote Players ---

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

JNIEXPORT jfloatArray JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_getRemotePlayersDataNative(
        JNIEnv *env, jobject thiz) {
    auto players = MultiplayerState::getInstance().getRemotePlayers();

    // Format: [id, x, y, rotation, health, isAlive, colorR, colorG, colorB, colorA] per player
    const int FLOATS_PER_PLAYER = 10;
    int totalFloats = players.size() * FLOATS_PER_PLAYER;

    jfloatArray result = env->NewFloatArray(totalFloats);
    if (result == nullptr) return nullptr;

    std::vector<float> data;
    data.reserve(totalFloats);

    for (const auto& player : players) {
        data.push_back(static_cast<float>(player.playerId));
        data.push_back(player.positionX);
        data.push_back(player.positionY);
        data.push_back(player.rotation);
        data.push_back(static_cast<float>(player.health));
        data.push_back(player.isAlive ? 1.0f : 0.0f);
        data.push_back(player.colorR);
        data.push_back(player.colorG);
        data.push_back(player.colorB);
        data.push_back(player.colorA);
    }

    env->SetFloatArrayRegion(result, 0, totalFloats, data.data());
    return result;
}

// --- Local Input ---

JNIEXPORT jfloatArray JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_getLocalInputNative(
        JNIEnv *env, jobject thiz) {
    auto input = MultiplayerState::getInstance().getLocalInput();

    jfloatArray result = env->NewFloatArray(4);
    if (result == nullptr) return nullptr;

    float data[4] = {
        input.inputX,
        input.inputY,
        static_cast<float>(input.action),
        static_cast<float>(input.timestamp)
    };

    env->SetFloatArrayRegion(result, 0, 4, data);
    return result;
}

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_setLocalInputNative(
        JNIEnv *env, jobject thiz, jfloat inputX, jfloat inputY, jint action) {
    MultiplayerState::getInstance().setLocalInput(inputX, inputY, action);
}

// --- Events ---

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_addEventNative(
        JNIEnv *env, jobject thiz, jint type, jint playerId, jint targetId, jint data) {
    MultiplayerState::getInstance().addEvent(type, playerId, targetId, data);
}

JNIEXPORT jintArray JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_consumeEventsNative(
        JNIEnv *env, jobject thiz) {
    auto events = MultiplayerState::getInstance().consumeEvents();

    // Format: [type, playerId, targetId, data] per event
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

// --- Game State ---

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

// --- Reset ---

JNIEXPORT void JNICALL
Java_com_example_game_multiplayer_MultiplayerBridge_resetNative(
        JNIEnv *env, jobject thiz) {
    MultiplayerState::getInstance().reset();
    LOGI("Multiplayer state reset");
}

} // extern "C"

