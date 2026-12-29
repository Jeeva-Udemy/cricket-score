package com.example.cricketscorer

import com.example.cricketscorer.data.TestMode
import com.example.cricketscorer.ui.theme.WicktTheme
import com.example.cricketscorer.ui.theme.ThemeStore
import com.example.cricketscorer.ui.BackupScreen
import androidx.lifecycle.Lifecycle
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.Text
import androidx.compose.material3.Scaffold
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Leaderboard
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.cricketscorer.data.UserProfileStore
import com.example.cricketscorer.sync.AllMatches
import com.example.cricketscorer.sync.AppData
import com.example.cricketscorer.sync.MatchDeletion
import com.example.cricketscorer.sync.ScoringTakeover
import com.example.cricketscorer.ui.AccountScreen
import com.example.cricketscorer.ui.AllPhonesMatches
import com.example.cricketscorer.ui.ArchivedMatchScreen
import com.example.cricketscorer.ui.HomeScreen
import com.example.cricketscorer.ui.LiveMatchDetailScreen
import com.example.cricketscorer.ui.LiveMatchesScreen
import com.example.cricketscorer.ui.LoginScreen
import com.example.cricketscorer.ui.MatchDashboardScreen
import com.example.cricketscorer.ui.MatchHistoryScreen
import com.example.cricketscorer.ui.MatchSetupScreen
import com.example.cricketscorer.ui.OverallDashboardScreen
import com.example.cricketscorer.ui.PlayerProfilesScreen
import com.example.cricketscorer.ui.RankingsScreen
import com.example.cricketscorer.ui.RoomDetailScreen
import com.example.cricketscorer.ui.RoomsScreen
import com.example.cricketscorer.ui.ScoringScreen
import com.example.cricketscorer.ui.ShareDataScreen
import com.example.cricketscorer.ui.SquadScreen
import com.example.cricketscorer.viewmodel.AdminMatchesViewModel
import com.example.cricketscorer.viewmodel.HomeViewModel
import com.example.cricketscorer.viewmodel.LiveMatchesViewModel
import com.example.cricketscorer.viewmodel.LoginViewModel
import com.example.cricketscorer.viewmodel.MatchDashboardViewModel
import com.example.cricketscorer.viewmodel.MatchSetupViewModel
import com.example.cricketscorer.viewmodel.OverallDashboardViewModel
import com.example.cricketscorer.ui.NameFixScreen
import com.example.cricketscorer.viewmodel.NameFixViewModel
import com.example.cricketscorer.viewmodel.PlayerProfilesViewModel
import com.example.cricketscorer.viewmodel.PlayerStatsViewModel
import com.example.cricketscorer.viewmodel.RoomsViewModel
import com.example.cricketscorer.viewmodel.ScoringViewModel
import com.example.cricketscorer.viewmodel.SquadViewModel
import com.example.cricketscorer.viewmodel.TeamViewModel
import com.example.cricketscorer.viewmodel.ViewModelFactory

class MainActivity : ComponentActivity() {

    /** Share Data: a Wickt data file opened from WhatsApp etc. (VIEW / SEND intent). */
    private val pendingImportUri = mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIncomingIntent(intent)

        ThemeStore.load(this)
        val app = application as CricketApplication
        val factory = ViewModelFactory(app.repository, applicationContext)

        setContent {
            WicktTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    CricketNavHost(
                        factory = factory,
                        pendingImportUri = pendingImportUri.value,
                        onImportConsumed = { pendingImportUri.value = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri
            }
            else -> null
        }
        if (uri != null) pendingImportUri.value = uri
    }
}

@Composable
fun CricketNavHost(
    factory: ViewModelFactory,
    pendingImportUri: Uri? = null,
    onImportConsumed: () -> Unit = {}
) {
    val appContext = LocalContext.current.applicationContext as CricketApplication

    // Mandatory login: nothing else exists until name, mobile and email are filled in. A data
    // file opened from WhatsApp stays pending and is offered right after logging in.
    var loggedIn by remember { mutableStateOf(UserProfileStore.isLoggedIn(appContext)) }
    if (!loggedIn) {
        val loginViewModel: LoginViewModel = viewModel(factory = factory)
        LoginScreen(viewModel = loginViewModel, onLoggedIn = { loggedIn = true })
        return
    }

    // Everything the tabs show is made ready now, not when a tab is opened.
    LaunchedEffect(Unit) { AppData.start(appContext.repository, appContext) }

    val navController = rememberNavController()

    // A shared data file was opened from outside the app — show the import prompt on Home.
    LaunchedEffect(pendingImportUri) {
        if (pendingImportUri != null && navController.currentDestination?.route != "home") {
            navController.navigate("home") { popUpTo("home") { inclusive = true } }
        }
    }

    // The four main tabs keep their place (scroll, open day) while switching between them.
    val currentEntry by navController.currentBackStackEntryAsState()
    val route = currentEntry?.destination?.route
    fun openTab(target: String) = navController.navigate(target) {
        popUpTo("home") { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

    // Only from a page that is fully open: a quick double tap on Back must not close two pages.
    fun goBack() {
        if (navController.currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) navController.popBackStack()
    }

    val openPlayer: (String, String) -> Unit = { name, team ->
        navController.navigate("players?name=${Uri.encode(name)}&team=${Uri.encode(team)}")
    }

    Scaffold(
        bottomBar = { if (MainTabs.any { it.route == route }) TabBar(route, ::openTab) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
    // The default is a 700 ms fade, which made every page feel slow.
    NavHost(
        navController = navController, startDestination = "home", modifier = Modifier.padding(padding),
        enterTransition = { fadeIn(tween(180)) + slideInHorizontally(tween(180)) { it / 16 } },
        exitTransition = { fadeOut(tween(90)) },
        popEnterTransition = { fadeIn(tween(180)) },
        popExitTransition = { fadeOut(tween(120)) + slideOutHorizontally(tween(120)) { it / 16 } }
    ) {

        composable("home") {
            val homeViewModel: HomeViewModel = viewModel(factory = factory)
            val liveViewModel: LiveMatchesViewModel = viewModel(factory = factory)
            val live by liveViewModel.state.collectAsState()
            DisposableEffect(Unit) {
                liveViewModel.start(TestMode.isAdmin(appContext))
                onDispose { liveViewModel.stop() }
            }
            HomeScreen(
                viewModel = homeViewModel,
                liveMatches = live.matches,
                onStartNewMatch = { navController.navigate("setup") },
                onOpenMatch = { matchId -> navController.navigate("scoring/$matchId/0") },
                onSharedMatches = { navController.navigate("rooms") },
                onLiveMatches = { navController.navigate("liveMatches") },
                onOpenLive = { code -> navController.navigate("liveMatch/$code") },
                onMatchHistory = { openTab("matchHistory") },
                onOpenAccount = { navController.navigate("account") },
                externalImportUri = pendingImportUri,
                onExternalImportConsumed = onImportConsumed
            )
        }

        composable("account") {
            val teamViewModel: TeamViewModel = viewModel(factory = factory)
            AccountScreen(
                viewModel = teamViewModel,
                onNavigateBack = ::goBack,
                onOpenPlayerProfiles = { navController.navigate("players") },
                onOpenShareData = { navController.navigate("share") },
                onOpenBackup = { navController.navigate("backup") },
                onLogout = { loggedIn = false },
                profiles = { viewModel<PlayerProfilesViewModel>(factory = factory) }
            )
        }

        composable("backup") {
            val homeViewModel: HomeViewModel = viewModel(factory = factory)
            BackupScreen(viewModel = homeViewModel, onNavigateBack = ::goBack)
        }

        composable("rooms") {
            val roomsViewModel: RoomsViewModel = viewModel(factory = factory)
            RoomsScreen(
                viewModel = roomsViewModel,
                onNavigateBack = ::goBack,
                onOpenRoom = { code -> navController.navigate("roomDetail/$code") }
            )
        }

        composable(
            route = "roomDetail/{code}",
            arguments = listOf(navArgument("code") { type = NavType.StringType })
        ) { backStackEntry ->
            val code = backStackEntry.arguments?.getString("code") ?: ""
            val roomsViewModel: RoomsViewModel = viewModel(factory = factory)
            RoomDetailScreen(
                viewModel = roomsViewModel,
                roomCode = code,
                onNavigateBack = ::goBack,
                // req #5: a match started from inside a Room carries that room's code so it
                // becomes a Room match — unlike Home's plain "Start Match" below, which never
                // passes a roomCode and so always creates a purely local, single-device match.
                onStartMatch = { navController.navigate("setup?roomCode=$code") },
                onOpenMatch = { matchId -> navController.navigate("scoring/$matchId/0") }
            )
        }

        composable("matchHistory") {
            val homeViewModel: HomeViewModel = viewModel(factory = factory)
            MatchHistoryScreen(
                viewModel = homeViewModel,
                onOpenMatch = { matchId -> navController.navigate("scoring/$matchId/0") },
                onOpenDashboard = { matchId -> navController.navigate("dashboard/$matchId") },
                onStartMatch = { navController.navigate("setup") },
                allPhonesContent = {
                    val adminViewModel: AdminMatchesViewModel = viewModel(factory = factory)
                    AllPhonesMatches(
                        viewModel = adminViewModel,
                        onOpen = { key -> navController.navigate("archivedMatch/$key") }
                    )
                }
            )
        }

        composable(
            route = "archivedMatch/{key}",
            arguments = listOf(navArgument("key") { type = NavType.StringType })
        ) { backStackEntry ->
            ArchivedMatchScreen(
                matchKey = backStackEntry.arguments?.getString("key").orEmpty(),
                playerMerges = { appContext.repository.getPlayerMerges() },
                suggestion = { match -> AllMatches.suggestion(appContext.repository, appContext, match) },
                onPhone = { key -> AllMatches.onPhone(appContext.repository, appContext, key) },
                onDelete = { match -> MatchDeletion.delete(appContext, appContext.repository, match) },
                onNavigateBack = ::goBack
            )
        }

        composable(
            // name/team are set when a player is tapped on Player Stats / Rankings.
            route = "players?name={name}&team={team}",
            arguments = listOf(
                navArgument("name") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("team") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { backStackEntry ->
            val profilesViewModel: PlayerProfilesViewModel = viewModel(factory = factory)
            PlayerProfilesScreen(
                viewModel = profilesViewModel,
                openName = backStackEntry.arguments?.getString("name"),
                openTeam = backStackEntry.arguments?.getString("team").orEmpty(),
                onNavigateBack = ::goBack,
                onUpdateNames = { navController.navigate("nameFix") }
            )
        }

        composable("nameFix") {
            val nameFixViewModel: NameFixViewModel = viewModel(factory = factory)
            NameFixScreen(viewModel = nameFixViewModel, onNavigateBack = ::goBack)
        }

        composable(
            route = "dashboard/{matchId}",
            arguments = listOf(navArgument("matchId") { type = NavType.LongType })
        ) { backStackEntry ->
            val matchId = backStackEntry.arguments?.getLong("matchId") ?: -1L
            val dashboardViewModel: MatchDashboardViewModel = viewModel(factory = factory)
            MatchDashboardScreen(
                viewModel = dashboardViewModel,
                matchId = matchId,
                onNavigateBack = ::goBack
            )
        }

        composable("share") {
            val teamViewModel: TeamViewModel = viewModel(factory = factory)
            val homeViewModel: HomeViewModel = viewModel(factory = factory)
            ShareDataScreen(
                teamViewModel = teamViewModel,
                homeViewModel = homeViewModel,
                onNavigateBack = ::goBack
            )
        }

        composable("stats") {
            val playerStatsViewModel: PlayerStatsViewModel = viewModel(factory = factory)
            RankingsScreen(
                viewModel = playerStatsViewModel,
                onOpenPlayer = openPlayer,
                onOpenProfiles = { navController.navigate("players") },
                onOpenDashboard = { navController.navigate("overallDashboard") },
                onUpdateNames = { navController.navigate("nameFix") }
            )
        }

        composable("overallDashboard") {
            val overallViewModel: OverallDashboardViewModel = viewModel(factory = factory)
            OverallDashboardScreen(viewModel = overallViewModel, onNavigateBack = ::goBack)
        }

        composable("liveMatches") {
            val liveViewModel: LiveMatchesViewModel = viewModel(factory = factory)
            LiveMatchesScreen(
                viewModel = liveViewModel,
                onNavigateBack = ::goBack,
                onOpenMatch = { code -> navController.navigate("liveMatch/$code") }
            )
        }

        composable(
            route = "liveMatch/{code}",
            arguments = listOf(navArgument("code") { type = NavType.StringType })
        ) { backStackEntry ->
            val takeover = remember { ScoringTakeover(appContext.repository, appContext) }
            LiveMatchDetailScreen(
                code = backStackEntry.arguments?.getString("code").orEmpty(),
                onNavigateBack = ::goBack,
                onTakeOver = { code -> takeover.takeOver(code) },
                onOpenScoring = { matchId ->
                    navController.navigate("scoring/$matchId/0") { popUpTo("home") }
                },
                onDelete = if (TestMode.isAdmin(appContext)) ({ match -> MatchDeletion.delete(appContext, appContext.repository, match) }) else null
            )
        }

        composable("squads") {
            val squadViewModel: SquadViewModel = viewModel(factory = factory)
            SquadScreen(
                viewModel = squadViewModel,
                onPickPlayers = { navController.navigate("setup") },
                onAllPlayers = { navController.navigate("players") }
            )
        }

        composable(
            // req #5: roomCode is an optional query-style arg — Home's "Start Match" navigates
            // to plain "setup" (no roomCode, so this defaults to null and the match stays
            // local/single-device); Room Detail's "Start Match" navigates to
            // "setup?roomCode=<code>" so MatchSetupViewModel.configureForRoom ties the new
            // match to that room instead.
            route = "setup?roomCode={roomCode}",
            arguments = listOf(
                navArgument("roomCode") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            val roomCode = backStackEntry.arguments?.getString("roomCode")
            val setupViewModel: MatchSetupViewModel = viewModel(factory = factory)
            MatchSetupScreen(
                viewModel = setupViewModel,
                roomCode = roomCode,
                onNavigateBack = ::goBack,
                onMatchStarted = { matchId, inningsId ->
                    navController.navigate("scoring/$matchId/$inningsId") {
                        popUpTo("home")
                    }
                }
            )
        }

        composable(
            route = "scoring/{matchId}/{inningsId}",
            arguments = listOf(
                navArgument("matchId") { type = NavType.LongType },
                navArgument("inningsId") { type = NavType.LongType }
            )
        ) { backStackEntry ->
            val matchId = backStackEntry.arguments?.getLong("matchId") ?: -1L
            val inningsId = backStackEntry.arguments?.getLong("inningsId") ?: -1L
            val scoringViewModel: ScoringViewModel = viewModel(factory = factory)
            ScoringScreen(
                viewModel = scoringViewModel,
                matchId = matchId,
                inningsId = inningsId,
                // Back to where the match was opened from: Home, Matches or a shared match.
                onNavigateBack = ::goBack,
                onOpenDashboard = { id -> navController.navigate("dashboard/$id") }
            )
        }
    }
    }
}

private class MainTab(val route: String, val label: String, val icon: ImageVector)

private val MainTabs = listOf(
    MainTab("home", "Home", Icons.Default.Home),
    MainTab("matchHistory", "Matches", Icons.Default.History),
    MainTab("stats", "Stats", Icons.Default.Leaderboard),
    MainTab("squads", "Teams", Icons.Default.Groups)
)

@Composable
private fun TabBar(current: String?, onOpen: (String) -> Unit) {
    val c = MaterialTheme.colorScheme
    NavigationBar(containerColor = c.surfaceContainer) {
        MainTabs.forEach { tab ->
            NavigationBarItem(
                selected = tab.route == current,
                onClick = { if (tab.route != current) onOpen(tab.route) },
                icon = { Icon(tab.icon, contentDescription = null) },
                label = { Text(tab.label) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = c.onPrimaryContainer, selectedTextColor = c.onSurface, indicatorColor = c.primaryContainer,
                    unselectedIconColor = c.onSurfaceVariant, unselectedTextColor = c.onSurfaceVariant
                )
            )
        }
    }
}
