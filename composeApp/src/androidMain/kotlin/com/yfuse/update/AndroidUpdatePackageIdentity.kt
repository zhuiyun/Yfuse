package com.yfuse.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/**
 * Checks the archive's package, actual version and signing certificates before launching the
 * installer. A manifest cannot relabel another app or an older APK as the expected update.
 */
internal fun apkMatchesInstalledUpdate(
    context: Context,
    apk: File,
    expectedVersionCode: Int,
): Boolean =
    runCatching {
        val packageManager = context.packageManager
        val installed = packageManager.getPackageInfo(context.packageName, SIGNING_FLAGS)
        val archive = packageManager.getPackageArchiveInfo(apk.absolutePath, SIGNING_FLAGS)
        isExpectedUpdatePackage(
            installed =
                UpdatePackageIdentity(
                    packageName = context.packageName,
                    versionCode = installed.updateVersionCode,
                    signerDigests = packageManager.signerDigests(installed),
                ),
            candidate =
                archive?.let {
                    UpdatePackageIdentity(
                        packageName = it.packageName.orEmpty(),
                        versionCode = it.updateVersionCode,
                        signerDigests = packageManager.signerDigests(it),
                    )
                },
            expectedVersionCode = expectedVersionCode,
        )
    }.getOrDefault(false)

private val SIGNING_FLAGS: Int = updateSigningFlags(Build.VERSION.SDK_INT)

/**
 * Flags that read the signing certificates of both the installed app and a downloaded APK.
 *
 * Android 9 and 10 collect an archive's certificates in getPackageArchiveInfo only when
 * GET_SIGNATURES is set. With GET_SIGNING_CERTIFICATES alone the archive's signingInfo stayed
 * null, so every downloaded update looked unsigned, was deleted, and was downloaded again.
 */
@Suppress("DEPRECATION")
internal fun updateSigningFlags(sdkInt: Int): Int =
    when {
        sdkInt >= Build.VERSION_CODES.R -> PackageManager.GET_SIGNING_CERTIFICATES
        sdkInt >= Build.VERSION_CODES.P ->
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        else -> PackageManager.GET_SIGNATURES
    }

@Suppress("DEPRECATION")
private fun PackageManager.signerDigests(info: PackageInfo): Set<String> {
    val signatures =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // An Android 9/10 archive may carry only the legacy signatures (see updateSigningFlags).
            info.signingInfo?.let { signingInfo ->
                if (signingInfo.hasMultipleSigners()) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo.signingCertificateHistory
                }
            } ?: info.signatures
        } else {
            info.signatures
        } ?: return emptySet()
    val digest = MessageDigest.getInstance("SHA-256")
    return signatures
        .map { signature ->
            digest.digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
}
