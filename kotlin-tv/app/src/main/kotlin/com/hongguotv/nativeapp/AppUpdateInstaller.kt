// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.hongguotv.core.AppUpdate
import com.hongguotv.core.UpdateFiles
import java.io.File
import java.io.IOException

/**
 * 更新包的最后一道闸门：下载完先校验，安装前再校验一次。
 * 包名、版本号、最低系统版本、SHA-256 与签名证书任一不符都直接拒绝。
 */
internal object AppUpdateInstaller {

    @Suppress("DEPRECATION")
    fun validate(context: Context, apk: File, update: AppUpdate) {
        if (!UpdateFiles.verify(apk, update)) throw IOException("安装包校验未通过，请重新下载")
        val pm = context.packageManager
        // API 28/29 只有带 GET_SIGNATURES 才会收集证书，仅传 GET_SIGNING_CERTIFICATES 会让 signingInfo 为空。
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val candidate = pm.getPackageArchiveInfo(apk.path, flags) ?: throw IOException("安装包无法识别")
        val installed = pm.getPackageInfo(context.packageName, flags)
        val version = if (Build.VERSION.SDK_INT >= 28) candidate.longVersionCode else candidate.versionCode.toLong()
        fun signers(info: android.content.pm.PackageInfo) =
            ((if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else null) ?: info.signatures)
                ?.map { it.toCharsString() }?.toSet().orEmpty()
        if (candidate.packageName != context.packageName ||
            version != update.versionCode ||
            candidate.versionName != update.versionName ||
            version <= BuildConfig.VERSION_CODE ||
            // ApplicationInfo.minSdkVersion 是 API 24 才有的字段；API 23 上跳过此项，
            // 目标包若要求更高系统版本，系统安装器自身会拒绝安装。
            (Build.VERSION.SDK_INT >= 24 && candidate.applicationInfo?.minSdkVersion != update.minSdk) ||
            signers(installed).isEmpty() ||
            signers(installed) != signers(candidate)
        ) {
            throw IOException("新版包名、版本或签名不匹配，已阻止安装")
        }
    }

    /** 版本更新包：先校验签名/版本，再走通用安装流程。 */
    fun install(activity: Activity, apk: File, update: AppUpdate): Boolean {
        validate(context = activity, apk = apk, update = update)
        return installApk(activity, apk)
    }

    /**
     * 通用 APK 安装（版本更新 / 局域网「传送文件」收到的 APK 共用）：
     * 自动检查并申请「安装未知应用」权限，再拉起系统安装器（由用户点确认，不会静默安装）。
     *
     * @return true 表示已经拉起系统安装器；false 表示先跳到了「允许安装未知应用」页面。
     */
    fun installApk(activity: Activity, apk: File): Boolean {
        if (!apk.isFile) throw IOException("安装包不存在，请重新传输")
        // canRequestPackageInstalls() 是 API 26 才有的「安装未知应用」权限检查；
        // Android 6/7（API 23-25）无此限制，直接跳过。
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            val permissionIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}"),
            )
            // 很多 TV 系统裁剪了「允许安装未知应用」设置页，直接 startActivity 会抛
            // ActivityNotFoundException。先探测：有页面才跳，没有就继续尝试拉起安装器。
            if (permissionIntent.resolveActivity(activity.packageManager) != null &&
                runCatching { activity.startActivity(permissionIntent) }.isSuccess
            ) {
                return false
            }
        }
        val installIntent = runCatching {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.updates", apk)
            // Android 14–16 对安装器 Intent 的路由更严格：ACTION_VIEW + 只读 URI + ClipData。
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .apply { clipData = ClipData.newRawUri("红果TV 安装包", uri) }
        }.getOrNull() ?: throw IOException("安装包无法读取，请重新传输后再试")

        // 探测 + 启动都兜住，任何失败都转成人话，不把系统英文异常抛给界面。
        val ok = installIntent.resolveActivity(activity.packageManager) != null &&
            runCatching { activity.startActivity(installIntent) }.isSuccess
        if (!ok) throw IOException("这台设备没有可用的安装程序，请在系统设置中允许本应用安装未知应用后重试")
        return true
    }

    /** 应用是否已获得「安装未知应用」权限（API 26 以下天然具备）。 */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()
}
