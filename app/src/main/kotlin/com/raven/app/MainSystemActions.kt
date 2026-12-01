package com.raven.app

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import com.raven.app.feature.settings.AppLockSessionState
import com.raven.app.feature.settings.RavenUpdateInstaller
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class MainSystemActions(
    private val activity: MainActivity,
    private val lockState: () -> AppLockSessionState,
    private val postHostNotice: (String) -> Unit,
) {
    var pendingInstallApk: File? = null

    private val unknownSourcesLauncher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (RavenUpdateInstaller.canRequestPackageInstalls(activity)) {
            resumePendingInstall()
        } else {
            pendingInstallApk = null
        }
    }

    fun resumePendingInstall() {
        val apk = pendingInstallApk ?: return
        val lock = lockState()
        if (lock.lockInitialized && !lock.isLocked && RavenUpdateInstaller.canRequestPackageInstalls(activity)) {
            pendingInstallApk = null
            if (apk.isFile) startApkInstaller(apk)
        }
    }

    fun shareFiles(uris: List<Uri>, mimeType: String, subject: String) {
        if (uris.isEmpty()) return
        val resolvedMime = mimeType.ifBlank { "image/*" }
        val shareIntent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = resolvedMime
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = resolvedMime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
        }.apply {
            if (subject.isNotBlank()) {
                putExtra(Intent.EXTRA_SUBJECT, subject)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val clip = ClipData.newUri(activity.contentResolver, subject.ifBlank { "分享" }, uris.first())
            for (index in 1 until uris.size) {
                clip.addItem(ClipData.Item(uris[index]))
            }
            clipData = clip
        }

        runCatching {
            activity.startActivity(Intent.createChooser(shareIntent, subject.ifBlank { "分享" }))
        }.onFailure {
            postHostNotice("未找到可用的分享应用")
        }
    }

    fun openAppUpdateInstaller(apkFile: File) {
        if (!apkFile.isFile) {
            postHostNotice("未找到已校验的安装包文件")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !RavenUpdateInstaller.canRequestPackageInstalls(activity)
        ) {
            pendingInstallApk = apkFile
            runCatching {
                unknownSourcesLauncher.launch(
                    RavenUpdateInstaller.unknownSourcesPermissionIntent(activity),
                )
            }.onFailure {
                pendingInstallApk = null
                postHostNotice("无法打开安装未知应用权限页面")
            }
            return
        }
        startApkInstaller(apkFile)
    }

    private fun startApkInstaller(apkFile: File) {
        runCatching {
            activity.startActivity(RavenUpdateInstaller.createInstallIntent(activity, apkFile))
        }.onFailure {
            postHostNotice("无法启动系统安装程序")
        }
    }
}
