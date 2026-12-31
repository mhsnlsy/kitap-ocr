import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// ------------------------------------------------------------------ model ve native kaynak indirme
// Büyük ikili dosyalar depoda tutulmaz; derleme sırasında doğrulanmış (SHA-256) olarak indirilir.
val cacheDir = layout.buildDirectory.dir("downloads").get().asFile
val modelsOut = layout.buildDirectory.dir("generated/models").get().asFile
val nativeOut = layout.buildDirectory.dir("native-src").get().asFile

fun sha256(f: File): String = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

fun download(url: String, dest: File, sha: String) {
    if (dest.exists() && sha256(dest) == sha) return
    dest.parentFile.mkdirs()
    URI(url).toURL().openStream().use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
    check(sha256(dest) == sha) { "SHA-256 uyuşmuyor: $url" }
}

val fetchModels by tasks.registering {
    outputs.dir(modelsOut)
    doLast {
        modelsOut.mkdirs()
        val wheel = File(cacheDir, "rapidocr-3.10.1-py3-none-any.whl")
        download(
            "https://files.pythonhosted.org/packages/95/6b/9867b4316ef83931a631470c9a79145a4f1206866085363b012b7bf58c75/rapidocr-3.10.1-py3-none-any.whl",
            wheel, "2ee479ab844a802aaffb22b8dd3ae05b5a5f73094578cfdd533c16bf8431a31d"
        )
        val want = mapOf(
            "rapidocr/models/PP-OCRv6_det_small.onnx" to ("paddle_det.onnx" to "090f04abcd9d9a7498bc4ebf677e4cb9bdce1fe4197ddb7e529f1ef44e1ff94f"),
            "rapidocr/models/PP-OCRv6_rec_small.onnx" to ("paddle_rec.onnx" to "6f327246b50388f3c176ae304bd95767ea6dc0c9ae92153ef8cbe210b3c14884"),
        )
        ZipInputStream(wheel.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                want[e.name]?.let { (name, sha) ->
                    val out = File(modelsOut, name)
                    out.outputStream().use { z.copyTo(it) }
                    check(sha256(out) == sha) { "Model SHA-256 uyuşmuyor: $name" }
                }
                e = z.nextEntry
            }
        }
        download("https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/main/tur.traineddata",
            File(modelsOut, "tessdata_best/tur.traineddata"), "e0c3338dc17503dc7d335a507c9ae01b2b46cfd07561171e1e1ac55d85e8e438")
        download("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/tur.traineddata",
            File(modelsOut, "tessdata_fast/tur.traineddata"), "7393381111e1152420fc4092cb44eef4237580d21b92bf30d7d221aad192c6b7")
        download("https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/main/eng.traineddata",
            File(modelsOut, "tessdata_best/eng.traineddata"), "8280aed0782fe27257a68ea10fe7ef324ca0f8d85bd2fd145d1c2b560bcb66ba")
        download("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/eng.traineddata",
            File(modelsOut, "tessdata_fast/eng.traineddata"), "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2")
        download("https://raw.githubusercontent.com/tesseract-ocr/tessdata_best/main/spa.traineddata",
            File(modelsOut, "tessdata_best/spa.traineddata"), "e2c1ffdad8b30f26c45d4017a9183d3a7f9aa69e59918be4f88b126fac99ab2c")
        download("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/spa.traineddata",
            File(modelsOut, "tessdata_fast/spa.traineddata"), "6f2e04d02774a18f01bed44b1111f2cd7f3ba7ac9dc4373cd3f898a40ea6b464")
    }
}

val fetchNativeSources by tasks.registering {
    outputs.dir(nativeOut)
    doLast {
        val tess = File(cacheDir, "tesseract_5.5.0.orig.tar.gz")
        val lept = File(cacheDir, "leptonlib_1.84.1.orig.tar.gz")
        download("http://archive.ubuntu.com/ubuntu/pool/universe/t/tesseract/tesseract_5.5.0.orig.tar.gz", tess,
            "f2fb34ca035b6d087a42875a35a7a5c4155fa9979c6132365b1e5a28ebc3fc11")
        download("http://archive.ubuntu.com/ubuntu/pool/universe/l/leptonlib/leptonlib_1.84.1.orig.tar.gz", lept,
            "2b3e1254b1cca381e77c819b59ca99774ff43530209b9aeb511e1d46588a64f6")
        if (!File(nativeOut, "tesseract-5.5.0/include/tesseract/baseapi.h").exists()) {
            nativeOut.mkdirs()
            copy { from(tarTree(resources.gzip(tess))); into(nativeOut) }
            copy { from(tarTree(resources.gzip(lept))); into(nativeOut) }
        }
    }
}

android {
    namespace = "tr.kitapocr"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "tr.kitapocr.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 21
        versionCode = 22
        versionName = "1.12.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf(System.getenv("KITAPOCR_ABI") ?: "arm64-v8a") } // Galaxy S21 FE (Snapdragon 888 / Exynos 2100) 64 bit ARM
        externalNativeBuild {
            cmake {
                arguments += listOf("-DNATIVE_SRC=${nativeOut.absolutePath}", "-DANDROID_STL=c++_static")
            }
        }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }

    signingConfigs {
        create("release") {
            val ks = System.getenv("KITAPOCR_KEYSTORE")
            if (ks != null && File(ks).exists()) {
                storeFile = File(ks)
                storePassword = System.getenv("KITAPOCR_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KITAPOCR_KEY_ALIAS") ?: "kitapocr"
                keyPassword = System.getenv("KITAPOCR_KEY_PASSWORD") ?: System.getenv("KITAPOCR_KEYSTORE_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    androidResources { noCompress += listOf("onnx", "traineddata") }
    sourceSets["main"].assets.srcDir(modelsOut)
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    testOptions { unitTests { isIncludeAndroidResources = true } }
    lint { checkReleaseBuilds = false; abortOnError = false }
}

tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach { dependsOn(fetchModels) }
tasks.matching { it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake") }.configureEach { dependsOn(fetchNativeSources) }

val robolectricRuntime: Configuration by configurations.creating { isTransitive = false }
val robolectricJars by tasks.registering(Copy::class) { from(robolectricRuntime); into(layout.buildDirectory.dir("robolectric")) }
tasks.withType<Test>().configureEach {
    dependsOn(robolectricJars)
    maxHeapSize = "2g"
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric").get().asFile.absolutePath)
}

dependencies {
    implementation(project(":core"))
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    androidTestImplementation(kotlin("test"))
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
    // Robolectric'in Android çalışma zamanı da Gradle deposundan gelir; test sırasında ağ gerekmez
    robolectricRuntime("org.robolectric:android-all-instrumented:15-robolectric-12650502-i7")
}
