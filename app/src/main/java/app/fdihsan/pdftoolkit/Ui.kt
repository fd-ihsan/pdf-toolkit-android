@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.fdihsan.pdftoolkit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.graphics.ImageDecoder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

// ---------- Thumbnail & pratinjau ----------

/** Merender halaman PDF satu per satu (PdfRenderer hanya boleh membuka 1 halaman sekaligus). */
class ThumbLoader(file: File) {
    private val fd: ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(fd)
    private val cache = LruCache<Int, Bitmap>(40)
    private val lock = Any()
    private var closed = false

    suspend fun get(index: Int): Bitmap? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (closed) {
                null
            } else {
                val hit = cache.get(index)
                if (hit != null) {
                    hit
                } else {
                    val b = render(index, 360)
                    if (b != null) cache.put(index, b)
                    b
                }
            }
        }
    }

    suspend fun getLarge(index: Int): Bitmap? = withContext(Dispatchers.IO) {
        synchronized(lock) { if (closed) null else render(index, 1200) }
    }

    private fun render(index: Int, w: Int): Bitmap? {
        return try {
            renderer.openPage(index).use { p ->
                val h = max(1, (w.toFloat() * p.height / p.width).roundToInt())
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                b.eraseColor(android.graphics.Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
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
fun PageThumb(
    loader: ThumbLoader,
    index: Int,
    rot: Int,
    dim: Boolean,
    size: Dp = 96.dp,
    onClick: (() -> Unit)? = null
) {
    val bmp by produceState<Bitmap?>(null, loader, index) { value = loader.get(index) }
    val click = if (onClick != null) Modifier.clickable { onClick() } else Modifier
    Box(
        Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).then(click),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().rotate(rot.toFloat()).alpha(if (dim) 0.3f else 1f)
            )
        } else {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
fun UriThumb(uri: Uri, size: Dp = 56.dp, onClick: (() -> Unit)? = null) {
    val ctx = LocalContext.current.applicationContext
    val bmp by produceState<Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            try {
                ctx.contentResolver.loadThumbnail(uri, Size(300, 300), null)
            } catch (e: Throwable) {
                null
            }
        }
    }
    val click = if (onClick != null) Modifier.clickable { onClick() } else Modifier
    Box(
        Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant).then(click),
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

/** Thumbnail halaman pertama sebuah PDF (dipakai di daftar Gabung PDF). Ketuk untuk pratinjau. */
@Composable
fun PdfFirstThumb(p: PdfFile) {
    if (p.locked || p.pages <= 0) {
        Box(
            Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) { Text("🔒") }
    } else {
        val loader = remember(p.file) { ThumbLoader(p.file) }
        DisposableEffect(loader) { onDispose { loader.close() } }
        var show by remember(p.file) { mutableStateOf(false) }
        PageThumb(loader, 0, 0, false, size = 64.dp) { show = true }
        if (show) PdfPagePreview(loader, 0, p.pages) { show = false }
    }
}

/** Deretan thumbnail semua halaman PDF. Ketuk halaman untuk memperbesar. */
@Composable
fun PdfStrip(p: PdfFile, selected: Set<Int>? = null) {
    if (!p.locked && p.pages > 0) {
        val loader = remember(p.file) { ThumbLoader(p.file) }
        DisposableEffect(loader) { onDispose { loader.close() } }
        var preview by remember(p.file) { mutableStateOf<Int?>(null) }
        Text("Pratinjau (ketuk untuk memperbesar)", style = MaterialTheme.typography.bodySmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(p.pages) { i ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PageThumb(loader, i, 0, selected != null && i !in selected, size = 96.dp) { preview = i }
                    Text("${i + 1}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        val pv = preview
        if (pv != null) PdfPagePreview(loader, pv, p.pages) { preview = null }
    }
}

@Composable
fun PdfPagePreview(loader: ThumbLoader, start: Int, total: Int, onClose: () -> Unit) {
    var idx by remember { mutableIntStateOf(start) }
    val res by produceState<Pair<Boolean, Bitmap?>>(false to null, idx) {
        value = false to null
        value = true to loader.getLarge(idx)
    }
    ZoomDialog(
        bmp = res.second,
        loading = !res.first,
        title = "Halaman ${idx + 1} dari $total",
        onClose = onClose,
        onPrev = if (idx > 0) ({ idx -= 1 }) else null,
        onNext = if (idx < total - 1) ({ idx += 1 }) else null
    )
}

@Composable
fun ImagePreview(uri: Uri, name: String, onClose: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val res by produceState<Pair<Boolean, Bitmap?>>(false to null, uri) {
        val b = withContext(Dispatchers.IO) {
            try {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { dec, info, _ ->
                    val side = max(info.size.width, info.size.height)
                    dec.setTargetSampleSize(max(1, side / 1600))
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (e: Throwable) {
                try {
                    ctx.contentResolver.loadThumbnail(uri, Size(1600, 1600), null)
                } catch (e2: Throwable) {
                    null
                }
            }
        }
        value = true to b
    }
    ZoomDialog(bmp = res.second, loading = !res.first, title = name, onClose = onClose)
}

/** Dialog layar penuh: cubit untuk zoom, geser saat diperbesar. */
@Composable
fun ZoomDialog(
    bmp: Bitmap?,
    loading: Boolean,
    title: String,
    onClose: () -> Unit,
    onPrev: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            var scale by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(Offset.Zero) }
            LaunchedEffect(bmp) {
                scale = 1f
                offset = Offset.Zero
            }
            val b = bmp
            if (b != null) {
                Image(
                    bitmap = b.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 5f)
                                offset = if (scale <= 1f) Offset.Zero else offset + pan
                            }
                        }
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                )
            } else if (loading) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else {
                Text("Gagal memuat pratinjau", Modifier.align(Alignment.Center), color = Color.White)
            }
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title,
                    Modifier.weight(1f).padding(end = 8.dp),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Button(onClick = onClose) { Text("Tutup") }
            }
            if (onPrev != null || onNext != null) {
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    Button(onClick = { onPrev?.invoke() }, enabled = onPrev != null) { Text("◀ Sebelumnya") }
                    Button(onClick = { onNext?.invoke() }, enabled = onNext != null) { Text("Berikutnya ▶") }
                }
            }
        }
    }
}
