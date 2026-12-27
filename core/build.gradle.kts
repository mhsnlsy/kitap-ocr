plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.google.zxing:core:3.5.3")
    // Çalışma zamanında Android'de onnxruntime-android sağlar; JVM testlerinde masaüstü sürümü kullanılır.
    compileOnly("com.microsoft.onnxruntime:onnxruntime:1.20.0")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.20.0")
    testImplementation(kotlin("test"))
}
tasks.test {
    useJUnit()
    maxHeapSize = "2g"
    systemProperty("kitapocr.models", System.getenv("KITAPOCR_MODELS") ?: "")
    systemProperty("kitapocr.spread", System.getenv("KITAPOCR_SPREAD") ?: "")
    systemProperty("kitapocr.tess", System.getenv("KITAPOCR_TESS") ?: "")
    systemProperty("kitapocr.out", System.getenv("KITAPOCR_OUT") ?: "")
    systemProperty("kitapocr.pages", System.getenv("KITAPOCR_PAGES") ?: "")
    testLogging { showStandardStreams = true }
}
