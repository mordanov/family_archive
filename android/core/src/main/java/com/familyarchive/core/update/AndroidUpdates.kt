package com.familyarchive.core.update

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

class AndroidUpdateDevice(private val context: Context) : UpdateDevice {
    private val packages get() = context.packageManager

    override val currentVersion: Long
        get() = PackageInfoCompat.getLongVersionCode(packages.getPackageInfo(context.packageName, 0))

    override val apkFile = File(context.cacheDir, "updates/update.apk")

    override fun isNewerBuildOfThisApp(apk: File, version: Long): Boolean {
        val info = packages.getPackageArchiveInfo(apk.path, 0) ?: return false
        return info.packageName == context.packageName && PackageInfoCompat.getLongVersionCode(info) >= version
    }

    override fun canInstall() = packages.canRequestPackageInstalls()
}

fun updateController(context: Context, kind: AppKind, scope: CoroutineScope): UpdateController {
    val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    val source = UpdateSource(http, kind)
    return UpdateController(source::newerThan, source::download, AndroidUpdateDevice(context.applicationContext), scope)
}

/** Runs [step] from this screen; false when the device has no screen for it. */
fun Activity.perform(step: InstallStep): Boolean = when (step) {
    is InstallStep.LaunchInstaller -> {
        val uri = FileProvider.getUriForFile(this, "$packageName.updates", step.apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        tryStart(intent)
    }
    // Some TV vendor shells lack the per-app switch; the general security screen is the fallback.
    InstallStep.AskPermission ->
        tryStart(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) ||
            tryStart(Intent(Settings.ACTION_SECURITY_SETTINGS))
}

private fun Activity.tryStart(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (e: ActivityNotFoundException) {
    false
}
