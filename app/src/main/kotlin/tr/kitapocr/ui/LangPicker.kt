package tr.kitapocr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import tr.kitapocr.tx

/** Kitabın dili; null: otomatik (sayfaların metninden). */
@Composable
fun LangPicker(value: String?, onChange: (String?) -> Unit) {
    Column {
        Text(tx("Kitabın dili", "Book language"), style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((v, l) in listOf(null to tx("Otomatik", "Automatic"), "tr" to "Türkçe", "en" to "English")) FilterChip(value == v, { onChange(v) }, label = { Text(l) })
        }
    }
}
