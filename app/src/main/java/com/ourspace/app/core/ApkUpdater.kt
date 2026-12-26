package com.ourspace.app.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

object ApkUpdater {
    /** 调起系统安装器；返回非空字符串表示需要用户先做一步操作（已为其打开设置页） */
    fun install(ctx: Context, apk: File): String? {
        return try {
            if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
                val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
                return "请在打开的页面里允许「安装未知应用」，然后回到 App 再点一次「下载并安装」"
            }
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", apk)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
            }
            ctx.startActivity(i)
            null
        } catch (e: Exception) {
            "无法启动安装器：${e.message}"
        }
    }
}
