package app.fdihsan.pdftoolkit

import android.content.Context
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy

object PdfSecurity {
    fun lock(ctx: Context, pdf: PdfFile, password: String): Saved {
        if (pdf.locked) throw UserMessage("PDF ini sudah terkunci")
        if (password.isEmpty()) throw UserMessage("Isi password dulu")
        val doc = PdfEngine.loadDoc(pdf.file)
        try {
            val policy = StandardProtectionPolicy(password, password, AccessPermission())
            policy.setEncryptionKeyLength(128)
            doc.protect(policy)
            return Storage.savePdf(ctx, "${pdf.name.substringBeforeLast('.', pdf.name)}_terkunci.pdf") { os -> doc.save(os) }
        } finally {
            doc.close()
        }
    }

    fun unlock(ctx: Context, pdf: PdfFile, password: String): Saved {
        val doc = PdfEngine.loadDoc(pdf.file, password)
        try {
            doc.setAllSecurityToBeRemoved(true)
            return Storage.savePdf(ctx, "${pdf.name.substringBeforeLast('.', pdf.name)}_terbuka.pdf") { os -> doc.save(os) }
        } finally {
            doc.close()
        }
    }

}
