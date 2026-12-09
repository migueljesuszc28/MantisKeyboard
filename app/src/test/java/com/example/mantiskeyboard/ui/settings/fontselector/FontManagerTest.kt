package com.example.mantiskeyboard.ui.settings.fontselector

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class FontManagerTest {

    @After
    fun tearDown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        FontManager.getCustomFontsDir(context).deleteRecursively()
    }

    @Test
    fun importFont_importsValidTtfAndZipsSafely() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val zipFile = File.createTempFile("fonts_bundle", ".zip", context.cacheDir)
        try {
            ZipOutputStream(FileOutputStream(zipFile)).use { zipOut ->
                zipOut.putNextEntry(ZipEntry("nested/../../MyFont.ttf"))
                zipOut.write(byteArrayOf(0, 1, 0, 0))
                zipOut.closeEntry()

                zipOut.putNextEntry(ZipEntry(".hidden.ttf"))
                zipOut.write(byteArrayOf(1, 2, 3))
                zipOut.closeEntry()

                zipOut.putNextEntry(ZipEntry("notes.txt"))
                zipOut.write("ignore".toByteArray())
                zipOut.closeEntry()
            }

            val imported = FontManager.importFont(context, Uri.fromFile(zipFile), "fonts_bundle.zip")
            assertEquals(1, imported.size)
            assertEquals("MyFont.ttf", imported.first().name)
            assertTrue(File(FontManager.getCustomFontsDir(context), "MyFont.ttf").exists())
            assertFalse(File(FontManager.getCustomFontsDir(context), ".hidden.ttf").exists())
            assertFalse(File(context.filesDir, "MyFont.ttf").exists())
        } finally {
            zipFile.delete()
        }
    }

    @Test
    fun importFont_rejectsExcessiveEntriesZipBomb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val zipFile = File.createTempFile("font_bomb", ".zip", context.cacheDir)
        try {
            ZipOutputStream(FileOutputStream(zipFile)).use { zipOut ->
                repeat(70) { i ->
                    zipOut.putNextEntry(ZipEntry("font_$i.ttf"))
                    zipOut.write(byteArrayOf(0, 1, 0, 0))
                    zipOut.closeEntry()
                }
            }

            val imported = FontManager.importFont(context, Uri.fromFile(zipFile), "font_bomb.zip")
            // Should abort at MAX_FONT_ENTRIES (64) and return emptyList from catch block
            assertTrue(imported.isEmpty())
        } finally {
            zipFile.delete()
        }
    }

    @Test
    fun importFont_rejectsOversizedSingleFontAndDeletesPartialFile() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bigFont = File.createTempFile("huge_font", ".ttf", context.cacheDir)
        try {
            FileOutputStream(bigFont).use { out ->
                val chunk = ByteArray(1024 * 1024)
                repeat(17) { out.write(chunk) } // 17 MB > 16 MB limit
            }

            val imported = FontManager.importFont(context, Uri.fromFile(bigFont), "huge_font.ttf")
            assertTrue(imported.isEmpty())
            assertFalse(File(FontManager.getCustomFontsDir(context), "huge_font.ttf").exists())
        } finally {
            bigFont.delete()
        }
    }
}
