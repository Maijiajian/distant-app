package com.ourspace.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.ourspace.app.data.SpaceRepository
import okhttp3.OkHttpClient

class App : Application(), ImageLoaderFactory {
    lateinit var repo: SpaceRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repo = SpaceRepository(this)
        repo.init()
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
