package com.ourspace.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.ourspace.app.data.SpaceRepository
import okhttp3.OkHttpClient
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class App : Application(), ImageLoaderFactory {
    lateinit var repo: SpaceRepository
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        installCrashLogger()
        repo = SpaceRepository(this)
        repo.init()
    }

    /** 桌面小组件等场景要用仓库，但可能在 init 完成前被调用 */
    fun repoOrNull(): SpaceRepository? = if (::repo.isInitialized) repo else null

    companion object {
        @Volatile
        var instance: App? = null
    }

    /**
     * 崩溃日志：出问题时写一份纯文本到 filesDir/crash/last-crash.txt，
     * 下次打开「我们 → 关于/更新」就能看到并复制出来（不写任何密钥、口令、消息内容）。
     */
    private fun installCrashLogger() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val dir = File(filesDir, "crash").apply { mkdirs() }
                val sw = StringWriter()
                PrintWriter(sw).use { pw ->
                    pw.println("time: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date()))
                    pw.println("version: " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")")
                    pw.println("thread: " + t.name)
                    pw.println("device: " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL + " / Android " + android.os.Build.VERSION.RELEASE)
                    e.printStackTrace(pw)
                }
                File(dir, "last-crash.txt").writeText(sw.toString().take(20000))
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(t, e)
        }
    }

    override fun newImageLoader(): ImageLoader {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", "OurSpace/${BuildConfig.VERSION_NAME} (Android)")
                    .build()
                chain.proceed(req)
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .crossfade(true)
            .build()
    }
}
