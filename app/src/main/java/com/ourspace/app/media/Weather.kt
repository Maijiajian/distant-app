package com.ourspace.app.media

import android.content.Context
import android.net.Uri
import com.ourspace.app.data.AppJson
import com.ourspace.app.data.LocalStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

@Serializable
data class WeatherInfo(
    val city: String = "",
    val temp: Double = 0.0,
    val code: Int = 0,
    val high: Double = 0.0,
    val low: Double = 0.0,
    val sunrise: String = "",
    val sunset: String = "",
    val desc: String = "",
    val emoji: String = "🌤️",
    val ts: Long = 0
)

/** 免费无 Key 的天气 & 地理编码（Open-Meteo + BigDataCloud），带本地缓存 */
object WeatherRepo {
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()

    private suspend fun get(url: String): String? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder().url(url).header("User-Agent", "OurSpace/1.0 (Android)").build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun wmo(code: Int): Pair<String, String> = when (code) {
        0 -> "晴" to "☀️"
        1 -> "少云" to "🌤️"
        2 -> "多云" to "⛅"
        3 -> "阴" to "☁️"
        45, 48 -> "雾" to "🌫️"
        51, 53, 55, 56, 57 -> "毛毛雨" to "🌦️"
        61, 63, 65, 66, 67 -> "下雨" to "🌧️"
        71, 73, 75, 77 -> "下雪" to "❄️"
        80, 81, 82 -> "阵雨" to "🌦️"
        85, 86 -> "阵雪" to "🌨️"
        95, 96, 99 -> "雷雨" to "⛈️"
        else -> "多云" to "🌥️"
    }

    suspend fun fetchWeather(lat: Double, lon: Double, city: String): WeatherInfo? {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset" +
            "&timezone=auto&forecast_days=1"
        val body = get(url) ?: return null
        return try {
            val root = org.json.JSONObject(body)
            val cur = root.getJSONObject("current")
            val daily = root.getJSONObject("daily")
            val code = cur.optInt("weather_code", 0)
            val (desc, emoji) = wmo(code)
            WeatherInfo(
                city = city,
                temp = cur.optDouble("temperature_2m", 0.0),
                code = code,
                high = daily.getJSONArray("temperature_2m_max").optDouble(0, 0.0),
                low = daily.getJSONArray("temperature_2m_min").optDouble(0, 0.0),
                sunrise = daily.getJSONArray("sunrise").optString(0).substringAfter("T", ""),
                sunset = daily.getJSONArray("sunset").optString(0).substringAfter("T", ""),
                desc = desc, emoji = emoji, ts = System.currentTimeMillis()
            )
        } catch (e: Exception) {
            null
        }
    }

    suspend fun reverseGeocode(lat: Double, lon: Double): String? {
        val url = "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=$lat&longitude=$lon&localityLanguage=zh"
        val body = get(url) ?: return null
        return try {
            val o = org.json.JSONObject(body)
            val city = o.optString("city")
            val locality = o.optString("locality")
            val sub = o.optString("principalSubdivision")
            city.ifEmpty { locality }.ifEmpty { sub }.ifEmpty { null }
        } catch (e: Exception) {
            null
        }
    }

    /** 城市名 → (纬度, 经度)，用于“仅共享城市”的城市中心点估算与天气 */
    suspend fun geocodeCity(name: String): Pair<Double, Double>? {
        if (name.isBlank()) return null
        val url = "https://geocoding-api.open-meteo.com/v1/search?count=1&language=zh&format=json&name=" + Uri.encode(name)
        val body = get(url) ?: return null
        return try {
            val arr = org.json.JSONObject(body).optJSONArray("results") ?: return null
            if (arr.length() == 0) return null
            val o = arr.getJSONObject(0)
            o.getDouble("latitude") to o.getDouble("longitude")
        } catch (e: Exception) {
            null
        }
    }

    private val mapSerializer = MapSerializer(String.serializer(), WeatherInfo.serializer())

    fun cached(store: LocalStore): Map<String, WeatherInfo> {
        val raw = store.cachedWeather
        if (raw.isEmpty()) return emptyMap()
        return try {
            AppJson.decodeFromString(mapSerializer, raw)
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun saveCache(store: LocalStore, map: Map<String, WeatherInfo>) {
        try {
            store.cachedWeather = AppJson.encodeToString(mapSerializer, map)
        } catch (e: Exception) {
        }
    }
}
