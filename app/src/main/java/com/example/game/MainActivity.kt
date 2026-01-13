package com.example.game

import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.google.androidgamesdk.GameActivity
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.serialization.json.Json
import kotlinx.coroutines.launch

class MainActivity : GameActivity() {

    private val viewModel: GameViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val logging = HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BODY }
                val client = OkHttpClient.Builder().addInterceptor(logging).build()
                val retrofit = Retrofit.Builder()
                    .baseUrl("http://172.20.10.5:3000")
                    .client(client)
                    .addConverterFactory(Json { ignoreUnknownKeys = true }.asConverterFactory("application/json".toMediaType()))
                    .build()
                val api = retrofit.create(GameApi::class.java)
                return GameViewModel(api) as T
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        viewModel.initialize(this)

        val composeView = ComposeView(this).apply {
            setContent {
                if (viewModel.isInitializing) {
                    Box(Modifier.fillMaxSize().background(Color.Black))
                } else if (!viewModel.isGameStarted) {
                    LoginScreen()
                } else {
                    GameUI()
                }
            }
        }
        
        addContentView(composeView, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    @Composable
    fun LoginScreen() {
        val scope = rememberCoroutineScope()
        Box(modifier = Modifier.fillMaxSize().background(Color(0xFF121212)), contentAlignment = Alignment.Center) {
            val ctx = this@MainActivity
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("C++ MAZE GAME", color = Color.White, fontSize = 32.sp, modifier = Modifier.padding(bottom = 40.dp))
                if (viewModel.isConnecting) {
                    CircularProgressIndicator(color = Color.Cyan)
                } else {
                    Button(onClick = { viewModel.signIn(ctx, isSilent = false) }, colors = ButtonDefaults.buttonColors(containerColor = Color.White), modifier = Modifier.height(50.dp).fillMaxWidth(0.7f)) {
                        Text("Sign In with Google", color = Color.Black)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    TextButton(onClick = { 
                        viewModel.isGameStarted = true 
                        scope.launch {
                            viewModel.persistData(ctx)
                        }
                    }) {
                        Text("Play Offline", color = Color.Gray)
                    }
                }
            }
        }
    }

    @Composable
    fun GameUI() {
        var currentTab by remember { mutableIntStateOf(0) }

        Box(modifier = Modifier.fillMaxSize()) {
            if (currentTab == 0) {
                HUD(viewModel.coins, viewModel.multiplier, viewModel.drillCooldown, viewModel.activeUpgradeId)
            }

            when (currentTab) {
                1 -> ShopScreen(viewModel.coins)
                2 -> BagScreen()
            }

            NavigationBar(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(80.dp),
                containerColor = Color.Black.copy(alpha = 0.5f),
                contentColor = Color.White
            ) {
                NavigationBarItem(selected = currentTab == 0, onClick = { currentTab = 0 }, icon = { Icon(Icons.Default.Home, "Game") }, label = { Text("Game") })
                NavigationBarItem(selected = currentTab == 1, onClick = { currentTab = 1 }, icon = { Icon(Icons.Default.ShoppingCart, "Shop") }, label = { Text("Shop") })
                NavigationBarItem(selected = currentTab == 2, onClick = { currentTab = 2 }, icon = { Icon(Icons.Default.Person, "Bag") }, label = { Text("Bag") })
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun HUD(coins: Int, multiplier: Int, cooldown: Int, activeUpgrade: Int) {
        Row(modifier = Modifier.fillMaxWidth().padding(20.dp).padding(top = 30.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Coins: $coins (x$multiplier)", color = Color.Yellow, fontSize = 24.sp, style = MaterialTheme.typography.headlineMedium)
            if (!viewModel.isAuthenticated) {
                Button(onClick = { viewModel.signIn(this@MainActivity, isSilent = false) }, colors = ButtonDefaults.buttonColors(containerColor = Color.Red.copy(alpha = 0.5f)), modifier = Modifier.height(32.dp)) {
                    Text("Offline - Link Account", fontSize = 10.sp)
                }
            }
        }
        
        if (activeUpgrade != 0) {
            val label = if (activeUpgrade == 1) "DRILL" else "SHOOT"
            
            Box(modifier = Modifier.fillMaxSize().padding(bottom = 100.dp, end = 20.dp), contentAlignment = Alignment.BottomEnd) {
                Button(
                    onClick = { },
                    enabled = true,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.2f),
                        disabledContainerColor = Color.Gray.copy(alpha = 0.1f)
                    ),
                    shape = CircleShape,
                    modifier = Modifier
                        .size(80.dp)
                        .onGloballyPositioned { coordinates ->
                            val pos = coordinates.positionInWindow()
                            val size = coordinates.size
                            NativeBridge.setUIZone(pos.x, pos.y, pos.x + size.width, pos.y + size.height)
                        }
                        .pointerInteropFilter { motionEvent ->
                            when (motionEvent.action) {
                                MotionEvent.ACTION_DOWN -> {
                                    NativeBridge.setAbilityActiveNative(true)
                                    true
                                }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    NativeBridge.setAbilityActiveNative(false)
                                    true
                                }
                                else -> true
                            }
                        },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text(
                        if (activeUpgrade == 1 && cooldown > 0) "$cooldown" else label,
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 14.sp
                    )
                }
            }
        }
    }

    @Composable
    fun ShopScreen(coins: Int) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)).padding(bottom = 80.dp)) {
            val ctx = this@MainActivity
            Column(modifier = Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("SHOP", color = Color.White, fontSize = 32.sp, modifier = Modifier.padding(bottom = 20.dp))
                viewModel.itemsList.filter { !it.isOwned.value }.forEach { item ->
                    Button(onClick = { if (coins >= item.price) viewModel.handlePurchase(item, ctx) }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text("${item.name} (${item.price} Coins)")
                    }
                }
                val currentMult = viewModel.multiplier
                val price = currentMult * 50
                Button(onClick = { if (coins >= price) viewModel.handleMultiplierPurchase(ctx) }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4CAF50))) {
                    Text("Increase Multiplier to x${currentMult + 1} ($price Coins)")
                }
            }
        }
    }

    @Composable
    fun BagScreen() {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)).padding(bottom = 80.dp)) {
            val ctx = this@MainActivity
            Column(modifier = Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("MY BAG", color = Color.White, fontSize = 32.sp, modifier = Modifier.padding(bottom = 20.dp))
                if (!viewModel.isAuthenticated) {
                    Text("You are playing offline.", color = Color.Yellow, fontSize = 12.sp)
                    Button(onClick = { viewModel.signIn(ctx, isSilent = false) }) { Text("Sign In to Sync") }
                    Spacer(modifier = Modifier.height(20.dp))
                }
                val owned = viewModel.itemsList.filter { it.isOwned.value }
                if (owned.isEmpty()) Text("Your bag is empty", color = Color.Gray)
                owned.forEach { item ->
                    val isActive = if (item.upgradeId != 0) viewModel.activeUpgradeId == item.upgradeId else viewModel.activeSkinId == item.id
                    Button(
                        onClick = { viewModel.toggleItem(item, ctx) }, 
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        colors = if (isActive) ButtonDefaults.buttonColors(containerColor = Color.Red.copy(alpha = 0.6f)) else ButtonDefaults.buttonColors()
                    ) {
                        Text(if (isActive) "Deactivate ${item.name}" else "Activate ${item.name}")
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    private fun hideSystemUi() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN)
    }
}
