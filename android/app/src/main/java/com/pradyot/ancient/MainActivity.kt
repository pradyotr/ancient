package com.pradyot.ancient

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache as CoilDiskCache
import coil.memory.MemoryCache
import com.pradyot.ancient.data.AppSettings
import com.pradyot.ancient.data.DiskCache
import com.pradyot.ancient.data.GameData
import com.pradyot.ancient.data.ReplayStore
import com.pradyot.ancient.data.VoicePlayer
import com.pradyot.ancient.ui.AdvancedStatsScreen
import com.pradyot.ancient.ui.AncientTheme
import com.pradyot.ancient.ui.HeroDetailScreen
import com.pradyot.ancient.ui.HeroesScreen
import com.pradyot.ancient.ui.TrendHeroScreen
import com.pradyot.ancient.ui.MatchDetailScreen
import com.pradyot.ancient.ui.MatchListScreen
import com.pradyot.ancient.ui.ProfileScreen
import com.pradyot.ancient.ui.ReplaysScreen
import com.pradyot.ancient.ui.SettingsScreen
import com.pradyot.ancient.ui.SetupScreen
import com.pradyot.ancient.ui.VoicelinesScreen
import com.pradyot.ancient.viewer.ReplayViewerScreen

class AncientApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        AppSettings.init(this)
        DiskCache.init(this)
        GameData.init()
        ReplayStore.init(this)
        VoicePlayer.init(this)
    }

    // Hero, item and avatar images are cached on disk.
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.2).build() }
        .diskCache { CoilDiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(200L * 1024 * 1024).build() }
        .respectCacheHeaders(false)
        .crossfade(150)
        .build()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            AncientTheme {
                if (AppSettings.isConfigured) MainNav() else SetupScreen()
            }
        }
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("profile", "Profile", Icons.Filled.AccountCircle),
    Tab("matches", "Matches", Icons.Filled.FormatListBulleted),
    Tab("heroes", "Heroes", Icons.Filled.Shield),
    Tab("replays", "Replays", Icons.Filled.SlowMotionVideo),
    Tab("settings", "Settings", Icons.Filled.Settings),
)

object Routes {
    fun match(id: Long) = "match/$id"
    fun hero(id: Int) = "hero/$id"
    fun heroMatches(id: Int) = "heromatches/$id"
    fun voicelines(name: String) = "voicelines/${android.net.Uri.encode(name)}"
    /** The replay viewer, opened a few seconds before game clock [t] if given. */
    fun viewer(id: Long, t: Double? = null) = if (t == null) "viewer/$id" else "viewer/$id?t=$t"
    fun advancedStats(account: Long) = "advstats/$account"
}

@Composable
private fun MainNav() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val account = AppSettings.accountID

    LaunchedEffect(Unit) { GameData.load() }

    Scaffold(
        bottomBar = {
            if (route?.startsWith("viewer") != true) {
                NavigationBar {
                    for (tab in tabs) {
                        val selected = entry?.destination?.hierarchy?.any { it.route == tab.route } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = { nav.switchTab(tab.route) },
                            icon = { Icon(tab.icon, null) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { pad ->
        val isViewer = route?.startsWith("viewer") == true
        Box(Modifier.fillMaxSize().then(if (isViewer) Modifier else Modifier.padding(pad))) {
            NavHost(nav, startDestination = "profile") {
                composable("profile") { ProfileScreen(nav, account) }
                composable("matches") { MatchListScreen(nav, account, null) }
                composable("heroes") { HeroesScreen(nav, account) }
                composable("replays") { ReplaysScreen(nav) }
                composable("settings") { SettingsScreen() }
                composable("match/{id}", listOf(navArgument("id") { type = NavType.LongType })) {
                    MatchDetailScreen(nav, it.arguments!!.getLong("id"))
                }
                composable("hero/{id}", listOf(navArgument("id") { type = NavType.IntType })) {
                    HeroDetailScreen(nav, it.arguments!!.getInt("id"), account)
                }
                composable("heromatches/{id}", listOf(navArgument("id") { type = NavType.IntType })) {
                    MatchListScreen(nav, account, it.arguments!!.getInt("id"))
                }
                composable("voicelines/{name}") {
                    VoicelinesScreen(nav, it.arguments?.getString("name").orEmpty())
                }
                composable(
                    "viewer/{id}?t={t}",
                    listOf(
                        navArgument("id") { type = NavType.LongType },
                        navArgument("t") { type = NavType.StringType; nullable = true; defaultValue = null },
                    ),
                ) {
                    val startAt = it.arguments?.getString("t")?.toDoubleOrNull()
                    ReplayViewerScreen(it.arguments!!.getLong("id"), startAt) { nav.popBackStack() }
                }
                composable("trendhero/{id}", listOf(navArgument("id") { type = NavType.IntType })) {
                    TrendHeroScreen(nav, it.arguments!!.getInt("id"))
                }
                composable("advstats/{id}", listOf(navArgument("id") { type = NavType.LongType })) {
                    AdvancedStatsScreen(nav, it.arguments!!.getLong("id"))
                }
            }
        }
    }
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

object BuildConfigInfo {
    fun versionName(context: android.content.Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "–"
}
