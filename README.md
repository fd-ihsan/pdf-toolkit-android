# PDF Toolkit (Android)

Aplikasi Android offline untuk olah PDF dan gambar. Tanpa iklan, tanpa internet.

## Fitur
- PDF → Gambar (PNG/JPG, pilih halaman, atur resolusi)
- Gambar → PDF (banyak gambar, atur urutan, A4 atau ukuran asli)
- Gabung PDF
- Pisah PDF (tiap halaman, per rentang, tiap N halaman)
- Kompres PDF
- Kunci / Buka kunci PDF (password)
- Atur halaman (putar, hapus, urutkan)
- Riwayat hasil + tombol Buka/Bagikan

Hasil gambar masuk ke Galeri (album `PDF Toolkit`), hasil PDF ke `Download/PDF Toolkit`.

## Unduh APK
Buka tab **Releases** di repo ini, unduh `PDF-Toolkit.apk`, lalu install di HP
(izinkan "Install dari sumber tidak dikenal" jika diminta). Minimal Android 10.

APK dibuat otomatis oleh GitHub Actions setiap ada push ke branch `main`.

## Teknologi
Kotlin, Jetpack Compose, `PdfRenderer` bawaan Android, dan PdfBox-Android.
