package com.example.mantiskeyboard.data.repository

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.ui.settings.fontselector.FontManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class BackupManagerTest {

    @Test
    fun isMantisDataFile_validatesExtensionCaseInsensitively() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(BackupManager.isMantisDataFile(context, Uri.fromFile(File("my_backup.mantisdata"))))
        assertTrue(BackupManager.isMantisDataFile(context, Uri.fromFile(File("MY_BACKUP.MANTISDATA"))))
        assertFalse(BackupManager.isMantisDataFile(context, Uri.fromFile(File("backup.zip"))))
        assertFalse(BackupManager.isMantisDataFile(context, Uri.fromFile(File("notes.txt"))))
    }

    @Test
    fun importBackup_rejectsInvalidFileExtension() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val badFile = File.createTempFile("invalid_backup", ".zip", context.cacheDir)
        try {
            val result = BackupManager.importBackup(context, Uri.fromFile(badFile))
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        } finally {
            badFile.delete()
        }
    }

    @Test
    fun importBackup_restoresSectionsAndPreventsPathTraversal() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val zipFile = File.createTempFile("valid_backup", ".mantisdata", context.cacheDir)
        try {
            ZipOutputStream(FileOutputStream(zipFile)).use { zipOut ->
                zipOut.putNextEntry(ZipEntry("user_dict.txt"))
                zipOut.write("mantis\nkeyboard\n".toByteArray())
                zipOut.closeEntry()

                zipOut.putNextEntry(ZipEntry("learned_ngrams.json"))
                zipOut.write("{}".toByteArray())
                zipOut.closeEntry()

                zipOut.putNextEntry(ZipEntry("fonts/../../escaped.ttf"))
                zipOut.write(byteArrayOf(1, 2, 3, 4))
                zipOut.closeEntry()

                zipOut.putNextEntry(ZipEntry("fonts/.ignored.ttf"))
                zipOut.write(byteArrayOf(5, 6))
                zipOut.closeEntry()

                val themeJson = ThemeUtils.json.encodeToString(
                    listOf(KeyboardTheme(id = "custom_backup_test", name = "Backup Test"))
                )
                zipOut.putNextEntry(ZipEntry("custom_themes.json"))
                zipOut.write(themeJson.toByteArray())
                zipOut.closeEntry()

                zipOut.putNextEntry(ZipEntry("preferences.json"))
                zipOut.write("""{"keyboard_height":72,"recent_emojis":"😀,😎"}""".toByteArray())
                zipOut.closeEntry()
            }

            val result = BackupManager.importBackup(context, Uri.fromFile(zipFile))
            assertTrue("Expected importBackup to succeed: ${result.exceptionOrNull()}", result.isSuccess)
            val summary = result.getOrThrow()
            assertTrue(summary.userDictRestored)
            assertTrue(summary.ngramsRestored)
            assertEquals(1, summary.themesCount)
            assertEquals(1, summary.fontsCount)
            assertTrue(summary.preferencesRestored)

            assertEquals("mantis\nkeyboard\n", File(context.filesDir, "user_dict.txt").readText())
            assertFalse(File(context.filesDir, "escaped.ttf").exists())
            assertTrue(File(FontManager.getCustomFontsDir(context), "escaped.ttf").exists())
            assertFalse(File(FontManager.getCustomFontsDir(context), ".ignored.ttf").exists())

            val mainPrefs = ThemeUtils.getDataStore(context).data.first()
            assertEquals(72, mainPrefs[ThemeUtils.KEYBOARD_HEIGHT])

            val transientPrefs = ThemeUtils.getTransientDataStore(context).data.first()
            assertEquals("😀,😎", transientPrefs[ThemeUtils.RECENT_EMOJIS])
        } finally {
            zipFile.delete()
        }
    }

    @Test
    fun importBackup_rejectsOversizedZipBombEntry() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bombFile = File.createTempFile("bomb_backup", ".mantisdata", context.cacheDir)
        try {
            ZipOutputStream(FileOutputStream(bombFile)).use { zipOut ->
                zipOut.putNextEntry(ZipEntry("user_dict.txt"))
                val chunk = ByteArray(1024 * 1024) // 1 MB zeros
                repeat(33) {
                    zipOut.write(chunk)
                }
                zipOut.closeEntry()
            }

            val result = BackupManager.importBackup(context, Uri.fromFile(bombFile))
            assertTrue("Oversized entry (>32MB) must fail", result.isFailure)
        } finally {
            bombFile.delete()
        }
    }

    @Test
    fun exportBackup_includesDictionaryNgramsPreferencesAndThemes() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        File(context.filesDir, "user_dict.txt").writeText("testword\n")
        File(context.filesDir, "learned_ngrams.json").writeText("{}")
        ThemeUtils.getDataStore(context).edit { prefs ->
            prefs[ThemeUtils.KEYBOARD_HEIGHT] = 64
        }

        val exportFile = File.createTempFile("exported_backup", ".mantisdata", context.cacheDir)
        try {
            val result = BackupManager.exportBackup(context, Uri.fromFile(exportFile))
            assertTrue("Expected exportBackup to succeed: ${result.exceptionOrNull()}", result.isSuccess)
            val summary = result.getOrThrow()
            assertTrue(summary.hasUserDict)
            assertTrue(summary.hasLearnedNgrams)
            assertTrue(summary.preferencesCount >= 1)

            val entries = mutableSetOf<String>()
            ZipInputStream(exportFile.inputStream()).use { zipIn ->
                var entry = zipIn.nextEntry
                while (entry != null) {
                    entries.add(entry.name)
                    zipIn.closeEntry()
                    entry = zipIn.nextEntry
                }
            }
            assertTrue("user_dict.txt" in entries)
            assertTrue("learned_ngrams.json" in entries)
            assertTrue("preferences.json" in entries)
            assertTrue("custom_themes.json" in entries)
        } finally {
            exportFile.delete()
        }
    }

    @Test
    fun importBackup_ignoresDisallowedPreferenceKeys() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val zipFile = File.createTempFile("allowlist_backup", ".mantisdata", context.cacheDir)
        try {
            ZipOutputStream(FileOutputStream(zipFile)).use { zipOut ->
                zipOut.putNextEntry(ZipEntry("preferences.json"))
                zipOut.write(
                    """{"keyboard_height":68,"sticky_emoji_food":"🍕","malicious_injected_key":"evil"}"""
                        .toByteArray()
                )
                zipOut.closeEntry()
            }

            val result = BackupManager.importBackup(context, Uri.fromFile(zipFile))
            assertTrue(result.isSuccess)

            val mainPrefs = ThemeUtils.getDataStore(context).data.first()
            assertEquals(68, mainPrefs[ThemeUtils.KEYBOARD_HEIGHT])
            assertFalse(mainPrefs.contains(stringPreferencesKey("malicious_injected_key")))

            val transientPrefs = ThemeUtils.getTransientDataStore(context).data.first()
            assertEquals("🍕", transientPrefs[stringPreferencesKey("sticky_emoji_food")])
            assertFalse(transientPrefs.contains(stringPreferencesKey("malicious_injected_key")))
        } finally {
            zipFile.delete()
        }
    }

    @Test
    fun importBackup_rejectsExcessiveZipEntries() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manyEntriesFile = File.createTempFile("many_entries", ".mantisdata", context.cacheDir)
        try {
            ZipOutputStream(FileOutputStream(manyEntriesFile)).use { zipOut ->
                repeat(2050) { idx ->
                    zipOut.putNextEntry(ZipEntry("ignored_$idx.txt"))
                    zipOut.closeEntry()
                }
            }

            val result = BackupManager.importBackup(context, Uri.fromFile(manyEntriesFile))
            assertTrue("ZIP with >2048 entries must fail", result.isFailure)
        } finally {
            manyEntriesFile.delete()
        }
    }

    @Test
    fun isMantisDataFile_rejectsUnknownUriWithNoNameAndNoStream() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(BackupManager.isMantisDataFile(context, Uri.parse("content://invalid.authority")))
    }
}
