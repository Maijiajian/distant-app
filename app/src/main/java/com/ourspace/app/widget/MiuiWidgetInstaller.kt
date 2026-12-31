package com.ourspace.app.widget

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.provider.Settings

/**
 * 小米 HyperOS / MIUI 桌面的一键添加小部件（走小米桌面自己的私有通道，不用在「小部件中心」里翻）。
 *
 * 原理：给 com.miui.home 的 InstallWidgetReceiver 发私有广播 INSTALL_WIDGET。
 * 前置条件是 AppOps 10017（OP_INSTALL_SHORTCUT，也就是 MIUI 权限页里的「桌面快捷方式」）已授权，
 * 没授权时先去权限页打开，回来再点一次即可。非小米机型会返回 UNSUPPORTED，调用方走标准 requestPinAppWidget。
 */
object MiuiWidgetInstaller {
    enum class Result { SENT, PERMISSION_REQUIRED, UNSUPPORTED, FAILED }

    enum class Size(val layout: String) { SMALL("2x2"), MEDIUM("4x2"), LARGE("4x4") }

    private const val ACTION_INSTALL_WIDGET = "com.miui.home.launcher.action.INSTALL_WIDGET"
    private const val MIUI_HOME = "com.miui.home"
    private const val INSTALL_RECEIVER = "com.miui.home.launcher.InstallWidgetReceiver"
    private const val OP_INSTALL_SHORTCUT = 10017
    private const val ACTION_APP_PERM_EDITOR = "miui.intent.action.APP_PERM_EDITOR"
    private const val SECURITY_CENTER = "com.miui.securitycenter"
    private const val PERM_EDITOR_CLASS = "com.miui.permcenter.permissions.PermissionsEditorActivity"

    private fun providerOf(context: Context, size: Size): ComponentName = ComponentName(
        context,
        when (size) {
            Size.SMALL -> MiuiWidget2x2::class.java
            Size.MEDIUM -> MiuiWidget4x2::class.java
            Size.LARGE -> MiuiWidget4x4::class.java
        }
    )

    private fun buildIntent(context: Context, size: Size): Intent {
        val cn = providerOf(context, size)
        return Intent(ACTION_INSTALL_WIDGET)
            .setClassName(MIUI_HOME, INSTALL_RECEIVER)
            .putExtra("miui.intent.extra.provider_component_name", cn)
            .putExtra("android.intent.extra.UID", Process.myUid())
            .putExtra("packageName", cn.packageName)
            .putExtra("className", cn.className)
            .putExtra("skipConfirmDialog", true)
            .putExtra("install-widget", true)
    }

    /** 这台手机的桌面支持这种一键添加吗（小米桌面在不在、InstallWidgetReceiver 在不在） */
    fun isSupported(context: Context): Boolean = try {
        val infos = context.packageManager.queryBroadcastReceivers(buildIntent(context, Size.MEDIUM), 0)
        !infos.isNullOrEmpty() && infos.any { it.activityInfo?.exported == true }
    } catch (_: Throwable) {
        false
    }

    /** AppOps 10017 = OP_INSTALL_SHORTCUT（MIUI「桌面快捷方式」权限） */
    fun hasShortcutPermission(context: Context): Boolean = try {
        val aom = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = AppOpsManager::class.java
            .getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
            .invoke(aom, OP_INSTALL_SHORTCUT, Process.myUid(), context.packageName)
        mode is Int && mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) {
        false
    }

    fun install(context: Context, size: Size): Result = try {
        val intent = buildIntent(context, size)
        if (!isSupported(context)) {
            Result.UNSUPPORTED
        } else if (!hasShortcutPermission(context)) {
            Result.PERMISSION_REQUIRED
        } else {
            context.sendBroadcast(intent)
            Result.SENT
        }
    } catch (_: Throwable) {
        Result.FAILED
    }

    /** 打开 MIUI 的权限页（找不到就退回系统的应用详情页） */
    fun permissionSettingsIntent(context: Context): Intent {
        val miui = Intent(ACTION_APP_PERM_EDITOR)
            .setClassName(SECURITY_CENTER, PERM_EDITOR_CLASS)
            .putExtra("extra_pkgname", context.packageName)
        return if (context.packageManager.queryIntentActivities(miui, 0).isNotEmpty()) {
            miui
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        }
    }
}
