package com.example.game

object NativeBridge {
    init {
        System.loadLibrary("game")
    }

    external fun isEngineReady(): Boolean
    external fun getCoinsNative(): Int
    external fun setCoinsNative(amount: Int)
    external fun spendCoinsNative(amount: Int)
    external fun setPlayerColorNative(r: Float, g: Float, b: Float, a: Float)
    external fun setUpgradeNative(upgradeId: Int)
    external fun setAbilityActiveNative(active: Boolean)
    external fun getDrillCooldownNative(): Int
    external fun getMultiplierNative(): Int
    external fun setMultiplierNative(amount: Int)
    external fun incrementMultiplierNative()
    external fun setUIZone(left: Float, top: Float, right: Float, bottom: Float)

    // Solo game mode methods
    external fun isGameStartedNative(): Boolean
    external fun isPlayerAliveNative(): Boolean
    external fun getDifficultyLevelNative(): Int
    external fun getPlayerHealthNative(): Int
    external fun getMaxPlayerHealthNative(): Int
    external fun startGameNative()
    external fun resetGameNative()
}