package app.fdihsan.pdftoolkit

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Menyimpan hasil ke penyimpanan publik lewat MediaStore (tanpa izin tambahan, Android 10+). */
object Storage {
    private const val APP_DIR = "PDF Toolkit"

    fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())

    fun cleanName(raw: String, ext: String, fallback: String): String {
        var n = raw.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (n.isBlank()) n = fallback
        if (!n.lowercase(Locale.ROOT).endsWith(".$ext")) n += ".$ext"
        return n
    }

    fun saveImage(ctx: Context, name: String, mime: String, writer: (OutputStream) -> Unit): Saved =
        save(
            ctx,
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            "Pictures/$APP_DIR", name, mime, writer
        )

    fun savePdf(ctx: Context, name: String, writer: (OutputStream) -> Unit): Saved =
        save(
            ctx,
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            "Download/$APP_DIR", name, "application/pdf", writer
        )

    private fun save(
        ctx: Context,
        collection: Uri,
        relPath: String,
        name: String,
        mime: String,
        writer: (OutputStream) -> Unit
    ): Saved {
        val cr = ctx.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(collection, values) ?: throw UserMessage("Gagal membuat file di penyimpanan")
        try {
            val os = cr.openOutputStream(uri) ?: throw UserMessage("Gagal menulis file")
            os.use { writer(it) }
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            cr.update(uri, done, null, null)
        } catch (e: Throwable) {
            try {
                cr.delete(uri, null, null)
            } catch (ignored: Throwable) {
            }
            throw e
        }
        var size = 0L
        var finalName = name
        cr.query(
            uri,
            arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            if (c.moveToFirst()) {
                size = c.getLong(0)
                c.getString(1)?.let { finalName = it }
            }
        }
        return Saved(finalName, uri, mime, size)
    }
}

object Share {
    fun open(ctx: Context, f: Saved) {
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(f.uri, f.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(ctx, "Tidak ada aplikasi untuk membuka file ini (atau file sudah dihapus)", Toast.LENGTH_LONG).show()
        }
    }

    fun share(ctx: Context, files: List<Saved>) {
        if (files.isEmpty()) return
        val uris = ArrayList<Uri>(files.map { it.uri })
        val mime = files.map { it.mime }.distinct().singleOrNull() ?: "*/*"
        val i = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
        i.type = mime
        if (uris.size == 1) {
            i.putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        val clip = ClipData.newRawUri("files", uris[0])
        for (k in 1 until uris.size) clip.addItem(ClipData.Item(uris[k]))
        i.clipData = clip
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(i, "Bagikan").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(ctx, "Gagal membuka menu bagikan", Toast.LENGTH_LONG).show()
        }
    }
}

object History {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("history", Context.MODE_PRIVATE)

    fun load(ctx: Context): List<HistoryEntry> {
        val raw = prefs(ctx).getString("items", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val fs = o.getJSONArray("files")
                HistoryEntry(
                    o.getString("t"),
                    o.getLong("time"),
                    (0 until fs.length()).map { j ->
                        val f = fs.getJSONObject(j)
                        Saved(f.getString("n"), Uri.parse(f.getString("u")), f.getString("m"), f.getLong("s"))
                    }
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun add(ctx: Context, title: String, files: List<Saved>) {
        if (files.isEmpty()) return
        val list = listOf(HistoryEntry(title, System.currentTimeMillis(), files)) + load(ctx)
        write(ctx, list.take(40))
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove("items").apply()
    }

    private fun write(ctx: Context, list: List<HistoryEntry>) {
        val arr = JSONArray()
        list.forEach { e ->
            val fs = JSONArray()
            e.files.forEach { f ->
                fs.put(
                    JSONObject()
                        .put("n", f.name)
                        .put("u", f.uri.toString())
                        .put("m", f.mime)
                        .put("s", f.size)
                )
            }
            arr.put(JSONObject().put("t", e.title).put("time", e.time).put("files", fs))
        }
        prefs(ctx).edit().putString("items", arr.toString()).apply()
    }
}
