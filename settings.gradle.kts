pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "KitapOCR"
include(":core")
// iPhone derlemesi Android SDK istemesin
if (System.getenv("KITAPOCR_IOS") == null) include(":app")
