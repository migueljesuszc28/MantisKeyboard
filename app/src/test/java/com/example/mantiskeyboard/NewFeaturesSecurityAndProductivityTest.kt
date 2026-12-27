package com.example.mantiskeyboard

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.preferencesOf
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.data.model.CredentialItem
import com.example.mantiskeyboard.data.model.QuickActionId
import com.example.mantiskeyboard.data.model.TextShortcut
import com.example.mantiskeyboard.data.repository.BackupManager
import com.example.mantiskeyboard.data.repository.BackupPasswordRequiredException
import com.example.mantiskeyboard.data.repository.BackupWrongPasswordException
import com.example.mantiskeyboard.data.repository.CredentialsManager
import com.example.mantiskeyboard.data.repository.TextShortcutsManager
import com.example.mantiskeyboard.data.repository.ThemeUtils
import com.example.mantiskeyboard.logic.engine.QuickMathEvaluator
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class NewFeaturesSecurityAndProductivityTest {

    @After
    fun tearDown() {
        CredentialsManager.testSecretKeyOverride = null
    }

    // --- 1. Bóveda AES-256-GCM en CredentialsManager ---

    @Test
    fun credentialsVault_encryptsAndDecryptsRoundTripAndDetectsTampering() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        CredentialsManager.testSecretKeyOverride = keyGen.generateKey()

        val vaultFile = File(context.filesDir, "credentials_vault.enc")
        vaultFile.delete()

        val item = CredentialItem(
            id = "cred-1",
            title = "GitHub",
            username = "mantis@example.com",
            password = "S3cur3!Password#2026"
        )
        CredentialsManager.saveCredential(context, item)

        assertTrue("Vault file must be created", vaultFile.exists())
        val rawBytes = vaultFile.readBytes()
        val rawText = rawBytes.toString(Charsets.ISO_8859_1)
        assertTrue("Vault file must start with MANTISVAULT1 magic", rawText.startsWith("MANTISVAULT1"))
        assertFalse("Password must never appear in plaintext on disk", rawText.contains("S3cur3!Password#2026"))
        assertFalse("Username must never appear in plaintext on disk", rawText.contains("mantis@example.com"))

        val loaded = CredentialsManager.getAllCredentials(context)
        assertEquals(1, loaded.size)
        assertEquals("GitHub", loaded[0].title)
        assertEquals("mantis@example.com", loaded[0].username)
        assertEquals("S3cur3!Password#2026", loaded[0].password)

        // Delete & verify empty
        CredentialsManager.deleteCredential(context, "cred-1")
        assertTrue(CredentialsManager.getAllCredentials(context).isEmpty())

        // Verify tampered ciphertext is rejected by AES-GCM tag authentication
        CredentialsManager.saveCredential(context, item)
        val corrupted = vaultFile.readBytes()
        corrupted[corrupted.lastIndex] = (corrupted.last().toInt() xor 0xFF).toByte()
        vaultFile.writeBytes(corrupted)
        var tamperingRejected = false
        try {
            CredentialsManager.getAllCredentials(context)
        } catch (_: javax.crypto.AEADBadTagException) {
            tamperingRejected = true
        }
        assertTrue("Tampered AES-GCM ciphertext must throw AEADBadTagException", tamperingRejected)
    }

    // --- 2. Copias de seguridad cifradas (.mantisdata) + restauración de atajos ---

    @Test
    fun backupManager_encryptedRoundTripAndPasswordValidation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        TextShortcutsManager.clearAllShortcuts(context)
        TextShortcutsManager.saveShortcut(
            context,
            TextShortcut(id = "sc-1", trigger = "@@", expansion = "hola@mantis.dev")
        )

        val backupFile = File.createTempFile("encrypted_test", ".mantisdata", context.cacheDir)
        try {
            val exportRes = BackupManager.exportBackup(
                context = context,
                destinationUri = Uri.fromFile(backupFile),
                password = "MiPasswordFuerte123"
            )
            assertTrue("Encrypted export failed: ${exportRes.exceptionOrNull()}", exportRes.isSuccess)
            assertTrue("Backup must be detected as encrypted", BackupManager.isEncryptedBackup(context, Uri.fromFile(backupFile)))

            // Confirm plaintext shortcut does not leak in encrypted blob
            val rawEncrypted = backupFile.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(rawEncrypted.contains("hola@mantis.dev"))

            // Wipe shortcuts before testing import
            TextShortcutsManager.clearAllShortcuts(context)
            assertNull(TextShortcutsManager.findExpansion("@@"))

            // 1) Importing without password -> BackupPasswordRequiredException
            val noPassRes = BackupManager.importBackup(context, Uri.fromFile(backupFile), password = null)
            assertTrue(noPassRes.isFailure)
            assertTrue(
                "Expected BackupPasswordRequiredException but got ${noPassRes.exceptionOrNull()}",
                noPassRes.exceptionOrNull() is BackupPasswordRequiredException
            )

            // 2) Importing with wrong password -> BackupWrongPasswordException
            val wrongPassRes = BackupManager.importBackup(context, Uri.fromFile(backupFile), password = "wrong-password")
            assertTrue(wrongPassRes.isFailure)
            assertTrue(
                "Expected BackupWrongPasswordException but got ${wrongPassRes.exceptionOrNull()}",
                wrongPassRes.exceptionOrNull() is BackupWrongPasswordException
            )

            // 3) Importing with correct password -> succeeds and restores shortcuts
            val okRes = BackupManager.importBackup(context, Uri.fromFile(backupFile), password = "MiPasswordFuerte123")
            assertTrue("Expected encrypted import to succeed: ${okRes.exceptionOrNull()}", okRes.isSuccess)
            assertEquals("hola@mantis.dev", TextShortcutsManager.findExpansion("@@"))
        } finally {
            backupFile.delete()
        }
    }

    // --- 3. Atajos de texto (TextShortcutsManager) ---

    @Test
    fun textShortcutsManager_crudAndCaseInsensitiveLookup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        TextShortcutsManager.clearAllShortcuts(context)

        TextShortcutsManager.saveShortcut(
            context,
            TextShortcut(id = "1", trigger = "dir@", expansion = "Calle Principal 123, Ciudad")
        )
        assertTrue(TextShortcutsManager.hasTrigger("DIR@"))
        assertEquals("Calle Principal 123, Ciudad", TextShortcutsManager.findExpansion("dir@"))
        assertEquals("Calle Principal 123, Ciudad", TextShortcutsManager.findExpansion("  DIR@ "))

        // Update existing by trigger (case-insensitive)
        TextShortcutsManager.saveShortcut(
            context,
            TextShortcut(id = "2", trigger = "DIR@", expansion = "Avenida Central 456")
        )
        assertEquals(1, TextShortcutsManager.getAllShortcuts(context).size)
        assertEquals("Avenida Central 456", TextShortcutsManager.findExpansion("dir@"))

        // Reload from disk preserves persistence
        TextShortcutsManager.reloadFromDisk(context)
        assertEquals("Avenida Central 456", TextShortcutsManager.findExpansion("dir@"))

        // Delete
        val idToDelete = TextShortcutsManager.getAllShortcuts(context).first().id
        TextShortcutsManager.deleteShortcut(context, idToDelete)
        assertFalse(TextShortcutsManager.hasTrigger("dir@"))
        assertNull(TextShortcutsManager.findExpansion("dir@"))
    }

    // --- 4. Calculadora rápida en sugerencias (QuickMathEvaluator) ---

    @Test
    fun quickMathEvaluator_evaluatesValidExpressionsAndRejectsAmbiguousPatterns() {
        val mulEq = QuickMathEvaluator.evaluate("45*3=")
        assertNotNull(mulEq)
        assertEquals("135", mulEq!!.formattedResult)
        assertTrue(mulEq.endsWithEquals)

        val mulNoEq = QuickMathEvaluator.evaluate("25*4")
        assertNotNull(mulNoEq)
        assertEquals("100", mulNoEq!!.formattedResult)
        assertFalse(mulNoEq.endsWithEquals)

        val parens = QuickMathEvaluator.evaluate("(10+5)*2")
        assertNotNull(parens)
        assertEquals("30", parens!!.formattedResult)

        val commaDecimal = QuickMathEvaluator.evaluate("2,5*4=")
        assertNotNull(commaDecimal)
        assertEquals("10", commaDecimal!!.formattedResult)

        val percent = QuickMathEvaluator.evaluate("200*15%=")
        assertNotNull(percent)
        assertEquals("30", percent!!.formattedResult)

        val divWithEq = QuickMathEvaluator.evaluate("10/4=")
        assertNotNull(divWithEq)
        assertEquals("2.5", divWithEq!!.formattedResult)

        // Division by zero -> null
        assertNull(QuickMathEvaluator.evaluate("10/0="))

        // Avoid false positives on dates & phone numbers without '='
        assertNull(QuickMathEvaluator.evaluate("12/05/2026"))
        assertNull(QuickMathEvaluator.evaluate("555-1234"))
        assertNull(QuickMathEvaluator.evaluate("12345"))
    }

    // --- 5. Tema automático Día / Noche (ThemeUtils.resolveEffectiveThemeId) ---

    @Test
    fun resolveEffectiveThemeId_respectsAutoDayNightPairAndManualOverride() {
        val autoPrefs = preferencesOf(
            ThemeUtils.KEYBOARD_THEME to "mantis_green",
            ThemeUtils.AUTO_DAY_NIGHT_THEME_ENABLED to true,
            ThemeUtils.DAY_THEME_ID to "light",
            ThemeUtils.NIGHT_THEME_ID to "amoled"
        )
        assertEquals("light", ThemeUtils.resolveEffectiveThemeId(autoPrefs, isNightMode = false))
        assertEquals("amoled", ThemeUtils.resolveEffectiveThemeId(autoPrefs, isNightMode = true))

        val manualPrefs = preferencesOf(
            ThemeUtils.KEYBOARD_THEME to "mantis_green",
            ThemeUtils.AUTO_DAY_NIGHT_THEME_ENABLED to false,
            ThemeUtils.DAY_THEME_ID to "light",
            ThemeUtils.NIGHT_THEME_ID to "amoled"
        )
        assertEquals("mantis_green", ThemeUtils.resolveEffectiveThemeId(manualPrefs, isNightMode = false))
        assertEquals("mantis_green", ThemeUtils.resolveEffectiveThemeId(manualPrefs, isNightMode = true))
    }

    // --- 6. Acciones rápidas nuevas en orden del panel ---

    @Test
    fun quickActionId_parsePanelOrder_includesOneHandedTextEditAndIncognito() {
        val legacyCsv = "settings,themes,clipboard,passwords"
        val parsed = QuickActionId.parsePanelOrder(legacyCsv)

        assertTrue(QuickActionId.ONE_HANDED in parsed)
        assertTrue(QuickActionId.TEXT_EDIT in parsed)
        assertTrue(QuickActionId.INCOGNITO in parsed)
        assertEquals(parsed.size, parsed.distinct().size)
    }
}
