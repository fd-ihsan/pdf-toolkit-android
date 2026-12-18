@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.fdihsan.pdftoolkit

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

// =====================================================================
// 1. PDF -> Gambar
// =====================================================================
@Composable
fun PdfToImagesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val op = rememberOp()
    var pdf by remember { mutableStateOf<PdfFile?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var allPages by remember { mutableStateOf(true) }
    var range by remember { mutableStateOf("") }
    var format by remember { mutableStateOf(ImgFormat.PNG) }
    var dpi by remember { mutableIntStateOf(150) }
    var jpgQ by remember { mutableFloatStateOf(90f) }
    val pick = rememberPdfPicker(
        onPicked = { pdf = it; err = null; op.reset() },
        onError = { err = it },
        onBusy = { loading = it }
    )

    ToolScaffold("PDF → Gambar", onBack) {
        PrimaryButton(if (pdf == null) "Pilih file PDF" else "Ganti file PDF", !loading) { pick() }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { ErrorText(it) }
        pdf?.let { p ->
            PdfCard(p)
            val selected: Set<Int>? = if (allPages) null else try {
                PdfEngine.parseGroups(range, p.pages).flatten().toSet()
            } catch (e: UserMessage) {
                emptySet()
            }
            PdfStrip(p, selected)
            if (p.locked) {
                ErrorText(LOCKED_MSG)
            } else {
                SectionTitle("Halaman")
                Text(
                    "${if (selected == null) p.pages else selected.size} dari ${p.pages} halaman akan dikonversi",
                    style = MaterialTheme.typography.bodySmall
                )
                OptionChips(listOf("Semua" to true, "Pilih halaman" to false), allPages) { allPages = it }
                if (!allPages) {
                    OutlinedTextField(
                        value = range,
                        onValueChange = { range = it },
                        label = { Text("Contoh: 1-3,5,8-10") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                SectionTitle("Format")
                OptionChips(listOf("PNG (tajam)" to ImgFormat.PNG, "JPG (ringan)" to ImgFormat.JPG), format) { format = it }
                if (format == ImgFormat.JPG) {
                    Text("Kualitas JPG: ${jpgQ.roundToInt()}%")
                    Slider(value = jpgQ, onValueChange = { jpgQ = it }, valueRange = 50f..100f)
                }
                SectionTitle("Resolusi")
                OptionChips(
                    listOf("Rendah 100" to 100, "Sedang 150" to 150, "Tinggi 200" to 200, "Sangat tinggi 300" to 300),
                    dpi
                ) { dpi = it }
                PrimaryButton("Konversi ke ${format.ext.uppercase()}", op.state !is OpState.Working) {
                    val all = allPages
                    val text = range
                    val fmt = format
                    val d = dpi
                    val q = jpgQ.roundToInt()
                    op.run("PDF → Gambar (${p.name})") { progress ->
                        val pages = if (all) (0 until p.pages).toList()
                        else PdfEngine.parseGroups(text, p.pages).flatten().distinct()
                        OpResult(PdfEngine.pdfToImages(ctx, p, pages, fmt, d, q, progress))
                    }
                }
            }
        }
        ResultPanel(op)
    }
}

// =====================================================================
// 2. Gambar -> PDF
// =====================================================================
@Composable
fun ImagesToPdfScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val op = rememberOp()
    var images by remember { mutableStateOf(listOf<Img>()) }
    var size by remember { mutableStateOf(PageSize.A4) }
    var quality by remember { mutableStateOf(Quality.HIGH) }
    var name by remember { mutableStateOf("Gambar_${Storage.stamp()}") }
    var previewImg by remember { mutableStateOf<Img?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val added = withContext(Dispatchers.IO) { uris.map { Img(it, PdfEngine.displayName(ctx, it)) } }
                images = images + added
                op.reset()
            }
        }
    }

    ToolScaffold("Gambar → PDF", onBack) {
        PrimaryButton(if (images.isEmpty()) "Pilih gambar" else "Tambah gambar") { picker.launch(arrayOf("image/*")) }
        previewImg?.let { img -> ImagePreview(img.uri, img.name) { previewImg = null } }
        if (images.isNotEmpty()) {
            SectionTitle("${images.size} gambar (urutan daftar = urutan halaman)")
            images.forEachIndexed { i, img ->
                ItemRow(
                    title = "${i + 1}. ${img.name}",
                    thumb = { UriThumb(img.uri, 64.dp) { previewImg = img } },
                    canUp = i > 0,
                    canDown = i < images.lastIndex,
                    onUp = { images = images.move(i, -1) },
                    onDown = { images = images.move(i, 1) },
                    onRemove = { images = images.filterIndexed { k, _ -> k != i } }
                )
            }
            SectionTitle("Ukuran halaman")
            OptionChips(listOf("A4" to PageSize.A4, "Ukuran asli gambar" to PageSize.ORIGINAL), size) { size = it }
            SectionTitle("Kualitas (makin rendah = file makin kecil)")
            OptionChips(Quality.entries.map { it.label to it }, quality) { quality = it }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nama file") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            PrimaryButton("Buat PDF", op.state !is OpState.Working) {
                val list = images.map { it.uri }
                val sz = size
                val q = quality.jpeg
                val nm = name
                op.run("Gambar → PDF") { progress ->
                    OpResult(listOf(PdfEngine.imagesToPdf(ctx, list, sz, q, nm, progress)))
                }
            }
        }
        ResultPanel(op)
    }
}

// =====================================================================
// 3. Gabung PDF
// =====================================================================
@Composable
fun MergeScreen(onBack: () -> Unit) {
    val op = rememberOp()
    val ctx = LocalContext.current.applicationContext
    var files by remember { mutableStateOf(listOf<PdfFile>()) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("Gabungan_${Storage.stamp()}") }
    val pick = rememberMultiPdfPicker(
        onPicked = { files = files + it; err = null; op.reset() },
        onError = { err = it },
        onBusy = { loading = it }
    )

    ToolScaffold("Gabung PDF", onBack) {
        PrimaryButton(if (files.isEmpty()) "Pilih file PDF" else "Tambah file PDF", !loading) { pick() }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { ErrorText(it) }
        if (files.isNotEmpty()) {
            SectionTitle("${files.size} file (urutan daftar = urutan gabungan)")
            files.forEachIndexed { i, f ->
                ItemRow(
                    title = "${i + 1}. ${f.name}",
                    thumb = { PdfFirstThumb(f) },
                    subtitle = if (f.locked) "🔒 Terkunci" else "${f.pages} halaman • ${fmtSize(f.size)}",
                    canUp = i > 0,
                    canDown = i < files.lastIndex,
                    onUp = { files = files.move(i, -1) },
                    onDown = { files = files.move(i, 1) },
                    onRemove = { files = files.filterIndexed { k, _ -> k != i } }
                )
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nama file hasil") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            PrimaryButton("Gabungkan", files.size >= 2 && op.state !is OpState.Working) {
                val list = files
                val nm = name
                op.run("Gabung PDF (${list.size} file)") { progress ->
                    OpResult(listOf(PdfEngine.merge(ctx, list, nm, progress)))
                }
            }
            if (files.size < 2) Text("Pilih minimal 2 file.", style = MaterialTheme.typography.bodySmall)
        }
        ResultPanel(op)
    }
}

// =====================================================================
// 4. Pisah PDF
// =====================================================================
@Composable
fun SplitScreen(onBack: () -> Unit) {
    val op = rememberOp()
    val ctx = LocalContext.current.applicationContext
    var pdf by remember { mutableStateOf<PdfFile?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(SplitMode.EACH) }
    var ranges by remember { mutableStateOf("") }
    var every by remember { mutableStateOf("5") }
    val pick = rememberPdfPicker(
        onPicked = { pdf = it; err = null; op.reset() },
        onError = { err = it },
        onBusy = { loading = it }
    )

    ToolScaffold("Pisah PDF", onBack) {
        PrimaryButton(if (pdf == null) "Pilih file PDF" else "Ganti file PDF", !loading) { pick() }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { ErrorText(it) }
        pdf?.let { p ->
            PdfCard(p)
            PdfStrip(p)
            if (p.locked) {
                ErrorText(LOCKED_MSG)
            } else {
                SectionTitle("Cara memisah")
                OptionChips(
                    listOf(
                        "Tiap halaman" to SplitMode.EACH,
                        "Per rentang" to SplitMode.RANGES,
                        "Tiap N halaman" to SplitMode.EVERY_N
                    ),
                    mode
                ) { mode = it }
                when (mode) {
                    SplitMode.EACH -> Text("Setiap halaman jadi 1 file PDF.", style = MaterialTheme.typography.bodySmall)
                    SplitMode.RANGES -> {
                        OutlinedTextField(
                            value = ranges,
                            onValueChange = { ranges = it },
                            label = { Text("Contoh: 1-3, 4-6, 7") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("Tiap rentang (dipisah koma) jadi 1 file.", style = MaterialTheme.typography.bodySmall)
                    }
                    SplitMode.EVERY_N -> OutlinedTextField(
                        value = every,
                        onValueChange = { every = it.filter { c -> c.isDigit() }.take(4) },
                        label = { Text("Jumlah halaman per file") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                PrimaryButton("Pisahkan", op.state !is OpState.Working) {
                    val m = mode
                    val r = ranges
                    val n = every.toIntOrNull() ?: 0
                    op.run("Pisah PDF (${p.name})") { progress ->
                        val groups: List<List<Int>> = when (m) {
                            SplitMode.EACH -> (0 until p.pages).map { listOf(it) }
                            SplitMode.RANGES -> PdfEngine.parseGroups(r, p.pages)
                            SplitMode.EVERY_N -> {
                                if (n < 1) throw UserMessage("Isi jumlah halaman per file (minimal 1)")
                                (0 until p.pages).toList().chunked(n)
                            }
                        }
                        if (groups.size > 200) throw UserMessage("Terlalu banyak file (${groups.size}). Maksimal 200.")
                        OpResult(PdfEngine.split(ctx, p, groups, progress))
                    }
                }
            }
        }
        ResultPanel(op)
    }
}

// =====================================================================
// 5. Kompres PDF
// =====================================================================
@Composable
fun CompressScreen(onBack: () -> Unit) {
    val op = rememberOp()
    val ctx = LocalContext.current.applicationContext
    var pdf by remember { mutableStateOf<PdfFile?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf(Level.MEDIUM) }
    val pick = rememberPdfPicker(
        onPicked = { pdf = it; err = null; op.reset() },
        onError = { err = it },
        onBusy = { loading = it }
    )

    ToolScaffold("Kompres PDF", onBack) {
        PrimaryButton(if (pdf == null) "Pilih file PDF" else "Ganti file PDF", !loading) { pick() }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { ErrorText(it) }
        pdf?.let { p ->
            PdfCard(p)
            PdfStrip(p)
            if (p.locked) {
                ErrorText(LOCKED_MSG)
            } else {
                SectionTitle("Tingkat kompresi")
                OptionChips(Level.entries.map { it.label to it }, level) { level = it }
                Text(
                    "Gambar di dalam PDF dikecilkan. Teks tetap tajam dan bisa dipilih. " +
                        "Paling efektif untuk PDF hasil scan/foto.",
                    style = MaterialTheme.typography.bodySmall
                )
                PrimaryButton("Kompres", op.state !is OpState.Working) {
                    val lv = level
                    op.run("Kompres PDF (${p.name})") { progress -> PdfEngine.compress(ctx, p, lv, progress) }
                }
            }
        }
        ResultPanel(op)
    }
}

// =====================================================================
// 6. Kunci PDF
// =====================================================================
@Composable
fun LockScreen(onBack: () -> Unit) {
    val op = rememberOp()
    val ctx = LocalContext.current.applicationContext
    var pdf by remember { mutableStateOf<PdfFile?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    val pick = rememberPdfPicker(
        onPicked = { pdf = it; err = null; op.reset() },
        onError = { err = it },
        onBusy = { loading = it }
    )

    ToolScaffold("Kunci PDF", onBack) {
        PrimaryButton(if (pdf == null) "Pilih file PDF" else "Ganti file PDF", !loading) { pick() }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { ErrorText(it) }
        pdf?.let { p ->
            PdfCard(p)
            PdfStrip(p)
            if (p.locked) {
                ErrorText("PDF ini sudah terkunci.")
            } else {
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pass2,
                    onValueChange = { pass2 = it },
                    label = { Text("Ulangi password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth()
                )
                if (pass.isNotEmpty() && pass2.isNotEmpty() && pass != pass2) ErrorText("Password tidak sama")
                Text(
                    "Jangan sampai lupa password. File yang terkunci tidak bisa dibuka tanpa password.",
                    style = MaterialTheme.typography.bodySmall
                )
                PrimaryButton(
                    "Kunci PDF",
                    pass.isNotEmpty() && pass == pass2 && op.state !is OpState.Working
                ) {
                    val pw = pass
                    op.run("Kunci PDF (${p.name})") { _ -> OpResult(listOf(PdfSecurity.lock(ctx, p, pw))) }
                }
            }
        }
        ResultPanel(op)
    }
}

// =====================================================================
// 7. Buka Kunci PDF
// =====================================================================
@Composable
fun UnlockScreen(onBack: () -> Unit) {
    val op = rememberOp()
    val ctx = LocalContext.current.applicationContext
    var pdf by remember { mutableStateOf<PdfFile?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }
    val pick = rememberPdfPicker(
        onPicked = { pdf = it; err = null; op.reset() },
        onError = { err = it },
        onBusy = { loading = it }
    )

    ToolScaffold("Buka Kunci PDF", onBack) {
        PrimaryButton(if (pdf == null) "Pilih file PDF" else "Ganti file PDF", !loading) { pick() }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { ErrorText(it) }
        pdf?.let { p ->
            PdfCard(p)
            PdfStrip(p)
            OutlinedTextField(
                value = pass,
                onValueChange = { pass = it },
                label = { Text(if (p.locked) "Password PDF" else "Password (kosongkan jika tidak ada)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "Hasilnya salinan PDF tanpa password dan tanpa batasan (misalnya larangan cetak/salin). " +
                    "Hanya untuk file milikmu sendiri.",
                style = MaterialTheme.typography.bodySmall
            )
            PrimaryButton("Buka Kunci", op.state !is OpState.Working) {
                val pw = pass
                op.run("Buka Kunci PDF (${p.name})") { _ -> OpResult(listOf(PdfSecurity.unlock(ctx, p, pw))) }
            }
        }
        ResultPanel(op)
    }
}

// =====================================================================
// 8. Atur Halaman (putar / hapus / urutkan)
// =====================================================================
@Composable
fun PagesScreen(onBack: () -> Unit) {
    val op = rememberOp()
    val ctx = LocalContext.current.applicationContext
    var pdf by remember { mutableStateOf<PdfFile?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var items by remember { mutableStateOf(listOf<PageItem>()) }
    val pick = rememberPdfPicker(
        onPicked = { p ->
            pdf = p
            err = null
            op.reset()
            items = if (p.locked) emptyList() else (0 until p.pages).map { PageItem(it) }
        },
        onError = { err = it },
        onBusy = { loading = it }
    )

    ToolScaffold("Atur Halaman", onBack, scroll = false) {
        PrimaryButton(if (pdf == null) "Pilih file PDF" else "Ganti file PDF", !loading) { pick() }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { ErrorText(it) }
        val p = pdf
        if (p != null) {
            if (p.locked) {
                ErrorText(LOCKED_MSG)
            } else {
                val loader = remember(p.file) { ThumbLoader(p.file) }
                DisposableEffect(loader) { onDispose { loader.close() } }
                var previewIdx by remember(p.file) { mutableStateOf<Int?>(null) }
                previewIdx?.let { pi -> PdfPagePreview(loader, pi, p.pages) { previewIdx = null } }
                val active = items.count { !it.deleted }
                Text(
                    "${p.name} • $active dari ${items.size} halaman dipakai",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LazyColumn(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(items, key = { _, it -> it.index }) { pos, item ->
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                PageThumb(loader, item.index, item.rot, item.deleted) { previewIdx = item.index }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Halaman ${item.index + 1}", fontWeight = FontWeight.Bold)
                                    Text(
                                        when {
                                            item.deleted -> "Akan dihapus"
                                            item.rot != 0 -> "Diputar ${item.rot}°"
                                            else -> "Posisi ${pos + 1}"
                                        },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = { items = items.move(pos, -1) },
                                            enabled = pos > 0,
                                            modifier = Modifier.size(40.dp)
                                        ) { Text("▲") }
                                        IconButton(
                                            onClick = { items = items.move(pos, 1) },
                                            enabled = pos < items.lastIndex,
                                            modifier = Modifier.size(40.dp)
                                        ) { Text("▼") }
                                        IconButton(
                                            onClick = {
                                                items = items.mapIndexed { k, it ->
                                                    if (k == pos) it.copy(rot = (it.rot + 90) % 360) else it
                                                }
                                            },
                                            enabled = !item.deleted,
                                            modifier = Modifier.size(40.dp)
                                        ) { Text("↻") }
                                        IconButton(
                                            onClick = {
                                                items = items.mapIndexed { k, it ->
                                                    if (k == pos) it.copy(deleted = !it.deleted) else it
                                                }
                                            },
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            if (item.deleted) Text("↩") else Icon(Icons.Filled.Delete, contentDescription = "Hapus")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                PrimaryButton("Simpan PDF ($active halaman)", active > 0 && op.state !is OpState.Working) {
                    val edits = items.filter { !it.deleted }.map { PageEdit(it.index, it.rot) }
                    op.run("Atur Halaman (${p.name})") { progress ->
                        OpResult(listOf(PdfEngine.editPages(ctx, p, edits, progress)))
                    }
                }
            }
        }
        ResultPanel(op)
    }
}

// =====================================================================
// 9. Riwayat
// =====================================================================
@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var entries by remember { mutableStateOf(History.load(ctx)) }
    val df = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    ToolScaffold("Riwayat", onBack) {
        if (entries.isEmpty()) {
            Text("Belum ada riwayat.")
        } else {
            TextButton(onClick = { History.clear(ctx); entries = emptyList() }) {
                Text("Bersihkan daftar riwayat (file hasil tidak dihapus)")
            }
            entries.forEach { e ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(e.title, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${df.format(Date(e.time))} • ${e.files.size} file",
                            style = MaterialTheme.typography.bodySmall
                        )
                        e.files.take(10).forEach { f ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(f.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                TextButton(onClick = { Share.open(ctx, f) }) { Text("Buka") }
                            }
                        }
                        if (e.files.size > 10) Text("+${e.files.size - 10} file lainnya", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { Share.share(ctx, e.files) }) { Text("Bagikan semua") }
                    }
                }
            }
        }
    }
}
