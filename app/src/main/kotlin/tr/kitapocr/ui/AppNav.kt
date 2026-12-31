package tr.kitapocr.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import tr.kitapocr.AppContainer

@Composable
fun AppNav(c: AppContainer, onTheme: (Int) -> Unit) {
    val nav = rememberNavController()
    NavHost(nav, startDestination = "library") {
        composable("library") { LibraryScreen(c, nav) }
        composable("book/{id}", listOf(navArgument("id") { type = NavType.LongType })) { LibraryBook(c, nav, it.arguments!!.getLong("id")) }
        composable("page/{id}", listOf(navArgument("id") { type = NavType.LongType })) { PageScreen(c, nav, it.arguments!!.getLong("id")) }
        composable("compare/{id}", listOf(navArgument("id") { type = NavType.LongType })) { CompareScreen(c, nav, it.arguments!!.getLong("id")) }
        composable("scan/{id}", listOf(navArgument("id") { type = NavType.LongType })) { ScanScreen(c, nav, it.arguments!!.getLong("id")) }
        composable("crop/{id}", listOf(navArgument("id") { type = NavType.LongType })) { CropScreen(c, nav, it.arguments!!.getLong("id")) }
        composable("edit/{id}", listOf(navArgument("id") { type = NavType.LongType })) { EditScreen(c, nav, it.arguments!!.getLong("id")) }
        composable("pdf?path={path}&name={name}", listOf(navArgument("path") { nullable = true; defaultValue = null }, navArgument("name") { nullable = true; defaultValue = null })) { PdfScreen(c, nav, it.arguments?.getString("path"), it.arguments?.getString("name")) }
        composable("epub") { EpubScreen(c, nav) }
        composable("settings") { SettingsScreen(c, nav, onTheme) }
        composable("licenses") { LicensesScreen(nav) }
    }
}
