package com.example.mantiskeyboard.ui.settings.fontselector

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

object FontManager {
    private const val FONTS_DIR = "custom_fonts"

    fun getCustomFontsDir(context: Context): File {
        return File(context.filesDir, FONTS_DIR)
    }

    private fun ensureFontsDir(context: Context): File {
        val dir = getCustomFontsDir(context)
        if (!dir.exists()) dir.mkdirs()
        return dir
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
                if (safeFileName.isBlank() || safeFileName.startsWith(".") ||
                    !(safeFileName.endsWith(".ttf", true) || safeFileName.endsWith(".otf", true))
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
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output)
                    }
                }
                importedFiles.add(destFile)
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
        ZipInputStream(inputStream).use { zipInput ->
            var entry = zipInput.nextEntry
            while (entry != null) {
                val name = entry.name.substringAfterLast('/').substringAfterLast('\\').trim()
                if (!entry.isDirectory && name.isNotBlank() && !name.startsWith(".") &&
                    (name.endsWith(".ttf", true) || name.endsWith(".otf", true))
                ) {
                    val destFile = File(destDir, name)
                    if (destFile.canonicalPath.startsWith(canonicalDir + File.separator)) {
                        FileOutputStream(destFile).use { output ->
                            zipInput.copyTo(output)
                        }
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
