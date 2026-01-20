#include <jni.h>

#include <game-activity/native_app_glue/android_native_app_glue.h>
#include <game-activity/GameActivity.h>

#include "AndroidOut.h"
#include "Renderer.h"

// Global pointer to the app to access renderer from JNI
static struct android_app* g_app = nullptr;

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_example_game_NativeBridge_isEngineReady(JNIEnv *env, jobject thiz) {
    return (g_app != nullptr && g_app->userData != nullptr);
}

JNIEXPORT jint JNICALL
Java_com_example_game_NativeBridge_getCoinsNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        return reinterpret_cast<Renderer *>(g_app->userData)->getCoins();
    }
    return 0;
}

JNIEXPORT void JNICALL
Java_com_example_game_NativeBridge_setCoinsNative(JNIEnv *env, jobject thiz, jint amount) {
    if (g_app && g_app->userData) {
        reinterpret_cast<Renderer *>(g_app->userData)->setCoins(amount);
    }
}

JNIEXPORT void JNICALL
Java_com_example_game_NativeBridge_spendCoinsNative(JNIEnv *env, jobject thiz, jint amount) {
    if (g_app && g_app->userData) {
        reinterpret_cast<Renderer *>(g_app->userData)->spendCoins(amount);
    }
}

JNIEXPORT void JNICALL
Java_com_example_game_NativeBridge_setPlayerColorNative(JNIEnv *env, jobject thiz, jfloat r, jfloat g, jfloat b, jfloat a) {
    if (g_app && g_app->userData) {
        reinterpret_cast<Renderer *>(g_app->userData)->setPlayerColor(r, g, b, a);
    }
}

JNIEXPORT void JNICALL
Java_com_example_game_NativeBridge_setUpgradeNative(JNIEnv *env, jobject thiz, jint upgradeId) {
    if (g_app && g_app->userData) {
        reinterpret_cast<Renderer *>(g_app->userData)->setUpgrade(upgradeId);
    }
}

JNIEXPORT void JNICALL
Java_com_example_game_NativeBridge_setAbilityActiveNative(JNIEnv *env, jobject thiz, jboolean active) {
    if (g_app && g_app->userData) {
        reinterpret_cast<Renderer *>(g_app->userData)->setAbilityActive(active);
    }
}

JNIEXPORT jint JNICALL
Java_com_example_game_NativeBridge_getDrillCooldownNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        return reinterpret_cast<Renderer *>(g_app->userData)->getDrillCooldownSeconds();
    }
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_example_game_NativeBridge_getMultiplierNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        return reinterpret_cast<Renderer *>(g_app->userData)->getMultiplier();
    }
    return 1;
}

JNIEXPORT void JNICALL
Java_com_example_game_NativeBridge_setMultiplierNative(JNIEnv *env, jobject thiz, jint amount) {
    if (g_app && g_app->userData) {
        reinterpret_cast<Renderer *>(g_app->userData)->setMultiplier(amount);
    }
}

JNIEXPORT void JNICALL
Java_com_example_game_NativeBridge_incrementMultiplierNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        reinterpret_cast<Renderer *>(g_app->userData)->incrementMultiplier();
    }
}

JNIEXPORT void JNICALL
Java_com_example_game_NativeBridge_setUIZone(JNIEnv *env, jobject thiz, jfloat left, jfloat top, jfloat right, jfloat bottom) {
    if (g_app && g_app->userData) {
        reinterpret_cast<Renderer *>(g_app->userData)->setUIZone(left, top, right, bottom);
    }
}

// Solo game mode JNI methods
JNIEXPORT jboolean JNICALL
Java_com_example_game_NativeBridge_isGameStartedNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        return reinterpret_cast<Renderer *>(g_app->userData)->isGameStarted();
    }
    return false;
}

JNIEXPORT jboolean JNICALL
Java_com_example_game_NativeBridge_isPlayerAliveNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        return reinterpret_cast<Renderer *>(g_app->userData)->isPlayerAlive();
    }
    return false;
}

JNIEXPORT jint JNICALL
Java_com_example_game_NativeBridge_getDifficultyLevelNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        return reinterpret_cast<Renderer *>(g_app->userData)->getDifficultyLevel();
    }
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_example_game_NativeBridge_getPlayerHealthNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        return reinterpret_cast<Renderer *>(g_app->userData)->getPlayerHealth();
    }
    return 0;
}

JNIEXPORT jint JNICALL
Java_com_example_game_NativeBridge_getMaxPlayerHealthNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        return reinterpret_cast<Renderer *>(g_app->userData)->getMaxPlayerHealth();
    }
    return 3;
}

JNIEXPORT void JNICALL
Java_com_example_game_NativeBridge_startGameNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        reinterpret_cast<Renderer *>(g_app->userData)->startGame();
    }
}

JNIEXPORT void JNICALL
Java_com_example_game_NativeBridge_resetGameNative(JNIEnv *env, jobject thiz) {
    if (g_app && g_app->userData) {
        reinterpret_cast<Renderer *>(g_app->userData)->resetGame();
    }
}

void handle_cmd(android_app *pApp, int32_t cmd) {
    switch (cmd) {
        case APP_CMD_INIT_WINDOW:
            pApp->userData = new Renderer(pApp);
            break;
        case APP_CMD_TERM_WINDOW:
            if (pApp->userData) {
                auto *pRenderer = reinterpret_cast<Renderer *>(pApp->userData);
                pApp->userData = nullptr;
                delete pRenderer;
            }
            break;
        default:
            break;
    }
}

bool motion_event_filter_func(const GameActivityMotionEvent *motionEvent) {
    auto sourceClass = motionEvent->source & AINPUT_SOURCE_CLASS_MASK;
    return (sourceClass == AINPUT_SOURCE_CLASS_POINTER ||
            sourceClass == AINPUT_SOURCE_CLASS_JOYSTICK);
}

void android_main(struct android_app *pApp) {
    g_app = pApp;
    aout << "Welcome to android_main" << std::endl;

    pApp->onAppCmd = handle_cmd;
    android_app_set_motion_event_filter(pApp, motion_event_filter_func);

    do {
        bool done = false;
        while (!done) {
            int timeout = 0;
            int events;
            android_poll_source *pSource;
            int result = ALooper_pollOnce(timeout, nullptr, &events,
                                          reinterpret_cast<void**>(&pSource));
            switch (result) {
                case ALOOPER_POLL_TIMEOUT:
                case ALOOPER_POLL_WAKE:
                    done = true;
                    break;
                case ALOOPER_EVENT_ERROR:
                    aout << "ALooper_pollOnce returned an error" << std::endl;
                    break;
                case ALOOPER_POLL_CALLBACK:
                    break;
                default:
                    if (pSource) {
                        pSource->process(pApp, pSource);
                    }
            }
        }

        if (pApp->userData) {
            auto *pRenderer = reinterpret_cast<Renderer *>(pApp->userData);
            pRenderer->handleInput();
            pRenderer->render();
        }
    } while (!pApp->destroyRequested);
    
    g_app = nullptr;
}
}