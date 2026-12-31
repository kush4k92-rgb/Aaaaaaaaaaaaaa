package com.example.data.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.example.domain.files.PdfExtractedPage
import com.example.domain.files.PdfPageTextResult
import com.example.domain.files.PdfTextExtractor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Extracts embedded text per page from PDF files using Apache PDFBox Android,
 * and renders PDF pages via Android PdfRenderer for thumbnails and scanned-page OCR/Vision.
 */
class PdfBoxTextExtractor(
    private val context: Context,
) : PdfTextExtractor {

    @Volatile
    private var pdfBoxInitialized = false

    private fun ensureInitialized() {
        if (!pdfBoxInitialized) {
            runCatching { PDFBoxResourceLoader.init(context.applicationContext) }
            pdfBoxInitialized = true
        }
    }

    override suspend fun inspectPageCount(pdfPath: String): Int? = withContext(Dispatchers.IO) {
        val file = File(pdfPath)
        if (!file.exists()) return@withContext null

        // Try Android PdfRenderer first for fast page count without loading fonts
        val rendererCount = runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    renderer.pageCount
                }
            }
        }.getOrNull()
        if (rendererCount != null && rendererCount > 0) {
            return@withContext rendererCount
        }

        ensureInitialized()
        runCatching {
            PDDocument.load(file).use { doc -> doc.numberOfPages }
        }.getOrNull()
    }

    override suspend fun extractTextByPage(
        pdfPath: String,
        startPage: Int,
        endPage: Int,
    ): PdfPageTextResult = withContext(Dispatchers.IO) {
        val file = File(pdfPath)
        if (!file.exists()) {
            return@withContext PdfPageTextResult(
                totalPages = 0,
                pages = emptyList(),
                errorMessage = "PDF working file missing.",
            )
        }

        ensureInitialized()
        return@withContext runCatching {
            PDDocument.load(file).use { doc ->
                val total = doc.numberOfPages
                if (total <= 0) {
                    return@use PdfPageTextResult(
                        totalPages = 0,
                        pages = emptyList(),
                        errorMessage = "PDF contains 0 pages.",
                    )
                }
                val s = startPage.coerceIn(1, total)
                val e = endPage.coerceIn(s, total)
                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                }
                val extracted = buildList {
                    for (pageNum in s..e) {
                        stripper.startPage = pageNum
                        stripper.endPage = pageNum
                        val text = stripper.getText(doc).orEmpty()
                            .replace("\r\n", "\n")
                            .trim()
                        add(PdfExtractedPage(pageNumber = pageNum, text = text))
                    }
                }
                PdfPageTextResult(
                    totalPages = total,
                    pages = extracted,
                )
            }
        }.getOrElse { err ->
            val msg = err.message?.take(140) ?: "Unable to read PDF structure."
            PdfPageTextResult(
                totalPages = inspectPageCount(pdfPath) ?: 0,
                pages = emptyList(),
                errorMessage = "PDF text extraction failed: $msg",
            )
        }
    }

    companion object {
        fun renderPdfPagesToBitmaps(
            pdfFile: File,
            pageNumbersOneBased: List<Int>,
            maxWidthPx: Int = 1400,
        ): List<Pair<Int, Bitmap>> {
            if (!pdfFile.exists() || pageNumbersOneBased.isEmpty()) return emptyList()
            val out = mutableListOf<Pair<Int, Bitmap>>()
            runCatching {
                ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        val total = renderer.pageCount
                        for (pageNum in pageNumbersOneBased) {
                            val idx = pageNum - 1
                            if (idx !in 0 until total) continue
                            renderer.openPage(idx).use { page ->
                                val scale = if (page.width > 0) {
                                    minOf(2f, maxWidthPx.toFloat() / page.width.toFloat())
                                } else {
                                    1f
                                }
                                val w = maxOf(1, (page.width * scale).toInt())
                                val h = maxOf(1, (page.height * scale).toInt())
                                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                out.add(pageNum to bitmap)
                            }
                        }
                    }
                }
            }
            return out
        }

        fun createPdfCoverThumbnail(
            pdfFile: File,
            outputDir: File,
            attachmentId: String,
        ): File? {
            val rendered = renderPdfPagesToBitmaps(pdfFile, listOf(1), maxWidthPx = 280)
            val first = rendered.firstOrNull()?.second ?: return null
            val thumbFile = File(outputDir, "pdf_thumb_${attachmentId}.jpg")
            return runCatching {
                thumbFile.outputStream().use { out ->
                    first.compress(Bitmap.CompressFormat.JPEG, 80, out)
                }
                first.recycle()
                thumbFile
            }.getOrElse {
                first.recycle()
                null
            }
        }
    }
}
