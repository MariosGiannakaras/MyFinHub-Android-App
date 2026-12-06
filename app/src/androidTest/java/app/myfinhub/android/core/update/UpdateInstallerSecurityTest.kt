package app.myfinhub.android.core.update

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageInstaller
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdateInstallerSecurityTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun unknownSourcePermissionIntent_isScopedToMyFinHubPackage() {
        val intent = PackageInstallerUpdateInstaller(context).permissionIntent()

        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, intent.action)
        assertEquals("package", intent.data?.scheme)
        assertEquals(context.packageName, intent.data?.schemeSpecificPart)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Test
    fun installStatusReceiver_isNotExported() {
        val component = ComponentName(context, UpdateInstallReceiver::class.java)
        val info = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getReceiverInfo(
                component,
                PackageManager.ComponentInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getReceiverInfo(component, 0)
        }

        assertFalse(info.exported)
    }


    @Test
    fun privateUpdaterKeepsUserInitiatedPackageInstallsButNoSilentUpdatePrivilege() {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
        val requested = info.requestedPermissions.orEmpty().toSet()
        assertTrue(Manifest.permission.REQUEST_INSTALL_PACKAGES in requested)
        assertFalse(Manifest.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION in requested)
    }

    @Test
    fun privateUpdaterSessionRequiresAndroidConfirmationBeforeAnyInstall() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        // No APK is staged or installed: inspect an abandoned session's
        // policy directly instead of merely asserting a hard-coded constant.
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(userConfirmedUpdateSessionParams(context.packageName, 1024L))
        try {
            val info = requireNotNull(installer.getSessionInfo(id))
            assertEquals(
                PackageInstaller.SessionParams.USER_ACTION_REQUIRED,
                info.requireUserAction,
            )
        } finally {
            installer.abandonSession(id)
        }
    }

    @Test
    fun modifiedCachedApkCannotPassVerificationAfterDownload() {
        val file = File(context.cacheDir, "tampered-update-test.apk")
        try {
            file.writeText("tampered-cached-update")
            val release = UpdateRelease(
                versionCode = 999999L,
                versionName = "synthetic",
                downloadUrl = "https://storage.example.test/storage/v1/object/authenticated/android-releases/test.apk",
                sha256 = "a".repeat(64),
                sizeBytes = file.length(),
                mandatory = false,
                notes = "test",
                publishedAt = "2026-11-14T12:00:00Z",
            )
            assertEquals(UpdateFailureKind.DOWNLOAD_DIGEST_MISMATCH, ApkVerifier(context).verify(file, release))
            assertEquals(
                UpdateFailureKind.DOWNLOAD_SIZE_MISMATCH,
                ApkVerifier(context).verify(file, release.copy(sizeBytes = file.length() + 1)),
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun installedApkCannotBeAcceptedAsFakeNewerUpdate() {
        val installedApk = File(context.applicationInfo.sourceDir)
        val installedInfo = if (Build.VERSION.SDK_INT >= 33) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        val release = UpdateRelease(
            versionCode = installedInfo.longVersionCode + 1,
            versionName = "synthetic-newer",
            downloadUrl = "https://storage.example.test/storage/v1/object/authenticated/android-releases/new/MyFinHub.apk",
            sha256 = MessageDigest.getInstance("SHA-256")
                .digest(installedApk.readBytes())
                .joinToString("") { "%02x".format(it) },
            sizeBytes = installedApk.length(),
            mandatory = false,
            notes = "test",
            publishedAt = "2026-09-03T12:00:00Z",
        )

        assertEquals(UpdateFailureKind.WRONG_VERSION, ApkVerifier(context).verify(installedApk, release))
    }


    @Test
    fun packageVerifierBlockIsPersistedSeparatelyFromGenericInstallerFailure() {
        val version = 10018L
        UpdateInstallStatusStore.clear(context)
        try {
            UpdateInstallReceiver().onReceive(
                context,
                Intent(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
                    .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_BLOCKED)
                    .putExtra(UpdateInstallReceiver.EXTRA_VERSION_CODE, version),
            )
            assertEquals(InstallStatus.BLOCKED to version, UpdateInstallStatusStore.read(context))

            // A late cancellation must not erase the earlier version's block.
            UpdateInstallReceiver().onReceive(
                context,
                Intent(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
                    .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED)
                    .putExtra(UpdateInstallReceiver.EXTRA_VERSION_CODE, version),
            )
            assertEquals(InstallStatus.BLOCKED to version, UpdateInstallStatusStore.read(context))
            UpdateInstallStatusStore.clearFailureForVersion(context, version)
            assertEquals(InstallStatus.BLOCKED to version, UpdateInstallStatusStore.read(context))

            // A new release's ordinary cancellation is distinct from a block.
            UpdateInstallReceiver().onReceive(
                context,
                Intent(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
                    .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED)
                    .putExtra(UpdateInstallReceiver.EXTRA_VERSION_CODE, version + 1),
            )
            assertEquals(InstallStatus.FAILURE to version + 1, UpdateInstallStatusStore.read(context))
            UpdateInstallStatusStore.clearFailureForVersion(context, version)
            assertEquals(InstallStatus.FAILURE to version + 1, UpdateInstallStatusStore.read(context))
            UpdateInstallStatusStore.clearFailureForVersion(context, version + 1)
            assertEquals(InstallStatus.NONE to -1L, UpdateInstallStatusStore.read(context))
        } finally {
            UpdateInstallStatusStore.clear(context)
        }
    }

    @Test
    fun pendingActionWithoutConfirmation_isRecoverableFailure() {
        UpdateInstallStatusStore.clear(context)
        try {
            UpdateInstallReceiver().onReceive(
                context,
                Intent(UpdateInstallReceiver.ACTION_INSTALL_STATUS)
                    .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
                    .putExtra(UpdateInstallReceiver.EXTRA_VERSION_CODE, 10020L),
            )
            assertEquals(InstallStatus.FAILURE to 10020L, UpdateInstallStatusStore.read(context))
        } finally {
            UpdateInstallStatusStore.clear(context)
        }
    }

    @Test
    fun installStatusStore_isAppLocalAndClearable() {
        UpdateInstallStatusStore.clear(context)
        UpdateInstallStatusStore.write(context, InstallStatus.FAILURE, 42L)

        assertEquals(InstallStatus.FAILURE to 42L, UpdateInstallStatusStore.read(context))

        UpdateInstallStatusStore.clear(context)
        assertEquals(InstallStatus.NONE to -1L, UpdateInstallStatusStore.read(context))
    }
}
