package com.example.game.ads

import android.app.Activity
import android.content.Context
import android.util.Log
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.OnUserEarnedRewardListener
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages interstitial and rewarded ads for the game.
 * - Interstitial ads: Shown when the player loses a game
 * - Rewarded ads: Shown in shop to earn coins
 */
class AdManager(private val context: Context) {

    companion object {
        private const val TAG = "AdManager"
        // Test ad unit IDs - Replace with your actual ad unit IDs for production
        private const val INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3940256099942544/1033173712"
        private const val REWARDED_AD_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"

        // Reward amount for watching an ad
        const val REWARD_COINS = 50
    }

    // Interstitial Ad
    private var interstitialAd: InterstitialAd? = null
    private val _isInterstitialAdLoaded = MutableStateFlow(false)
    val isInterstitialAdLoaded: StateFlow<Boolean> = _isInterstitialAdLoaded.asStateFlow()

    // Rewarded Ad
    private var rewardedAd: RewardedAd? = null
    private val _isRewardedAdLoaded = MutableStateFlow(false)
    val isRewardedAdLoaded: StateFlow<Boolean> = _isRewardedAdLoaded.asStateFlow()

    private val _isShowingAd = MutableStateFlow(false)
    val isShowingAd: StateFlow<Boolean> = _isShowingAd.asStateFlow()

    private var onAdDismissed: (() -> Unit)? = null
    private var onRewardEarned: ((Int) -> Unit)? = null

    /**
     * Initialize the Mobile Ads SDK
     */
    fun initialize() {
        MobileAds.initialize(context) { initializationStatus ->
            Log.d(TAG, "AdMob SDK initialized: $initializationStatus")
            // Load the first ads after initialization
            loadInterstitialAd()
            loadRewardedAd()
        }
    }

    // ==================== INTERSTITIAL ADS ====================

    /**
     * Load an interstitial ad
     */
    fun loadInterstitialAd() {
        if (interstitialAd != null) {
            Log.d(TAG, "Interstitial ad already loaded")
            return
        }

        val adRequest = AdRequest.Builder().build()

        InterstitialAd.load(
            context,
            INTERSTITIAL_AD_UNIT_ID,
            adRequest,
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) {
                    Log.d(TAG, "Interstitial ad loaded")
                    interstitialAd = ad
                    _isInterstitialAdLoaded.value = true
                    setupInterstitialCallback()
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    Log.e(TAG, "Failed to load interstitial ad: ${error.message}")
                    interstitialAd = null
                    _isInterstitialAdLoaded.value = false
                }
            }
        )
    }

    private fun setupInterstitialCallback() {
        interstitialAd?.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                Log.d(TAG, "Interstitial ad dismissed")
                interstitialAd = null
                _isInterstitialAdLoaded.value = false
                _isShowingAd.value = false

                onAdDismissed?.invoke()
                onAdDismissed = null

                loadInterstitialAd()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                Log.e(TAG, "Failed to show interstitial ad: ${error.message}")
                interstitialAd = null
                _isInterstitialAdLoaded.value = false
                _isShowingAd.value = false

                onAdDismissed?.invoke()
                onAdDismissed = null

                loadInterstitialAd()
            }

            override fun onAdShowedFullScreenContent() {
                Log.d(TAG, "Interstitial ad showed")
                _isShowingAd.value = true
            }
        }
    }

    /**
     * Show the interstitial ad if loaded
     */
    fun showInterstitialAd(activity: Activity, onDismissed: (() -> Unit)? = null) {
        this.onAdDismissed = onDismissed

        if (interstitialAd != null) {
            Log.d(TAG, "Showing interstitial ad")
            interstitialAd?.show(activity)
        } else {
            Log.d(TAG, "No interstitial ad loaded, skipping")
            onDismissed?.invoke()
            this.onAdDismissed = null
            loadInterstitialAd()
        }
    }

    // ==================== REWARDED ADS ====================

    /**
     * Load a rewarded ad
     */
    fun ?loadRewardedAd() {
        if (rewardedAd != null) {
            Log.d(TAG, "Rewarded ad already loaded")
            return
        }

        val adRequest = AdRequest.Builder().build()

        RewardedAd.load(
            context,
            REWARDED_AD_UNIT_ID,
            adRequest,
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedAd) {
                    Log.d(TAG, "Rewarded ad loaded")
                    rewardedAd = ad
                    _isRewardedAdLoaded.value = true
                    setupRewardedCallback()
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    Log.e(TAG, "Failed to load rewarded ad: ${error.message}")
                    rewardedAd = null
                    _isRewardedAdLoaded.value = false
                }
            }
        )
    }

    private fun setupRewardedCallback() {
        rewardedAd?.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                Log.d(TAG, "Rewarded ad dismissed")
                rewardedAd = null
                _isRewardedAdLoaded.value = false
                _isShowingAd.value = false

                loadRewardedAd()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                Log.e(TAG, "Failed to show rewarded ad: ${error.message}")
                rewardedAd = null
                _isRewardedAdLoaded.value = false
                _isShowingAd.value = false

                loadRewardedAd()
            }

            override fun onAdShowedFullScreenContent() {
                Log.d(TAG, "Rewarded ad showed")
                _isShowingAd.value = true
            }
        }
    }

    /**
     * Show the rewarded ad if loaded
     * @param activity The activity to show the ad from
     * @param onRewardEarned Callback invoked with the reward amount when user earns reward
     */
    fun showRewardedAd(activity: Activity, onRewardEarned: ((Int) -> Unit)? = null) {
        this.onRewardEarned = onRewardEarned

        if (rewardedAd != null) {
            Log.d(TAG, "Showing rewarded ad")
            rewardedAd?.show(activity, OnUserEarnedRewardListener { rewardItem ->
                Log.d(TAG, "User earned reward: ${rewardItem.amount} ${rewardItem.type}")
                // Give the user their reward (coins)
                onRewardEarned?.invoke(REWARD_COINS)
                this.onRewardEarned = null
            })
        } else {
            Log.d(TAG, "No rewarded ad loaded")
            loadRewardedAd()
        }
    }

    /**
     * Check if a rewarded ad is ready to be shown
     */
    fun isRewardedAdReady(): Boolean = rewardedAd != null

    /**
     * Check if an interstitial ad is ready to be shown
     */
    fun isInterstitialAdReady(): Boolean = interstitialAd != null
}

