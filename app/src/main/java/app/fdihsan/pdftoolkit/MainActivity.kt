@file:OptIn(ExperimentalMaterial3Api::class)

package app.fdihsan.pdftoolkit

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

enum class Screen(val title: String, val emoji: String, val desc: String) {
    PDF_TO_IMG("PDF → Gambar", "🖼️", "Ubah halaman PDF jadi PNG/JPG"),
    IMG_TO_PDF("Gambar → PDF", "📄", "Gabungkan gambar jadi satu PDF"),
    MERGE("Gabung PDF", "🔗", "Satukan beberapa PDF"),
    SPLIT("Pisah PDF", "✂️", "Pecah per halaman atau rentang"),
    COMPRESS("Kompres PDF", "🗜️", "Perkecil ukuran file"),
    LOCK("Kunci PDF", "🔒", "Pasang password"),
    UNLOCK("Buka Kunci PDF", "🔓", "Hapus password"),
    PAGES("Atur Halaman", "🔄", "Putar, hapus, urutkan"),
    HISTORY("Riwayat", "🕘", "Hasil sebelumnya")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PDFBoxResourceLoader.init(applicationContext)
        PdfEngine.cleanWork(applicationContext)
        setContent {
            AppTheme { App() }
        }
    }
}

@Composable
fun App() {
    var screen by remember { mutableStateOf<Screen?>(null) }
    BackHandler(enabled = screen != null) { screen = null }
    val back = { screen = null }
    when (screen) {
        null -> HomeScreen { screen = it }
        Screen.PDF_TO_IMG -> PdfToImagesScreen(back)
        Screen.IMG_TO_PDF -> ImagesToPdfScreen(back)
        Screen.MERGE -> MergeScreen(back)
        Screen.SPLIT -> SplitScreen(back)
        Screen.COMPRESS -> CompressScreen(back)
        Screen.LOCK -> LockScreen(back)
        Screen.UNLOCK -> UnlockScreen(back)
        Screen.PAGES -> PagesScreen(back)
        Screen.HISTORY -> HistoryScreen(back)
    }
}

@Composable
fun HomeScreen(onOpen: (Screen) -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text("PDF Toolkit") }) }) { pad ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(pad)
        ) {
            items(Screen.entries.toList()) { s ->
                Card(onClick = { onOpen(s) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(s.emoji, fontSize = 32.sp)
                        Text(s.title, fontWeight = FontWeight.Bold)
                        Text(s.desc, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item(span = { GridItemSpan(2) }) {
                Text(
                    "Semua proses berjalan offline di HP kamu. Hasil gambar masuk ke Galeri (album PDF Toolkit), " +
                        "hasil PDF masuk ke folder Download/PDF Toolkit.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
