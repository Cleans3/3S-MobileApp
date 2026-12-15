package shelftap.android.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.io.File
import shelftap.android.ShelfTapApp

interface ApkInstallerGateway {
    fun canRequestPackageInstalls(): Boolean
    fun manageUnknownSourcesIntent(): Intent
    fun install(apkFile: File)
}

/**
 * Installs a verified APK through Android's [PackageInstaller] session API (no FileProvider).
 * Session status arrives asynchronously in [UpdateInstallReceiver].
 */
class AndroidApkInstaller(private val context: Context) : ApkInstallerGateway {
    override fun canRequestPackageInstalls(): Boolean = context.packageManager.canRequestPackageInstalls()

    override fun manageUnknownSourcesIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"),
    )

    override fun install(apkFile: File) {
        val installer = context.packageManager.packageInstaller
        val sizeBytes = apkFile.length()
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (sizeBytes > 0L) setSize(sizeBytes)
        }
        val sessionId = installer.createSession(params)
        var committed = false
        try {
            installer.openSession(sessionId).use { session ->
                apkFile.inputStream().use { input ->
                    session.openWrite("shelftap.apk", 0, if (sizeBytes > 0L) sizeBytes else -1L).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val statusIntent = Intent(context, UpdateInstallReceiver::class.java).apply {
                    action = UpdateInstallReceiver.ACTION_INSTALL_STATUS
                    setPackage(context.packageName)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pendingIntent = PendingIntent.getBroadcast(context, sessionId, statusIntent, flags)
                session.commit(pendingIntent.intentSender)
                committed = true
            }
        } finally {
            if (!committed) {
                runCatching { installer.abandonSession(sessionId) }
            }
        }
    }
}

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_STATUS) return
        val manager = (context.applicationContext as? ShelfTapApp)?.container?.updateManager ?: return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    manager.onInstallPendingUserAction(confirmIntent)
                } else {
                    manager.onInstallFailed()
                }
            }
            PackageInstaller.STATUS_SUCCESS -> manager.onInstallSucceeded()
            PackageInstaller.STATUS_FAILURE_ABORTED -> manager.onInstallCancelled()
            else -> manager.onInstallFailed()
        }
    }

    companion object {
        const val ACTION_INSTALL_STATUS = "shelftap.android.update.INSTALL_STATUS"
    }
}
