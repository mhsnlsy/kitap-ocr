package tr.kitapocr.ui

import tr.kitapocr.tx
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController

private val LICENSES = listOf(
    "Tesseract OCR 5.5.0" to "Apache License 2.0 — https://github.com/tesseract-ocr/tesseract",
    "Leptonica 1.84.1" to "BSD 2-Clause — http://www.leptonica.org",
    "tessdata_best / tessdata_fast (tur, eng)" to "Apache License 2.0 — https://github.com/tesseract-ocr/tessdata_best",
    tx("PaddleOCR PP-OCRv6 modelleri (RapidOCR ONNX dönüşümü)", "PaddleOCR PP-OCRv6 models (RapidOCR ONNX conversion)", "Modelos PaddleOCR PP-OCRv6 (conversión ONNX de RapidOCR)") to "Apache License 2.0 — https://github.com/PaddlePaddle/PaddleOCR , https://github.com/RapidAI/RapidOCR",
    tx("ZXing core 3.5.3 (barkod/ISBN okuma)", "ZXing core 3.5.3 (barcode/ISBN reading)", "ZXing core 3.5.3 (lectura de códigos de barras/ISBN)") to "Apache License 2.0 — https://github.com/zxing/zxing",
    "PdfBox-Android 2.0.27 (Apache PDFBox)" to "Apache License 2.0 — https://github.com/TomRoush/PdfBox-Android",
    "Bouncy Castle" to "MIT — https://www.bouncycastle.org",
    "ONNX Runtime" to "MIT License — https://github.com/microsoft/onnxruntime",
    "AndroidX (Compose, Room, WorkManager, Navigation, ExifInterface, Core)" to "Apache License 2.0 — https://developer.android.com/jetpack",
    "Material 3" to "Apache License 2.0",
    "Kotlin, kotlinx.coroutines, kotlinx.serialization" to "Apache License 2.0 — https://kotlinlang.org",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(nav: NavController) {
    Scaffold(topBar = { TopAppBar(title = { Text(tx("Açık kaynak lisansları", "Open-source licences", "Licencias de código abierto")) }, navigationIcon = { IconButton({ nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tx("Geri", "Back", "Atrás")) } }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            LICENSES.forEach { (n, l) -> Text(n, style = MaterialTheme.typography.titleSmall); Text(l, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 12.dp)) }
            Text(tx("Tam metinler için depodaki THIRD_PARTY_LICENSES.md dosyasına bakın.", "Full texts are in THIRD_PARTY_LICENSES.md in the project repository.", "Los textos completos están en THIRD_PARTY_LICENSES.md, en el repositorio del proyecto."), style = MaterialTheme.typography.bodySmall)
        }
    }
}
