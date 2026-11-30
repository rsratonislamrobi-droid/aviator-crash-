package com.example

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.FlightTakeoff
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.AccountStatus
import com.example.data.AviatorRepository
import com.example.data.UiState
import com.example.data.UserProfile
import com.example.ui.admin.AdminScreen
import com.example.ui.admin.AdminViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.game.GameScreen
import com.example.ui.game.GameViewModel
import com.example.ui.profile.ProfileHistoryScreen
import com.example.ui.profile.ProfileHistoryViewModel
import com.example.ui.theme.AviatorBgDeep
import com.example.ui.theme.AviatorBgSurface
import com.example.ui.theme.AviatorBorder
import com.example.ui.theme.AviatorCardBg
import com.example.ui.theme.AviatorCardElevated
import com.example.ui.theme.AviatorCrashTheme
import com.example.ui.theme.AviatorRed
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.wallet.WalletScreen
import com.example.ui.wallet.WalletViewModel

object AviatorRoutes {
    const val GAME = "game"
    const val WALLET = "wallet"
    const val PROFILE = "profile"
}

private sealed interface AppSession {
    data object LoggedOut : AppSession
    data class Player(val userId: String) : AppSession
    data object Admin : AppSession
}

private object SessionPrefs {
    private const val PREF_NAME = "aviator_session"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_IS_ADMIN = "is_admin"

    fun load(context: Context): AppSession {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_IS_ADMIN, false)) {
            return AppSession.Admin
        }
        val uid = prefs.getString(KEY_USER_ID, null)
        return if (!uid.isNullOrBlank()) AppSession.Player(uid) else AppSession.LoggedOut
    }

    fun savePlayer(context: Context, userId: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_USER_ID, userId)
            .putBoolean(KEY_IS_ADMIN, false)
            .apply()
    }

    fun saveAdmin(context: Context) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_USER_ID)
            .putBoolean(KEY_IS_ADMIN, true)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }
}

private data class NavDestinationItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AviatorCrashTheme {
                AppNavigation()
            }
        }
    }
}

@Composable
fun AppNavigation() {
    val context = LocalContext.current
    val repository = remember(context) { AviatorRepository(context.applicationContext) }
    var session by remember { mutableStateOf(SessionPrefs.load(context)) }

    when (val current = session) {
        AppSession.LoggedOut -> {
            AuthScreen(
                repository = repository,
                onPlayerLoggedIn = { user ->
                    SessionPrefs.savePlayer(context, user.userId)
                    session = AppSession.Player(user.userId)
                },
                onAdminLoggedIn = {
                    SessionPrefs.saveAdmin(context)
                    session = AppSession.Admin
                },
            )
        }
        is AppSession.Player -> {
            key(current.userId) {
                PlayerAviatorShell(
                    currentUserId = current.userId,
                    onLogout = {
                        SessionPrefs.clear(context)
                        session = AppSession.LoggedOut
                    },
                )
            }
        }
        AppSession.Admin -> {
            val adminViewModel: AdminViewModel = viewModel(
                key = "standalone_admin",
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY])
                        AdminViewModel(AviatorRepository(app))
                    }
                },
            )
            AdminScreen(
                viewModel = adminViewModel,
                onLogout = {
                    SessionPrefs.clear(context)
                    session = AppSession.LoggedOut
                },
            )
        }
    }
}

@Composable
private fun PlayerAviatorShell(
    currentUserId: String,
    onLogout: () -> Unit,
) {
    val gameViewModel: GameViewModel = viewModel(
        key = "game_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                GameViewModel(AviatorRepository(app), currentUserId)
            }
        },
    )
    val walletViewModel: WalletViewModel = viewModel(
        key = "wallet_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                WalletViewModel(AviatorRepository(app), currentUserId)
            }
        },
    )
    val profileViewModel: ProfileHistoryViewModel = viewModel(
        key = "profile_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                ProfileHistoryViewModel(AviatorRepository(app), currentUserId)
            }
        },
    )

    val profileState by gameViewModel.userProfileState.collectAsStateWithLifecycle()
    val loadedSuccess = profileState as? UiState.Success<UserProfile?>
    val profile = loadedSuccess?.data

    LaunchedEffect(loadedSuccess) {
        if (loadedSuccess != null && loadedSuccess.data == null) {
            onLogout()
        }
    }

    if (profile?.parsedStatus == AccountStatus.SUSPENDED) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AviatorBgDeep)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Card(
                modifier = Modifier.widthIn(max = 420.dp),
                colors = CardDefaults.cardColors(containerColor = AviatorCardBg),
                border = BorderStroke(1.dp, AviatorBorder),
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = "Account Suspended",
                        style = MaterialTheme.typography.titleLarge,
                        color = AviatorRed,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "This account was suspended by Admin. Please contact Admin or log out.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = onLogout,
                        colors = ButtonDefaults.buttonColors(containerColor = AviatorRed, contentColor = TextPrimary),
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Text("Logout", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        return
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: AviatorRoutes.GAME

    val destinations = remember {
        listOf(
            NavDestinationItem(AviatorRoutes.GAME, "Play", Icons.Filled.FlightTakeoff, Icons.Outlined.FlightTakeoff),
            NavDestinationItem(AviatorRoutes.WALLET, "Wallet", Icons.Filled.AccountBalanceWallet, Icons.Outlined.AccountBalanceWallet),
            NavDestinationItem(AviatorRoutes.PROFILE, "Account", Icons.Filled.Person, Icons.Outlined.Person),
        )
    }

    fun navigateTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(AviatorBgDeep),
    ) {
        val isExpandedWidth = maxWidth >= 600.dp

        if (isExpandedWidth) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
            ) {
                NavigationRail(
                    containerColor = AviatorBgSurface,
                    modifier = Modifier.fillMaxHeight(),
                ) {
                    destinations.forEach { dest ->
                        val selected = currentRoute == dest.route
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTo(dest.route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                    contentDescription = dest.label,
                                )
                            },
                            label = { Text(dest.label) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = AviatorRed,
                                selectedTextColor = TextPrimary,
                                indicatorColor = AviatorCardElevated,
                                unselectedIconColor = TextSecondary,
                                unselectedTextColor = TextSecondary,
                            ),
                            modifier = Modifier.testTag("nav_${dest.route}"),
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    NavHost(
                        navController = navController,
                        startDestination = AviatorRoutes.GAME,
                    ) {
                        composable(AviatorRoutes.GAME) {
                            GameScreen(
                                viewModel = gameViewModel,
                                onNavigateToWallet = { navigateTo(AviatorRoutes.WALLET) },
                                isExpandedWidth = true,
                            )
                        }
                        composable(AviatorRoutes.WALLET) {
                            WalletScreen(viewModel = walletViewModel)
                        }
                        composable(AviatorRoutes.PROFILE) {
                            ProfileHistoryScreen(
                                viewModel = profileViewModel,
                                onSignOut = onLogout,
                            )
                        }
                    }
                }
            }
        } else {
            Scaffold(
                containerColor = AviatorBgDeep,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    NavigationBar(
                        containerColor = AviatorBgSurface,
                        windowInsets = WindowInsets.navigationBars,
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label,
                                    )
                                },
                                label = { Text(dest.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AviatorRed,
                                    selectedTextColor = TextPrimary,
                                    indicatorColor = AviatorCardElevated,
                                    unselectedIconColor = TextSecondary,
                                    unselectedTextColor = TextSecondary,
                                ),
                                modifier = Modifier.testTag("nav_${dest.route}"),
                            )
                        }
                    }
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .statusBarsPadding(),
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = AviatorRoutes.GAME,
                    ) {
                        composable(AviatorRoutes.GAME) {
                            GameScreen(
                                viewModel = gameViewModel,
                                onNavigateToWallet = { navigateTo(AviatorRoutes.WALLET) },
                                isExpandedWidth = false,
                            )
                        }
                        composable(AviatorRoutes.WALLET) {
                            WalletScreen(viewModel = walletViewModel)
                        }
                        composable(AviatorRoutes.PROFILE) {
                            ProfileHistoryScreen(
                                viewModel = profileViewModel,
                                onSignOut = onLogout,
                            )
                        }
                    }
                }
            }
        }
    }
}
