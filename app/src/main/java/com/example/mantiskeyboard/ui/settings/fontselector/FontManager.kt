package com.example.mantiskeyboard.ui.settings.fontselector

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

object FontManager {
    private const val FONTS_DIR = "custom_fonts"
    private const val MAX_FONT_ENTRIES = 64
    private const val MAX_FONT_ENTRY_BYTES = 16L * 1024L * 1024L
    private const val MAX_FONT_TOTAL_BYTES = 64L * 1024L * 1024L

    fun getCustomFontsDir(context: Context): File {
        return File(context.filesDir, FONTS_DIR)
    }

    private fun ensureFontsDir(context: Context): File {
        val dir = getCustomFontsDir(context)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun copyBounded(input: InputStream, destFile: File, maxBytes: Long): Long {
        val buffer = ByteArray(8192)
        var total = 0L
        var completed = false
        try {
            FileOutputStream(destFile).use { output ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    total += read
                    if (total > maxBytes) {
                        throw IOException("El archivo de fuente excede el tamaño máximo permitido")
                    }
                    output.write(buffer, 0, read)
                }
            }
            completed = true
            return total
        } finally {
            if (!completed) {
                destFile.delete()
            }
        }
    }

    fun importFont(context: Context, uri: Uri, fileName: String): List<File> {
        val importedFiles = mutableListOf<File>()
        try {
            val contentResolver = context.contentResolver
            val mimeType = contentResolver.getType(uri)
            val safeFileName = fileName.substringAfterLast('/').substringAfterLast('\\').trim()

            if (mimeType == "application/zip" || safeFileName.endsWith(".zip", ignoreCase = true)) {
                contentResolver.openInputStream(uri)?.use { input ->
                    importedFiles.addAll(unzipAndImportFonts(context, input))
                }
            } else {
                val lowerName = safeFileName.lowercase(Locale.ROOT)
                if (safeFileName.isBlank() || safeFileName.startsWith(".") ||
                    !(lowerName.endsWith(".ttf") || lowerName.endsWith(".otf"))
                ) {
                    return emptyList()
                }
                val destDir = ensureFontsDir(context)
                val destFile = File(destDir, safeFileName)
                val canonicalDir = destDir.canonicalPath
                if (!destFile.canonicalPath.startsWith(canonicalDir + File.separator)) {
                    return emptyList()
                }
                contentResolver.openInputStream(uri)?.use { input ->
                    copyBounded(input, destFile, MAX_FONT_ENTRY_BYTES)
                }
                if (destFile.exists()) {
                    importedFiles.add(destFile)
                }
            }
        } catch (e: Exception) {
            Log.e("FontManager", "Error importing font", e)
        }
        return importedFiles
    }

    private fun unzipAndImportFonts(context: Context, inputStream: InputStream): List<File> {
        val importedFiles = mutableListOf<File>()
        val destDir = ensureFontsDir(context)
        val canonicalDir = destDir.canonicalPath
        var entryCount = 0
        var totalBytes = 0L
        ZipInputStream(inputStream).use { zipInput ->
            var entry = zipInput.nextEntry
            while (entry != null) {
                entryCount++
                if (entryCount > MAX_FONT_ENTRIES) {
                    throw IOException("El ZIP excede el número máximo de entradas permitidas")
                }
                val name = entry.name.substringAfterLast('/').substringAfterLast('\\').trim()
                val lowerName = name.lowercase(Locale.ROOT)
                if (!entry.isDirectory && name.isNotBlank() && !name.startsWith(".") &&
                    (lowerName.endsWith(".ttf") || lowerName.endsWith(".otf"))
                ) {
                    val destFile = File(destDir, name)
                    if (destFile.canonicalPath.startsWith(canonicalDir + File.separator)) {
                        val remaining = (MAX_FONT_TOTAL_BYTES - totalBytes).coerceAtLeast(0L)
                        val maxForEntry = minOf(MAX_FONT_ENTRY_BYTES, remaining)
                        totalBytes += copyBounded(zipInput, destFile, maxForEntry)
                        importedFiles.add(destFile)
                    }
                }
                zipInput.closeEntry()
                entry = zipInput.nextEntry
            }
        }
        return importedFiles
    }

    fun listCustomFonts(context: Context): List<File> {
        val dir = getCustomFontsDir(context)
        if (!dir.exists()) return emptyList()
        return dir.listFiles { file ->
            file.extension.lowercase() in listOf("ttf", "otf")
        }?.toList() ?: emptyList()
    }

    fun deleteFont(file: File): Boolean {
        return file.delete()
    }

    fun loadTypeface(file: File): Typeface? {
        return try {
            if (file.exists() && file.length() > 0) {
                Typeface.createFromFile(file)
            } else null
        } catch (_: Exception) {
            null
        }
    }
}
