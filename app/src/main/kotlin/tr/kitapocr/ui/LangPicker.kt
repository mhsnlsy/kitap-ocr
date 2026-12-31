package tr.kitapocr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import tr.kitapocr.tx

/** Kitabın dili; null: otomatik (sayfaların metninden). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LangPicker(value: String?, onChange: (String?) -> Unit) {
    Column {
        Text(tx("Kitabın dili", "Book language", "Idioma del libro"), style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((v, l) in listOf(null to tx("Otomatik", "Automatic", "Automático"), "tr" to "Türkçe", "en" to "English", "es" to "Español")) FilterChip(value == v, { onChange(v) }, label = { Text(l) })
        }
    }
}
