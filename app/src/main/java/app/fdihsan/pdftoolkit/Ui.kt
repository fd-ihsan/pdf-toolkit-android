@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.fdihsan.pdftoolkit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

// ---------- Tema ----------

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = if (Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else {
        if (dark) darkColorScheme() else lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

// ---------- Status operasi ----------

sealed interface OpState {
    data object Idle : OpState
    class Working(val fraction: Float, val msg: String) : OpState
    class Done(val files: List<Saved>, val note: String?) : OpState
    class Error(val msg: String) : OpState
}

class Op(private val ctx: Context, private val scope: CoroutineScope) {
    var state by mutableStateOf<OpState>(OpState.Idle)
        private set

    fun reset() {
        if (state !is OpState.Working) state = OpState.Idle
    }

    fun run(title: String, block: (Progress) -> OpResult) {
        if (state is OpState.Working) return
        state = OpState.Working(0f, "Memulai…")
        scope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    block { done, total, msg ->
                        state = OpState.Working(if (total > 0) done.toFloat() / total else 0f, msg)
                    }
                }
                History.add(ctx, title, res.files)
                state = OpState.Done(res.files, res.note)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                state = OpState.Error(friendly(e))
            }
        }
    }
}

@Composable
fun rememberOp(): Op {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    return remember { Op(ctx, scope) }
}

// ---------- Komponen umum ----------

@Composable
fun ToolScaffold(
    title: String,
    onBack: () -> Unit,
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Kembali")
                    }
                }
            )
        }
    ) { pad ->
        val base = Modifier.padding(pad).fillMaxSize()
        val mod = if (scroll) base.verticalScroll(rememberScrollState()) else base
        Column(
            modifier = mod.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
}

@Composable
fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(text) }
}

@Composable
fun ErrorText(msg: String) {
    Text("⚠️ $msg", color = MaterialTheme.colorScheme.error)
}

@Composable
fun <T> OptionChips(options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (label, value) ->
            FilterChip(
                selected = selected == value,
                onClick = { onSelect(value) },
                label = { Text(label) }
            )
        }
    }
}

@Composable
fun PdfCard(p: PdfFile) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("📄 ${p.name}", fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                if (p.locked) "🔒 Terkunci • ${fmtSize(p.size)}" else "${p.pages} halaman • ${fmtSize(p.size)}",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
fun ItemRow(
    title: String,
    subtitle: String? = null,
    thumb: (@Composable () -> Unit)? = null,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit
) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (thumb != null) thumb()
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = onUp, enabled = canUp, modifier = Modifier.size(40.dp)) {
                Text("▲")
            }
            IconButton(onClick = onDown, enabled = canDown, modifier = Modifier.size(40.dp)) {
                Text("▼")
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Filled.Delete, contentDescription = "Hapus")
            }
        }
    }
}

@Composable
fun ResultPanel(op: Op) {
    val ctx = LocalContext.current
    when (val s = op.state) {
        OpState.Idle -> {}
        is OpState.Working -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(s.msg)
                LinearProgressIndicator(
                    progress = { s.fraction },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
            }
        }
        is OpState.Error -> Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
        ) {
            Text("⚠️ ${s.msg}", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
        }
        is OpState.Done -> Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("✅ Selesai — ${s.files.size} file", fontWeight = FontWeight.Bold)
                if (s.note != null) Text(s.note)
                val where = if (s.files.firstOrNull()?.mime?.startsWith("image") == true) {
                    "Galeri › album \"PDF Toolkit\" (Pictures/PDF Toolkit)"
                } else {
                    "Folder Download/PDF Toolkit"
                }
                Text("Tersimpan di: $where", style = MaterialTheme.typography.bodySmall)
                s.files.take(15).forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            f.name,
                            Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        TextButton(onClick = { Share.open(ctx, f) }) { Text("Buka") }
                    }
                }
                if (s.files.size > 15) {
                    Text("+${s.files.size - 15} file lainnya (lihat menu Riwayat)", style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = { Share.share(ctx, s.files) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Bagikan semua")
                }
            }
        }
    }
}

// ---------- Pemilih file ----------

@Composable
fun rememberPdfPicker(
    onPicked: (PdfFile) -> Unit,
    onError: (String) -> Unit,
    onBusy: (Boolean) -> Unit
): () -> Unit {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                onBusy(true)
                try {
                    val p = withContext(Dispatchers.IO) { PdfEngine.inspect(ctx, uri) }
                    onPicked(p)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    onError(friendly(e))
                } finally {
                    onBusy(false)
                }
            }
        }
    }
    return { launcher.launch(arrayOf("application/pdf")) }
}

@Composable
fun rememberMultiPdfPicker(
    onPicked: (List<PdfFile>) -> Unit,
    onError: (String) -> Unit,
    onBusy: (Boolean) -> Unit
): () -> Unit {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                onBusy(true)
                try {
                    val list = withContext(Dispatchers.IO) { uris.map { PdfEngine.inspect(ctx, it) } }
                    onPicked(list)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    onError(friendly(e))
                } finally {
                    onBusy(false)
                }
            }
        }
    }
    return { launcher.launch(arrayOf("application/pdf")) }
}

// ---------- Thumbnail ----------

@Composable
fun UriThumb(uri: Uri) {
    val ctx = LocalContext.current.applicationContext
    val bmp by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            try {
                ctx.contentResolver.loadThumbnail(uri, Size(160, 160), null)
            } catch (e: Throwable) {
                null
            }
        }
    }
    Box(
        Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text("🖼️")
        }
    }
}

/** Merender thumbnail halaman PDF satu per satu (PdfRenderer hanya boleh buka 1 halaman sekaligus). */
class ThumbLoader(file: File) {
    private val fd: ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    private val cache = LruCache<Int, Bitmap>(30)
    private val lock = Any()
    private var closed = false

    suspend fun get(index: Int): Bitmap? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (closed) null else (cache.get(index) ?: renderOne(index))
        }
    }

    private fun renderOne(index: Int): Bitmap? {
        return try {
            renderer.openPage(index).use { p ->
                val w = 360
                val h = max(1, (w.toFloat() * p.height / p.width).roundToInt())
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                b.eraseColor(android.graphics.Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                cache.put(index, b)
                b
            }
        } catch (e: Throwable) {
            null
        }
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            try {
                renderer.close()
                fd.close()
            } catch (ignored: Throwable) {
            }
        }
    }
}

@Composable
fun PageThumb(loader: ThumbLoader, index: Int, rot: Int, dim: Boolean) {
    val bmp by produceState<Bitmap?>(null, loader, index) { value = loader.get(index) }
    Box(
        Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().rotate(rot.toFloat()).alpha(if (dim) 0.35f else 1f)
            )
        } else {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}
