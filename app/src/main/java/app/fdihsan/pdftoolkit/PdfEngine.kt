package app.fdihsan.pdftoolkit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File
import java.io.IOException
import java.util.IdentityHashMap
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object PdfEngine {

    // ---------- Berkas kerja & info ----------

    private fun workDir(ctx: Context): File = File(ctx.cacheDir, "work").apply { mkdirs() }

    fun cleanWork(ctx: Context) {
        workDir(ctx).listFiles()?.forEach { it.deleteRecursively() }
    }

    fun displayName(ctx: Context, uri: Uri): String {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) {
                    val n = c.getString(i)
                    if (!n.isNullOrBlank()) return n
                }
            }
        }
        return uri.lastPathSegment ?: "file"
    }

    private fun baseName(name: String): String {
        val n = name.substringBeforeLast('.', name)
        return n.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "dokumen" }
    }

    private fun copyToWork(ctx: Context, uri: Uri, ext: String): File {
        val f = File(workDir(ctx), "${UUID.randomUUID()}.$ext")
        val input = ctx.contentResolver.openInputStream(uri) ?: throw UserMessage("Tidak bisa membuka file")
        input.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        return f
    }

    /** Salin PDF ke cache dan baca jumlah halamannya. */
    fun inspect(ctx: Context, uri: Uri): PdfFile {
        val name = displayName(ctx, uri)
        val f = copyToWork(ctx, uri, "pdf")
        var pages = -1
        var locked = false
        try {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { pages = it.pageCount }
            }
        } catch (e: SecurityException) {
            locked = true
        } catch (e: IOException) {
            f.delete()
            throw UserMessage("File PDF rusak atau bukan PDF yang valid")
        }
        return PdfFile(uri, name, f, pages, locked, f.length())
    }

    /** "1-3,5,7-9" -> [[0,1,2],[4],[6,7,8]] (indeks mulai dari 0). */
    fun parseGroups(text: String, max: Int): List<List<Int>> {
        val groups = mutableListOf<List<Int>>()
        val re = Regex("^(\\d+)(?:\\s*[-–]\\s*(\\d+))?$")
        for (raw in text.split(',', ';')) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            val m = re.matchEntire(part)
                ?: throw UserMessage("Format halaman salah: \"$part\". Contoh: 1-3,5,7-9")
            val a = m.groupValues[1].toInt()
            val b = if (m.groupValues[2].isEmpty()) a else m.groupValues[2].toInt()
            if (a < 1 || b < a || b > max) {
                throw UserMessage("Halaman di luar jangkauan: \"$part\" (PDF punya $max halaman)")
            }
            groups += (a - 1..b - 1).toList()
        }
        if (groups.isEmpty()) throw UserMessage("Isi nomor halaman dulu")
        return groups
    }

    // ---------- PDF -> Gambar ----------

    fun pdfToImages(
        ctx: Context,
        pdf: PdfFile,
        pages: List<Int>,
        format: ImgFormat,
        dpi: Int,
        quality: Int,
        progress: Progress
    ): List<Saved> {
        if (pdf.locked) throw UserMessage(LOCKED_MSG)
        val base = baseName(pdf.name)
        val digits = pdf.pages.toString().length
        val out = ArrayList<Saved>()
        ParcelFileDescriptor.open(pdf.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                pages.forEachIndexed { n, idx ->
                    progress(n, pages.size, "Halaman ${idx + 1} dari ${pdf.pages}")
                    renderer.openPage(idx).use { page ->
                        var scale = dpi / 72f
                        val pixels = (page.width * scale) * (page.height * scale)
                        if (pixels > 16_000_000f) scale *= sqrt(16_000_000f / pixels)
                        val w = max(1, (page.width * scale).roundToInt())
                        val h = max(1, (page.height * scale).roundToInt())
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val name = "${base}_hal${(idx + 1).toString().padStart(digits, '0')}.${format.ext}"
                            val fmt = if (format == ImgFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                            out += Storage.saveImage(ctx, name, format.mime) { os -> bmp.compress(fmt, quality, os) }
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        }
        progress(pages.size, pages.size, "Selesai")
        return out
    }

    // ---------- Gambar -> PDF ----------

    private fun decodeImage(ctx: Context, uri: Uri, maxSide: Int): Bitmap? {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val orientation = try {
            cr.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        }
        val rotated = if (m.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        val out = Bitmap.createBitmap(rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(rotated, 0f, 0f, null)
        out.setHasAlpha(false)
        if (rotated !== raw) rotated.recycle()
        raw.recycle()
        return out
    }

    fun imagesToPdf(
        ctx: Context,
        uris: List<Uri>,
        size: PageSize,
        jpegQuality: Int,
        fileName: String,
        progress: Progress
    ): Saved {
        if (uris.isEmpty()) throw UserMessage("Pilih minimal 1 gambar")
        val doc = PDDocument()
        try {
            uris.forEachIndexed { i, uri ->
                progress(i, uris.size, "Gambar ${i + 1} dari ${uris.size}")
                val bmp = decodeImage(ctx, uri, 2600) ?: throw UserMessage("Gambar ke-${i + 1} tidak bisa dibaca")
                try {
                    val landscape = bmp.width > bmp.height
                    val rect: PDRectangle = when (size) {
                        PageSize.A4 ->
                            if (landscape) PDRectangle(PDRectangle.A4.height, PDRectangle.A4.width) else PDRectangle.A4
                        PageSize.ORIGINAL ->
                            PDRectangle(bmp.width * 72f / 150f, bmp.height * 72f / 150f)
                    }
                    val page = PDPage(rect)
                    doc.addPage(page)
                    val margin = if (size == PageSize.A4) 20f else 0f
                    val availW = rect.width - 2 * margin
                    val availH = rect.height - 2 * margin
                    val s = min(availW / bmp.width, availH / bmp.height)
                    val w = bmp.width * s
                    val h = bmp.height * s
                    val x = (rect.width - w) / 2f
                    val y = (rect.height - h) / 2f
                    val img = JPEGFactory.createFromImage(doc, bmp, jpegQuality / 100f)
                    val cs = PDPageContentStream(doc, page)
                    try {
                        cs.drawImage(img, x, y, w, h)
                    } finally {
                        cs.close()
                    }
                } finally {
                    bmp.recycle()
                }
            }
            progress(uris.size, uris.size, "Menyimpan PDF…")
            val name = Storage.cleanName(fileName, "pdf", "Gambar_${Storage.stamp()}")
            return Storage.savePdf(ctx, name) { os -> doc.save(os) }
        } finally {
            doc.close()
        }
    }

    // ---------- Operasi PDF (PdfBox) ----------

    internal fun loadDoc(f: File, password: String? = null): PDDocument {
        try {
            return if (password == null) PDDocument.load(f) else PDDocument.load(f, password)
        } catch (e: Exception) {
            if (e.javaClass.simpleName == "InvalidPasswordException") {
                throw UserMessage(if (password.isNullOrEmpty()) LOCKED_MSG else "Password salah")
            }
            throw e
        }
    }

    fun merge(ctx: Context, files: List<PdfFile>, fileName: String, progress: Progress): Saved {
        if (files.size < 2) throw UserMessage("Pilih minimal 2 file PDF")
        if (files.any { it.locked }) throw UserMessage(LOCKED_MSG)
        val dest = PDDocument()
        val sources = ArrayList<PDDocument>()
        try {
            val util = PDFMergerUtility()
            files.forEachIndexed { i, f ->
                progress(i, files.size, "Menggabungkan ${i + 1} dari ${files.size}")
                val d = loadDoc(f.file)
                sources += d
                util.appendDocument(dest, d)
            }
            progress(files.size, files.size, "Menyimpan PDF…")
            val name = Storage.cleanName(fileName, "pdf", "Gabungan_${Storage.stamp()}")
            return Storage.savePdf(ctx, name) { os -> dest.save(os) }
        } finally {
            sources.forEach { try { it.close() } catch (ignored: Exception) {} }
            dest.close()
        }
    }

    fun split(ctx: Context, pdf: PdfFile, groups: List<List<Int>>, progress: Progress): List<Saved> {
        if (pdf.locked) throw UserMessage(LOCKED_MSG)
        val base = baseName(pdf.name)
        val doc = loadDoc(pdf.file)
        val out = ArrayList<Saved>()
        try {
            val digits = groups.size.toString().length
            groups.forEachIndexed { gi, g ->
                progress(gi, groups.size, "Bagian ${gi + 1} dari ${groups.size}")
                val part = PDDocument()
                try {
                    g.forEach { part.importPage(doc.getPage(it)) }
                    val name = "${base}_bagian_${(gi + 1).toString().padStart(digits, '0')}.pdf"
                    out += Storage.savePdf(ctx, name) { os -> part.save(os) }
                } finally {
                    part.close()
                }
            }
        } finally {
            doc.close()
        }
        progress(groups.size, groups.size, "Selesai")
        return out
    }

    /** Kompres dengan mengecilkan & mengompres ulang gambar di dalam PDF. Teks tetap bisa dipilih. */
    fun compress(ctx: Context, pdf: PdfFile, level: Level, progress: Progress): OpResult {
        if (pdf.locked) throw UserMessage(LOCKED_MSG)
        val doc = loadDoc(pdf.file)
        val tmp = File(workDir(ctx), "${UUID.randomUUID()}.pdf")
        try {
            val total = doc.getNumberOfPages()
            val done = IdentityHashMap<Any, PDImageXObject>()
            var n = 0
            for (page in doc.getPages()) {
                n++
                progress(n - 1, total, "Halaman $n dari $total")
                val res = page.getResources() ?: continue
                for (name in res.getXObjectNames().toList()) {
                    val xo = try { res.getXObject(name) } catch (e: Exception) { null }
                    if (xo !is PDImageXObject) continue
                    val key: Any = xo.getCOSObject()
                    val cached = done[key]
                    if (cached != null) {
                        res.put(name, cached)
                        continue
                    }
                    if (xo.isStencil()) continue
                    if (xo.getSoftMask() != null || xo.getMask() != null) continue
                    val srcOrNull: Bitmap? = try { xo.getImage() } catch (e: Throwable) { null }
                    val src: Bitmap = srcOrNull ?: continue
                    if (src.width < 64 || src.height < 64) continue
                    try {
                        val longest = max(src.width, src.height)
                        val scale = min(1f, level.maxSide.toFloat() / longest)
                        val sized = if (scale < 1f) {
                            Bitmap.createScaledBitmap(
                                src,
                                max(1, (src.width * scale).roundToInt()),
                                max(1, (src.height * scale).roundToInt()),
                                true
                            )
                        } else src
                        val flat = Bitmap.createBitmap(sized.width, sized.height, Bitmap.Config.ARGB_8888)
                        val c = Canvas(flat)
                        c.drawColor(Color.WHITE)
                        c.drawBitmap(sized, 0f, 0f, null)
                        flat.setHasAlpha(false)
                        val jpg = JPEGFactory.createFromImage(doc, flat, level.jpeg / 100f)
                        res.put(name, jpg)
                        done[key] = jpg
                        flat.recycle()
                        if (sized !== src) sized.recycle()
                    } catch (e: OutOfMemoryError) {
                        // lewati gambar yang terlalu besar
                    }
                }
            }
            progress(total, total, "Menyimpan PDF…")
            doc.save(tmp)
            val before = pdf.file.length()
            val after = tmp.length()
            if (after >= before) {
                throw UserMessage("Tidak bisa diperkecil lagi. PDF ini kebanyakan teks atau sudah optimal.")
            }
            val name = "${baseName(pdf.name)}_kompres.pdf"
            val saved = Storage.savePdf(ctx, name) { os -> tmp.inputStream().use { it.copyTo(os) } }
            val pct = ((before - after) * 100.0 / before).roundToInt()
            return OpResult(listOf(saved), "Ukuran: ${fmtSize(before)} → ${fmtSize(after)} (hemat $pct%)")
        } finally {
            doc.close()
            tmp.delete()
        }
    }

    /** Putar, hapus, dan urutkan ulang halaman sekaligus. */
    fun editPages(ctx: Context, pdf: PdfFile, edits: List<PageEdit>, progress: Progress): Saved {
        if (pdf.locked) throw UserMessage(LOCKED_MSG)
        if (edits.isEmpty()) throw UserMessage("Sisakan minimal 1 halaman")
        val doc = loadDoc(pdf.file)
        val out = PDDocument()
        try {
            edits.forEachIndexed { i, e ->
                progress(i, edits.size, "Halaman ${i + 1} dari ${edits.size}")
                val p = out.importPage(doc.getPage(e.index))
                if (e.rotation % 360 != 0) {
                    p.setRotation((((p.getRotation() + e.rotation) % 360) + 360) % 360)
                }
            }
            progress(edits.size, edits.size, "Menyimpan PDF…")
            return Storage.savePdf(ctx, "${baseName(pdf.name)}_edit.pdf") { os -> out.save(os) }
        } finally {
            out.close()
            doc.close()
        }
    }
}
