package com.amresalehin.emregallery.files.converter

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt
import com.amresalehin.emregallery.files.disktree.*
import com.amresalehin.emregallery.files.duplicates.*

/**
 * PDF rendering to images/CBZ, PDF compression/splitting, multi-file PDF merging,
 * and CBZ/ZIP-to-PDF compilation.
 */
internal object PdfFileConverter {

    // -------------------------------------------------------------------------
    // 2. PDF Pipeline
    // -------------------------------------------------------------------------

    internal fun convertPdfFile(source: File, outDir: File, options: ConversionOptions): List<File> {
        val base = FileConverterFormatRegistry.baseNameWithoutExt(source)
        val pfd = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        try {
            val pagesToProcess = FileConverterFormatRegistry.parsePageRange(options.pdfPageRange, renderer.pageCount)
            if (pagesToProcess.isEmpty()) throw IllegalStateException("PDF has no pages")

            return when (options.targetFormat) {
                ConvertFormat.PNG, ConvertFormat.JPG, ConvertFormat.WEBP -> {
                    val dpiScale = (options.pdfDpi.coerceIn(72, 300) / 72f)
                    val ext = options.targetFormat.extension
                    val compressFmt = when (options.targetFormat) {
                        ConvertFormat.PNG -> Bitmap.CompressFormat.PNG
                        ConvertFormat.JPG -> Bitmap.CompressFormat.JPEG
                        else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            Bitmap.CompressFormat.WEBP_LOSSY
                        } else {
                            @Suppress("DEPRECATION")
                            Bitmap.CompressFormat.WEBP
                        }
                    }
                    val outputs = ArrayList<File>(pagesToProcess.size)
                    for (pageIdx in pagesToProcess) {
                        renderer.openPage(pageIdx).use { page ->
                            val w = (page.width * dpiScale).roundToInt().coerceAtLeast(1)
                            val h = (page.height * dpiScale).roundToInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                bmp.eraseColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val pageName = if (pagesToProcess.size == 1) base else "${base}_p${pageIdx + 1}"
                                val out = FileConverterFormatRegistry.buildOutputFile(outDir, pageName, ext, options)
                                ImageFileConverter.writeBitmapCompressed(bmp, out, compressFmt, options.quality)
                                outputs.add(out)
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                    outputs
                }

                ConvertFormat.PDF_COMPRESS, ConvertFormat.PDF_SPLIT -> {
                    val dpi = if (options.targetFormat == ConvertFormat.PDF_COMPRESS) {
                        options.pdfDpi.coerceIn(72, 150)
                    } else {
                        options.pdfDpi.coerceIn(110, 200)
                    }
                    val dpiScale = dpi / 72f
                    val suffix = if (options.targetFormat == ConvertFormat.PDF_COMPRESS) "_compressed" else "_split"
                    val out = FileConverterFormatRegistry.buildOutputFile(outDir, "$base$suffix", "pdf", options)
                    val doc = PdfDocument()
                    try {
                        pagesToProcess.forEachIndexed { outIdx, pageIdx ->
                            renderer.openPage(pageIdx).use { page ->
                                val w = (page.width * dpiScale).roundToInt().coerceAtLeast(1)
                                val h = (page.height * dpiScale).roundToInt().coerceAtLeast(1)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                try {
                                    bmp.eraseColor(Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                    // Re-encode via JPEG for real size reduction on PDF_COMPRESS
                                    val finalBmp = if (options.targetFormat == ConvertFormat.PDF_COMPRESS) {
                                        val baos = ByteArrayOutputStream()
                                        bmp.compress(Bitmap.CompressFormat.JPEG, options.quality.coerceIn(35, 85), baos)
                                        val bytes = baos.toByteArray()
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: bmp
                                    } else {
                                        bmp
                                    }
                                    try {
                                        val info = PdfDocument.PageInfo.Builder(page.width, page.height, outIdx + 1).create()
                                        val newPage = doc.startPage(info)
                                        val destRect = android.graphics.Rect(0, 0, page.width, page.height)
                                        newPage.canvas.drawBitmap(finalBmp, null, destRect, Paint(Paint.FILTER_BITMAP_FLAG))
                                        doc.finishPage(newPage)
                                    } finally {
                                        if (finalBmp !== bmp) finalBmp.recycle()
                                    }
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                        BufferedOutputStream(FileOutputStream(out), 64 * 1024).use { doc.writeTo(it) }
                    } finally {
                        doc.close()
                    }
                    listOf(out)
                }

                ConvertFormat.CBZ -> {
                    val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "cbz", options)
                    val dpiScale = (options.pdfDpi.coerceIn(72, 240) / 72f)
                    ZipOutputStream(BufferedOutputStream(FileOutputStream(out), 64 * 1024)).use { zos ->
                        zos.setLevel(options.zipCompressionLevel)
                        for (pageIdx in pagesToProcess) {
                            renderer.openPage(pageIdx).use { page ->
                                val w = (page.width * dpiScale).roundToInt().coerceAtLeast(1)
                                val h = (page.height * dpiScale).roundToInt().coerceAtLeast(1)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                try {
                                    bmp.eraseColor(Color.WHITE)
                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                    val entryName = String.format(Locale.US, "page_%04d.jpg", pageIdx + 1)
                                    zos.putNextEntry(ZipEntry(entryName))
                                    bmp.compress(Bitmap.CompressFormat.JPEG, options.quality.coerceIn(50, 95), zos)
                                    zos.closeEntry()
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                    }
                    listOf(out)
                }

                else -> throw IllegalArgumentException("Unsupported PDF target: ${options.targetFormat.label}")
            }
        } finally {
            renderer.close()
            pfd.close()
        }
    }

    internal fun mergeIntoSinglePdf(files: List<File>, options: ConversionOptions): ConversionItemResult {
        val t0 = System.currentTimeMillis()
        val totalIn = files.sumOf { if (it.isFile) it.length() else 0L }
        return try {
            val outDir = FileConverterFormatRegistry.resolveOutputDirectory(files.first(), options)
            if (!outDir.exists()) outDir.mkdirs()
            val base = "${FileConverterFormatRegistry.baseNameWithoutExt(files.first())}_merged"
            val out = FileConverterFormatRegistry.buildOutputFile(outDir, base, "pdf", options)
            val doc = PdfDocument()
            var pageNum = 1
            try {
                for (file in files) {
                    val ext = FileConverterFormatRegistry.extensionOf(file.path)
                    if (ext in FileConverterFormatRegistry.IMAGE_EXTS) {
                        val raw = ImageFileConverter.decodeBitmap(file)
                        val bmp = ImageFileConverter.transformBitmap(raw, options)
                        try {
                            val info = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, pageNum++).create()
                            val page = doc.startPage(info)
                            page.canvas.drawColor(Color.WHITE)
                            page.canvas.drawBitmap(bmp, 0f, 0f, null)
                            doc.finishPage(page)
                        } finally {
                            bmp.recycle()
                        }
                    } else if (ext in FileConverterFormatRegistry.PDF_EXTS) {
                        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                        val renderer = PdfRenderer(pfd)
                        val scale = options.pdfDpi.coerceIn(100, 200) / 72f
                        try {
                            for (i in 0 until renderer.pageCount) {
                                renderer.openPage(i).use { p ->
                                    val w = (p.width * scale).roundToInt().coerceAtLeast(1)
                                    val h = (p.height * scale).roundToInt().coerceAtLeast(1)
                                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                    try {
                                        bmp.eraseColor(Color.WHITE)
                                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                        val info = PdfDocument.PageInfo.Builder(p.width, p.height, pageNum++).create()
                                        val outPage = doc.startPage(info)
                                        outPage.canvas.drawBitmap(
                                            bmp,
                                            null,
                                            android.graphics.Rect(0, 0, p.width, p.height),
                                            Paint(Paint.FILTER_BITMAP_FLAG)
                                        )
                                        doc.finishPage(outPage)
                                    } finally {
                                        bmp.recycle()
                                    }
                                }
                            }
                        } finally {
                            renderer.close()
                            pfd.close()
                        }
                    }
                }
                BufferedOutputStream(FileOutputStream(out), 64 * 1024).use { doc.writeTo(it) }
            } finally {
                doc.close()
            }
            ConversionItemResult(
                sourcePath = "__batch__",
                sourceName = "${files.size} files merged",
                outputPaths = listOf(out.absolutePath),
                inputBytes = totalIn,
                outputBytes = out.length(),
                durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                success = true,
                message = out.name
            )
        } catch (t: Throwable) {
            ConversionItemResult(
                sourcePath = "__batch__",
                sourceName = "${files.size} files",
                outputPaths = emptyList(),
                inputBytes = totalIn,
                outputBytes = 0L,
                durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                success = false,
                message = t.message ?: "PDF merge failed"
            )
        }
    }

    internal fun convertCbzToPdf(source: File, outDir: File, options: ConversionOptions): File {
        val out = FileConverterFormatRegistry.buildOutputFile(outDir, FileConverterFormatRegistry.baseNameWithoutExt(source), "pdf", options)
        val doc = PdfDocument()
        try {
            ZipFile(source).use { zip ->
                val imageEntries = zip.entries().asSequence()
                    .filter { !it.isDirectory && FileConverterFormatRegistry.extensionOf(it.name) in FileConverterFormatRegistry.IMAGE_EXTS }
                    .sortedBy { it.name.lowercase(Locale.ROOT) }
                    .toList()
                if (imageEntries.isEmpty()) throw IllegalStateException("No images found in archive")
                imageEntries.forEachIndexed { idx, entry ->
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@forEachIndexed
                    try {
                        val info = PdfDocument.PageInfo.Builder(bmp.width, bmp.height, idx + 1).create()
                        val page = doc.startPage(info)
                        page.canvas.drawColor(Color.WHITE)
                        page.canvas.drawBitmap(bmp, 0f, 0f, null)
                        doc.finishPage(page)
                    } finally {
                        bmp.recycle()
                    }
                }
            }
            BufferedOutputStream(FileOutputStream(out), 64 * 1024).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return out
    }
}
