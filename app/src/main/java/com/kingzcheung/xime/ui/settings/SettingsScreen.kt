package com.kingzcheung.xime.ui.settings

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.kingzcheung.xime.ui.common.menuSwipeBack

data class SettingsNavigationRequest(val route: String, val id: Int)

@Composable
fun SettingsScreen(
    initialRoute: String? = null,
    onThemeChanged: () -> Unit = {},
    onWizardBack: () -> Unit = {},
    navigationRequest: SettingsNavigationRequest? = null,
) {
    val navController = rememberNavController()
    val startDestination = if (initialRoute == "manage_dict") SettingsRoutes.Dictionary
    else if (initialRoute == "schema") SettingsRoutes.Schema
    else SettingsRoutes.Main

    // Shortcuts enter the existing settings graph with Main underneath, so Back
    // works exactly as it does when the page is opened from the settings home.
    LaunchedEffect(initialRoute) {
        val route = if (initialRoute == "model_management") SettingsRoutes.ModelLocal else initialRoute
        // 起始页已处理的几个之外，图里有的页面都可直接进（键盘菜单长按跳到对应设置）；不认识的留在首页。
        if (route != null && route !in setOf(SettingsRoutes.Main, "manage_dict", SettingsRoutes.Schema)) {
            runCatching { navController.navigate(route) { launchSingleTop = true } }
        }
    }

    LaunchedEffect(navigationRequest) {
        val request = navigationRequest ?: return@LaunchedEffect
        val destination = when (request.route) {
            "manage_dict" -> SettingsRoutes.Dictionary
            "model_management" -> SettingsRoutes.ModelLocal
            else -> request.route
        }
        if (destination == SettingsRoutes.Main) {
            // 冷启动直接进了方案、插件、词库时起始页不是首页：换成首页，不停在那一页。
            if (navController.graph.startDestinationRoute == SettingsRoutes.Main) {
                navController.popBackStack(navController.graph.startDestinationId, inclusive = false)
            } else runCatching {
                navController.navigate(SettingsRoutes.Main) {
                    popUpTo(navController.graph.id) { inclusive = true }
                    launchSingleTop = true
                }
            }
        } else if (navController.currentDestination?.route != destination) {
            runCatching {
                navController.navigate(destination) {
                    popUpTo(navController.graph.startDestinationId) { inclusive = false }
                    launchSingleTop = true
                }
            }
        }
    }
    
    val motion = rememberSettingsMotionEnabled()
    val entry by navController.currentBackStackEntryAsState()
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val context = androidx.compose.ui.platform.LocalContext.current
    // 说明里的「」指路：亮哪一项和搜索点开一样；已经在那一页就只滚过去高亮，不再压一层。
    val jump: (SettingsSearchEntry) -> Unit = { target ->
        SettingsSearchFocus.open(target)
        val current = navController.currentBackStackEntry
        if (target.target == SEARCH_TARGET_CUSTOM_LAYOUT) {
            context.startActivity(android.content.Intent(context, com.kingzcheung.xime.CustomLayoutActivity::class.java))
        } else if (!settingsPageMatches(current?.destination?.route, { current?.arguments?.getString(it) }, target.target)) {
            runCatching { navController.navigate(target.target) }
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalSettingsJump provides jump) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = Modifier.menuSwipeBack(entry, if (back != null && entry != null && entry?.destination?.route != SettingsRoutes.Main) {
            { if (back.hasEnabledCallbacks()) back.onBackPressed() }
        } else null),
        enterTransition = { if (motion) SettingsPageMotion.enter else EnterTransition.None },
        exitTransition = { if (motion) SettingsPageMotion.exit else ExitTransition.None },
        popEnterTransition = { if (motion) SettingsPageMotion.popEnter else EnterTransition.None },
        popExitTransition = { if (motion) SettingsPageMotion.popExit else ExitTransition.None },
    ) {
        composable(SettingsRoutes.Main) {
            androidx.compose.runtime.CompositionLocalProvider(LocalSettingsSearchAnchors provides false) {
                SettingsMainContent(
                    onNavigateToLanguages = { navController.navigate("languages") },
                    onNavigateToSchema = { navController.navigate(SettingsRoutes.Schema) },
                    onNavigateToMarket = { navController.navigate(SettingsRoutes.Market) },
                    onNavigateToTheme = { navController.navigate(SettingsRoutes.Theme) },
                    onNavigateToKeyEffect = { navController.navigate(SettingsRoutes.KeyEffect) },
                    onNavigateToLayoutDisplay = { navController.navigate(SettingsRoutes.LayoutDisplay) },
                    onNavigateToDictionary = { navController.navigate(SettingsRoutes.Dictionary) },
                    onNavigateToModelLocal = { navController.navigate(SettingsRoutes.ModelLocal) },
                    onNavigateToSmartPrediction = { navController.navigate(SettingsRoutes.SmartPrediction) },
                    onNavigateToAbout = { navController.navigate(SettingsRoutes.About) },
                    onNavigateToClipboard = { navController.navigate(SettingsRoutes.ClipboardPanel) },
                    onNavigateToBackup = { navController.navigate(SettingsRoutes.Backup) },
                    onNavigateToRoute = { navController.navigate(it) },
                )
            }
        }
        composable(SettingsRoutes.TypingStats) { TypingStatsScreen { navController.popBackStack() } }
        composable(SettingsRoutes.PersonalInputLearning) { PersonalInputLearningScreen { navController.popBackStack() } }
        composable(SettingsRoutes.PersonalTouchModel) { PersonalTouchModelScreen { navController.popBackStack() } }
        composable(SettingsRoutes.PersonalLanguageArchive) { PersonalLanguageArchiveScreen { navController.popBackStack() } }
        composable("languages") {
            LanguageSettingsContent(onBack = { navController.popBackStack() },
                onOpenSchemaResources = { navController.navigate(SettingsRoutes.Schema) },
                onImportSchema = { navController.navigate(SettingsRoutes.SchemaImport) },
                onOpenDoublePinyin = { navController.navigate(SettingsRoutes.DoublePinyin) },
                onOpenChineseInput = { navController.navigate(SettingsRoutes.ChineseInput) },
                onOpenEnglishInput = { navController.navigate(SettingsRoutes.EnglishInput) })
        }
        composable(SettingsRoutes.ChineseInput) { ChineseInputSettingsContent { navController.popBackStack() } }
        composable(SettingsRoutes.EnglishInput) { EnglishInputSettingsContent { navController.popBackStack() } }
        composable(SettingsRoutes.DoublePinyin) { DoublePinyinSettingsContent { navController.popBackStack() } }
        composable(SettingsRoutes.Schema) {
            val leaveSchema = {
                if (initialRoute == "schema") {
                    // 从键盘「方案管理」直接进来时起始页就是方案页，首页不在栈里：换成首页，不压在方案页上面。
                    // 以前 popUpTo(首页) 找不到首页，栈成了「方案 → 首页」，首页按返回又回到方案页，来回跳出不去（#491）。
                    navController.navigate(SettingsRoutes.Main) {
                        popUpTo(navController.graph.id) { inclusive = true }
                    }
                } else navController.popBackStack()
                onWizardBack()
            }
            BackHandler(enabled = initialRoute == "schema", onBack = leaveSchema)
            SchemaSettingsContent(
                onBack = leaveSchema,
                onNavigateToRimeFileBrowser = { navController.navigate(SettingsRoutes.RimeFileBrowser) },
            )
        }
        composable(SettingsRoutes.SchemaImport) {
            SchemaSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToRimeFileBrowser = { navController.navigate(SettingsRoutes.RimeFileBrowser) },
                startImport = true,
            )
        }
        composable(
            "${SettingsRoutes.Market}?tab={tab}",
            arguments = listOf(navArgument("tab") { type = NavType.IntType; defaultValue = 0 }),
        ) { entry ->
            MarketHubContent(
                initialTab = entry.arguments?.getInt("tab")?.coerceIn(0, 1) ?: 0,
                onBack = { navController.popBackStack() },
                onNavigateToDetail = { schemeId ->
                    navController.navigate("schema_market_detail/$schemeId")
                },
                onNavigateToModelDetail = { modelId ->
                    navController.navigate("model_market_detail/$modelId")
                },
                // 方案的已安装管理与「语言与方案 › 已安装的方案」是同一页，不再另开一份本地方案页。
                onNavigateToLocal = { navController.navigate(SettingsRoutes.Schema) },
                onNavigateToModelLocal = { navController.navigate(SettingsRoutes.ModelLocal) },
                onNavigateToLanguages = { navController.navigate("languages") },
            )
        }
        composable(SettingsRoutes.ModelLocal) {
            ModelLocalContent(
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = SettingsRoutes.SchemaMarketDetail,
            arguments = listOf(navArgument("schemeId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val schemeId = backStackEntry.arguments?.getString("schemeId") ?: return@composable
            MarketSchemeDetailContent(
                schemeId = schemeId,
                onBack = { navController.popBackStack() },
            )
        }
        composable(
            route = SettingsRoutes.ModelMarketDetail,
            arguments = listOf(navArgument("modelId") { type = NavType.StringType }),
        ) { backStackEntry ->
            val modelId = backStackEntry.arguments?.getString("modelId") ?: return@composable
            MarketModelDetailContent(
                modelId = modelId,
                onBack = { navController.popBackStack() },
            )
        }
        composable(SettingsRoutes.Theme) {
            ThemeSettingsContent(
                onBack = { navController.popBackStack() },
                onThemeChanged = onThemeChanged
            )
        }
        composable(SettingsRoutes.Performance) {
            PerformanceSettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.KeyEffect) {
            KeyEffectSettingsContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable("${SettingsRoutes.LayoutDisplay}?page={page}",
            arguments = listOf(navArgument("page") { type = NavType.StringType; nullable = true; defaultValue = null })) { entry ->
            LayoutDisplaySettingsContent(
                onBack = { navController.popBackStack() },
                onOpenLayout = { navController.navigate(it) },
                initialPage = entry.arguments?.getString("page"),
            )
        }
        LayoutInputCategory.entries.forEach { category ->
            composable(category.route) {
                LayoutInputSettingsContent(category, onBack = { navController.popBackStack() },
                    onNavigate = { navController.navigate(it) })
            }
        }
        composable(SettingsRoutes.SmartPrediction) {
            SmartPredictionSettingsContent(
                onBack = { navController.popBackStack() },
                onOpenTouchModel = { navController.navigate(SettingsRoutes.PersonalTouchModel) },
            )
        }
        composable(SettingsRoutes.AiAssistant) {
            AiAssistantSettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.Dictionary) {
            DictionarySettingsContent(
                onBack = { navController.popBackStack() },
                onCellDictionaries = { navController.navigate(SettingsRoutes.CellDictionaries) },
                onContribute = { navController.navigate(SettingsRoutes.DictContribute) }
            )
        }
        composable(SettingsRoutes.DictContribute) {
            DictContributeScreen(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.CellDictionaries) {
            CellDictionarySettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.RimeFileBrowser) {
            RimeFileBrowserContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.ClipboardPanel) {
            ClipboardPanelSettingsContent(
                onBack = { navController.popBackStack() },
                onNavigateToGroups = { navController.navigate(SettingsRoutes.ClipboardGroups) },
            )
        }
        composable(SettingsRoutes.ClipboardGroups) {
            ClipboardGroupSettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.KeyboardResize) {
            KeyboardPanelSettingsContent(com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Panel.RESIZE) { navController.popBackStack() }
        }
        composable(SettingsRoutes.ToolbarArrange) {
            KeyboardPanelSettingsContent(com.kingzcheung.xime.keyboard.KeyboardPanelLaunch.Panel.ARRANGE) { navController.popBackStack() }
        }
        composable(SettingsRoutes.Other) {
            OtherSettingsContent(onBack = { navController.popBackStack() }, onNavigateToRoute = { navController.navigate(it) })
        }
        composable(SettingsRoutes.Backup) {
            BackupSettingsContent(onBack = { navController.popBackStack() })
        }
        composable(SettingsRoutes.About) {
            AboutContent(
                onBack = { navController.popBackStack() },
                onNavigateToPrivacy = { navController.navigate(SettingsRoutes.Privacy) },
                onNavigateToLicenses = { navController.navigate(SettingsRoutes.Licenses) },
                onNavigateToCredits = { navController.navigate(SettingsRoutes.Credits) },
                onNavigateToLogViewer = { navController.navigate(SettingsRoutes.LogViewer) },
                onNavigateToStorageSpace = { navController.navigate(SettingsRoutes.StorageSpace) }
            )
        }
        composable(SettingsRoutes.StorageSpace) {
            StorageSpaceScreen(
                onBack = { navController.popBackStack() },
                onNavigateToModels = { navController.navigate(SettingsRoutes.ModelLocal) },
                onNavigateToPerformance = { navController.navigate(SettingsRoutes.Performance) }
            )
        }
        composable(SettingsRoutes.LogViewer) {
            LogViewerScreen(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Privacy) {
            PrivacyPolicyContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Licenses) {
            LicensesContent(
                onBack = { navController.popBackStack() }
            )
        }
        composable(SettingsRoutes.Credits) {
            CreditsContent(onBack = { navController.popBackStack() })
        }
    }
    }
}
