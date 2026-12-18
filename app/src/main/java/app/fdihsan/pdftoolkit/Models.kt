package app.fdihsan.pdftoolkit

import android.net.Uri
import java.io.File
import java.util.Locale

/** Pesan error yang aman ditampilkan langsung ke pengguna. */
class UserMessage(message: String) : Exception(message)

typealias Progress = (done: Int, total: Int, msg: String) -> Unit

data class PdfFile(
    val uri: Uri,
    val name: String,
    val file: File,
    val pages: Int,
    val locked: Boolean,
    val size: Long
)

data class Img(val uri: Uri, val name: String)

data class Saved(val name: String, val uri: Uri, val mime: String, val size: Long)

class OpResult(val files: List<Saved>, val note: String? = null)

data class PageItem(val index: Int, val rot: Int = 0, val deleted: Boolean = false)

data class PageEdit(val index: Int, val rotation: Int)

data class HistoryEntry(val title: String, val time: Long, val files: List<Saved>)

enum class ImgFormat(val ext: String, val mime: String) {
    PNG("png", "image/png"),
    JPG("jpg", "image/jpeg")
}

enum class PageSize { A4, ORIGINAL }

enum class Quality(val label: String, val jpeg: Int) {
    HIGH("Tinggi", 90),
    MEDIUM("Sedang", 75),
    LOW("Rendah", 55)
}

enum class Level(val label: String, val maxSide: Int, val jpeg: Int) {
    LIGHT("Ringan", 2600, 80),
    MEDIUM("Sedang", 1700, 65),
    STRONG("Maksimal", 1100, 45)
}

enum class SplitMode { EACH, RANGES, EVERY_N }

const val LOCKED_MSG = "PDF terkunci. Buka kuncinya dulu lewat menu Buka Kunci PDF."

fun friendly(e: Throwable): String = when {
    e is UserMessage -> e.message ?: "Terjadi kesalahan"
    e is OutOfMemoryError -> "Memori tidak cukup. Turunkan resolusi/kualitas atau proses lebih sedikit file."
    e is SecurityException -> LOCKED_MSG
    e.javaClass.simpleName == "InvalidPasswordException" -> "Password salah atau PDF terkunci."
    else -> "Terjadi kesalahan: ${e.message ?: e.javaClass.simpleName}"
}

fun fmtSize(b: Long): String = when {
    b >= 1_048_576L -> String.format(Locale.US, "%.1f MB", b / 1_048_576.0)
    b >= 1024L -> String.format(Locale.US, "%.0f KB", b / 1024.0)
    else -> "$b B"
}

fun <T> List<T>.move(i: Int, d: Int): List<T> {
    val j = i + d
    if (i !in indices || j !in indices) return this
    val m = toMutableList()
    val t = m[i]
    m[i] = m[j]
    m[j] = t
    return m
}
