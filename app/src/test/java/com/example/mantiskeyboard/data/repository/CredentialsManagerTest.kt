package com.example.mantiskeyboard.data.repository

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.mantiskeyboard.data.model.CredentialItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class CredentialsManagerTest {

    @After
    fun tearDown() {
        CredentialsManager.setKeyboardUnlocked(false)
    }

    @Test
    fun keyboardUnlockedState_togglesCorrectly() {
        CredentialsManager.setKeyboardUnlocked(false)
        assertFalse(CredentialsManager.isKeyboardUnlocked.value)

        CredentialsManager.setKeyboardUnlocked(true)
        assertTrue(CredentialsManager.isKeyboardUnlocked.value)

        CredentialsManager.setKeyboardUnlocked(false)
        assertFalse(CredentialsManager.isKeyboardUnlocked.value)
    }

    @Test
    fun requireBiometricKeyboardPreference_persistsInDataStore() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(CredentialsManager.getRequireBiometricKeyboardFlow(context).first())

        CredentialsManager.setRequireBiometricKeyboard(context, true)
        assertTrue(CredentialsManager.getRequireBiometricKeyboardFlow(context).first())

        CredentialsManager.setRequireBiometricKeyboard(context, false)
        assertFalse(CredentialsManager.getRequireBiometricKeyboardFlow(context).first())
    }

    @Test
    fun saveAndImportCredentials_neverFallbackToPlaintextWhenKeystoreUnavailable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var threwSecurityException = false
        try {
            CredentialsManager.saveCredential(
                context,
                CredentialItem(title = "Test", username = "user", password = "secret")
            )
        } catch (_: SecurityException) {
            threwSecurityException = true
        }
        assertTrue("Encrypted storage must throw SecurityException instead of falling back to plaintext", threwSecurityException)

        val csvFile = File.createTempFile("creds_test", ".csv", context.cacheDir)
        try {
            csvFile.writeText("name,url,username,password\nSite,https://example.com,u,p\n")
            val result = CredentialsManager.importFromCsv(context, Uri.fromFile(csvFile))
            assertTrue("CSV import must fail when encrypted prefs cannot be created", result.isFailure)
        } finally {
            csvFile.delete()
        }
    }
}
