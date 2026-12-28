plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}
// Metin ve görüntü işleme çekirdeği: Android (JVM) ve iPhone aynı kodu kullanır.
kotlin {
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    listOf(iosArm64(), iosSimulatorArm64(), iosX64()).forEach { t ->
        t.binaries.framework { baseName = "KitapCore"; isStatic = true; binaryOption("bundleId", "tr.kitapocr.core") }
    }
    sourceSets {
        commonMain.dependencies { api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3") }
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmMain.dependencies {
            implementation("com.google.zxing:core:3.5.3")
            // Çalışma zamanında Android'de onnxruntime-android sağlar; JVM testlerinde masaüstü sürümü kullanılır.
            compileOnly("com.microsoft.onnxruntime:onnxruntime:1.20.0")
        }
        jvmTest.dependencies { implementation(kotlin("test-junit")); implementation("com.microsoft.onnxruntime:onnxruntime:1.20.0") }
    }
}
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
tasks.named<Test>("jvmTest") {
    useJUnit()
    maxHeapSize = "2g"
    for (k in listOf("models", "spread", "tess", "out", "pages", "book", "photo")) systemProperty("kitapocr.$k", System.getenv("KITAPOCR_" + k.uppercase()) ?: "")
    testLogging { showStandardStreams = true }
}
tasks.register("test") { dependsOn("jvmTest") }
