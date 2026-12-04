package com.raven.app

import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.feature.settings.AndroidApkSignatureVerifier
import com.raven.app.feature.settings.RavenAppInfo
import com.raven.app.feature.settings.UpdateVerificationException
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RavenApkVerificationAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val installed = RavenAppInfo.fromContext(context)
    private val installedApk = File(context.applicationInfo.sourceDir)
    private val releaseTag = "v${installed.versionName}"

    // Compare the real archive to an injected older version without installing an update.
    private val olderInstall = installed.copy(versionCode = installed.versionCode - 1)
    private val releaseMode = olderInstall.copy(isDebug = false)

    @Before
    fun requireDebugApk() {
        check(installed.isDebug) { "This test requires the installed Raven Debug APK" }
    }

    @Test
    fun releaseModeAcceptsMatchingFingerprintFromInstalledDebugApk() {
        verify(releaseMode.copy(releaseCertSha256 = installedCertificateFingerprint()))
    }

    @Test
    fun releaseModeRejectsMissingOrWrongFingerprint() {
        val actual = installedCertificateFingerprint()
        val wrongFirstDigit = if (actual.first() == '0') '1' else '0'
        val wrong = "$wrongFirstDigit${actual.drop(1)}"

        assertRejected("签名校验未通过", releaseMode)
        assertRejected("签名校验未通过", releaseMode.copy(releaseCertSha256 = wrong))
    }

    @Test
    fun debugModeAcceptsItsOwnSignerWithoutReleaseFingerprint() {
        verify(olderInstall)
    }

    @Test
    fun rejectsDifferentPackage() {
        val testApk = File(instrumentation.context.applicationInfo.sourceDir)
        assertRejected("安装包包名", olderInstall, apk = testApk)
    }

    @Test
    fun rejectsSameOrLowerVersionCode() {
        assertRejected("必须高于", installed)
        assertRejected("必须高于", installed.copy(versionCode = installed.versionCode + 1))
    }

    @Test
    fun rejectsVersionNameDifferentFromReleaseTag() {
        assertRejected("版本名", olderInstall, tag = "$releaseTag.1")
    }

    private fun verify(info: RavenAppInfo, apk: File = installedApk, tag: String = releaseTag) {
        AndroidApkSignatureVerifier(context, info).verify(apk, tag)
    }

    private fun assertRejected(
        reason: String,
        info: RavenAppInfo,
        apk: File = installedApk,
        tag: String = releaseTag,
    ) {
        val failure = assertThrows(UpdateVerificationException::class.java) { verify(info, apk, tag) }
        assertTrue(failure.message, failure.message.orEmpty().contains(reason))
    }

    @Suppress("DEPRECATION")
    private fun installedCertificateFingerprint(): String {
        val pm = context.packageManager
        val signers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(installed.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners
        } else {
            pm.getPackageInfo(installed.packageName, PackageManager.GET_SIGNATURES).signatures
        }
        val signature = requireNotNull(signers).single()
        return MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).toHexString()
    }
}
