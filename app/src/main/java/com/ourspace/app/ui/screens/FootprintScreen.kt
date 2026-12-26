package com.ourspace.app.ui.screens

import android.Manifest
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ourspace.app.core.Crypto
import com.ourspace.app.core.Dates
import com.ourspace.app.core.Geo
import com.ourspace.app.core.LocationHelper
import com.ourspace.app.data.GeoPoint
import com.ourspace.app.data.LocationShare
import com.ourspace.app.data.SpaceRepository
import com.ourspace.app.media.WeatherInfo
import com.ourspace.app.media.WeatherRepo
import com.ourspace.app.ui.components.AvatarView
import com.ourspace.app.ui.components.CuteBackground
import com.ourspace.app.ui.components.CuteButton
import com.ourspace.app.ui.components.CuteDatePickerDialog
import com.ourspace.app.ui.components.CuteDialog
import com.ourspace.app.ui.components.CuteTextField
import com.ourspace.app.ui.components.EmojiRound
import com.ourspace.app.ui.components.GlassCard
import com.ourspace.app.ui.components.PillTag
import com.ourspace.app.ui.components.SectionTitle
import com.ourspace.app.ui.components.drawHeart
import com.ourspace.app.ui.components.drawSparkle
import com.ourspace.app.ui.components.mainToast
import com.ourspace.app.ui.components.relativeTime
import com.ourspace.app.ui.theme.LocalCute
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.tan

data class LatLon(val lat: Double, val lon: Double)
data class MapMarker(val lat: Double, val lon: Double, val avatar: String? = null, val emoji: String = "📍")

private fun latLonToWorld(lat: Double, lon: Double, zoom: Int, tilePx: Float): Offset {
    val scale = tilePx * (1 shl zoom)
    val x = ((lon + 180.0) / 360.0 * scale).toFloat()
    val latRad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
    val y = ((1.0 - ln(tan(latRad) + 1.0 / kotlin.math.cos(latRad)) / Math.PI) / 2.0 * scale).toFloat()
    return Offset(x, y)
}

private fun worldToLatLon(p: Offset, zoom: Int, tilePx: Float): LatLon {
    val scale = tilePx * (1 shl zoom)
    val lon = p.x.toDouble() / scale * 360.0 - 180.0
    val n = Math.PI - 2.0 * Math.PI * p.y.toDouble() / scale
    val lat = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(n)))
    return LatLon(lat, lon)
}

@Composable
fun OsmMap(
    modifier: Modifier,
    initCenter: LatLon,
    initZoom: Int,
    markers: List<MapMarker>,
    repo: SpaceRepository,
    recenterKey: Int = 0,
    mapSource: String = "amap",
    onCameraChange: (LatLon, Int) -> Unit = { _, _ -> }
) {
    val c = LocalCute.current
    var center by remember { mutableStateOf(initCenter) }
    var zoom by remember { mutableStateOf(initZoom) }
    LaunchedEffect(initCenter, initZoom, recenterKey) {
        center = initCenter
        zoom = initZoom
    }
    var zoomAccum by remember { mutableStateOf(1f) }
    val density = LocalDensity.current
    val tileDp = 256.dp
    val tilePx = with(density) { tileDp.toPx() }
    // 高德瓦片使用 GCJ-02 坐标系；我们内部统一存 WGS-84，在这里做投影换算
    val useGcj = mapSource == "amap"
    fun toTile(lat: Double, lon: Double): Pair<Double, Double> =
        if (useGcj) com.ourspace.app.core.Coord.wgs84ToGcj02(lat, lon) else (lat to lon)
    fun fromTile(lat: Double, lon: Double): LatLon {
        if (!useGcj) return LatLon(lat, lon)
        val (a, b) = com.ourspace.app.core.Coord.gcj02ToWgs84(lat, lon)
        return LatLon(a, b)
    }
    val maxZoom = if (useGcj) 18 else 17

    BoxWithConstraints(
        modifier
            .clip(RoundedCornerShape(26.dp))
            .background(if (c.dark) Color(0xFF2A2440) else Color(0xFFDCEBF7))
            .pointerInput(zoom, mapSource) {
                detectTransformGestures { _, pan, zoomChange, _ ->
                    val ct = toTile(center.lat, center.lon)
                    val centerPx = latLonToWorld(ct.first, ct.second, zoom, tilePx)
                    val moved = Offset(centerPx.x - pan.x, centerPx.y - pan.y)
                    val tileLL = worldToLatLon(moved, zoom, tilePx)
                    center = fromTile(tileLL.lat, tileLL.lon)
                    zoomAccum *= zoomChange
                    if (zoomAccum > 1.45f && zoom < maxZoom) {
                        zoom += 1
                        zoomAccum = 1f
                    } else if (zoomAccum < 0.7f && zoom > 3) {
                        zoom -= 1
                        zoomAccum = 1f
                    }
                    onCameraChange(center, zoom)
                }
            }
    ) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val ct = toTile(center.lat, center.lon)
        val centerPx = latLonToWorld(ct.first, ct.second, zoom, tilePx)
        val screenCenter = Offset(wPx / 2f, hPx / 2f)
        val n = 1 shl zoom
        val tx0 = floor((centerPx.x - wPx / 2) / tilePx).toInt().coerceAtLeast(0)
        val tx1 = floor((centerPx.x + wPx / 2) / tilePx).toInt().coerceAtMost(n - 1)
        val ty0 = floor((centerPx.y - hPx / 2) / tilePx).toInt().coerceAtLeast(0)
        val ty1 = floor((centerPx.y + hPx / 2) / tilePx).toInt().coerceAtMost(n - 1)

        for (tx in tx0..tx1) {
            for (ty in ty0..ty1) {
                val origin = Offset(tx * tilePx - centerPx.x + screenCenter.x, ty * tilePx - centerPx.y + screenCenter.y)
                val tileUrl = if (useGcj) {
                    val server = ((tx + ty) % 4 + 4) % 4 + 1
                    "https://webrd0$server.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=$tx&y=$ty&z=$zoom"
                } else {
                    "https://tile.openstreetmap.org/$zoom/$tx/$ty.png"
                }
                AsyncImage(
                    model = tileUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .offset { IntOffset(origin.x.roundToInt(), origin.y.roundToInt()) }
                        .size(tileDp)
                )
            }
        }

        val markerOffsets = markers.map { m ->
            val mt = toTile(m.lat, m.lon)
            val wp = latLonToWorld(mt.first, mt.second, zoom, tilePx)
            Offset(wp.x - centerPx.x + screenCenter.x, wp.y - centerPx.y + screenCenter.y)
        }
        if (markerOffsets.size >= 2) {
            Canvas(Modifier.fillMaxSize()) {
                val a = markerOffsets[0]
                val b = markerOffsets[1]
                drawLine(
                    color = c.primaryDeep.copy(alpha = 0.85f), start = a, end = b, strokeWidth = 5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 14f), 0f)
                )
                val mid = Offset((a.x + b.x) / 2, (a.y + b.y) / 2)
                drawHeart(mid, 14f, c.primaryDeep)
            }
        }
        markers.forEachIndexed { i, m ->
            val p = markerOffsets[i]
            if (m.avatar != null) {
                Box(
                    Modifier.offset { IntOffset((p.x - 22 * density.density).roundToInt(), (p.y - 44 * density.density).roundToInt()) }
                ) { AvatarView(repo, m.avatar, 44.dp, ring = c.primary) }
            } else {
                Box(
                    Modifier
                        .offset { IntOffset((p.x - 15 * density.density).roundToInt(), (p.y - 30 * density.density).roundToInt()) }
                        .size(30.dp).clip(CircleShape).background(c.card)
                        .border(1.5.dp, c.primary, CircleShape),
                    contentAlignment = Alignment.Center
                ) { Text(m.emoji, fontSize = 14.sp) }
            }
        }

        Column(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EmojiRound("＋", 34.dp, bg = c.card, onClick = {
                if (zoom < maxZoom) { zoom += 1; onCameraChange(center, zoom) }
            })
            EmojiRound("－", 34.dp, bg = c.card, onClick = {
                if (zoom > 3) { zoom -= 1; onCameraChange(center, zoom) }
            })
        }
        Text(
            if (useGcj) "© 高德地图" else "© OpenStreetMap",
            color = c.sub, fontSize = 8.sp,
            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                .clip(RoundedCornerShape(6.dp)).background(c.card.copy(alpha = 0.7f)).padding(horizontal = 4.dp, vertical = 1.dp)
        )
    }
}

@Composable
fun FootprintScreen(repo: SpaceRepository, onGoHome: () -> Unit = {}) {
    val c = LocalCute.current
    val ctx = LocalContext.current
    val state by repo.state.collectAsState()
    val partnerPresence by repo.partnerPresence.collectAsState()
    val tick by repo.inviteTick.collectAsState()
    val myId = repo.myId
    val partnerId = repo.partnerIdFlow.collectAsState().value
    val me = state.profiles[myId] ?: repo.myProfile()
    val partner = state.profiles[partnerId] ?: repo.partnerProfile()
    val myShare = state.locations[myId]
    val pShare = state.locations[partnerId]
    val now = tick

    fun active(s: LocationShare?): Boolean = s != null && s.mode != "off" && (s.until == 0L || s.until > now)

    val myPoint = myShare?.point
    val pPoint = pShare?.point
    val myCity = myPoint?.city?.takeIf { it.isNotEmpty() } ?: repo.store.cachedCity.ifEmpty { me.city }
    val partnerCity = pPoint?.city?.takeIf { it.isNotEmpty() && active(pShare) } ?: partnerPresence?.city?.takeIf { it.isNotEmpty() } ?: partner?.city ?: ""

    var useMeters by remember { mutableStateOf(false) }
    var mapSource by remember { mutableStateOf(repo.store.mapSource) }
    var camCenter by remember { mutableStateOf(LatLon(30.0, 110.0)) }
    var camZoom by remember { mutableStateOf(4) }
    var camReady by remember { mutableStateOf(false) }
    var mapTick by remember { mutableStateOf(0) }

    // 位置更新时，若用户还没手动移动过视角，则自动把地图对准两人中间
    LaunchedEffect(pPoint?.ts, myPoint?.ts) {
        if (!camReady && (myPoint != null || pPoint != null)) {
            camReady = true
            if (myPoint != null && pPoint != null) {
                camCenter = LatLon((myPoint.lat + pPoint.lat) / 2, (myPoint.lon + pPoint.lon) / 2)
                camZoom = 4
            } else {
                val p = myPoint ?: pPoint!!
                camCenter = LatLon(p.lat, p.lon)
                camZoom = 11
            }
        }
    }

    val distKm: Double? = if (myPoint != null && pPoint != null && myPoint.lat != 0.0 && pPoint.lat != 0.0)
        Geo.distanceKm(myPoint.lat, myPoint.lon, pPoint.lat, pPoint.lon) else null
    val isEstimate = myShare?.mode == "city" || pShare?.mode == "city"

    // 定位权限与分享
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.any { it }) pendingAction?.invoke() else mainToast(ctx, "需要定位权限才能共享位置哦")
    }
    fun ensureLoc(action: () -> Unit) {
        if (LocationHelper.hasPermission(ctx)) action() else {
            pendingAction = action
            permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    var durationMin by remember { mutableStateOf(15) }
    fun shareNow(mode: String, minutes: Int) {
        ensureLoc {
            repo.scope.launch {
                val loc = LocationHelper.currentLocation(ctx)
                if (loc == null) {
                    mainToast(ctx, "没能获取到位置，请检查系统定位开关")
                    return@launch
                }
                val tz = java.util.TimeZone.getDefault().id
                val cityName = WeatherRepo.reverseGeocode(loc.latitude, loc.longitude) ?: repo.store.cachedCity.ifEmpty { "未知城市" }
                val point = if (mode == "city") {
                    val center = WeatherRepo.geocodeCity(cityName) ?: (loc.latitude to loc.longitude)
                    GeoPoint(lat = center.first, lon = center.second, acc = 0f, ts = System.currentTimeMillis(), city = cityName, tz = tz)
                } else {
                    GeoPoint(lat = loc.latitude, lon = loc.longitude, acc = loc.accuracy, ts = System.currentTimeMillis(), city = cityName, tz = tz)
                }
                repo.saveMyLocationShare(mode, point, minutes)
                if (cityName != "未知城市") repo.updateMyProfile { it.copy(city = cityName) }
                mainToast(ctx, if (mode == "exact") "已共享精确位置 💗" else "已共享所在城市 🏙️")
            }
        }
    }

    // 天气
    var weather by remember { mutableStateOf(WeatherRepo.cached(repo.store)) }
    var weatherTick by remember { mutableStateOf(0) }
    LaunchedEffect(myCity, partnerCity, weatherTick) {
        val map = weather.toMutableMap()
        var changed = false
        suspend fun ensure(city: String) {
            if (city.isBlank()) return
            val old = map[city]
            if (old != null && System.currentTimeMillis() - old.ts < 30 * 60_000) return
            val coords = if (city == myCity && myPoint != null && myPoint.lat != 0.0) myPoint.lat to myPoint.lon
            else if (city == partnerCity && pPoint != null && pPoint.lat != 0.0) pPoint.lat to pPoint.lon
            else WeatherRepo.geocodeCity(city)
            coords?.let { (lat, lon) ->
                WeatherRepo.fetchWeather(lat, lon, city)?.let { map[city] = it; changed = true }
            }
        }
        ensure(myCity)
        ensure(partnerCity)
        if (changed) {
            weather = map
            WeatherRepo.saveCache(repo.store, map)
        }
    }

    // 地点
    var showAddPlace by remember { mutableStateOf(false) }
    var placeName by remember { mutableStateOf("") }
    var placeNote by remember { mutableStateOf("") }
    var placeCat by remember { mutableStateOf("其他") }
    var placeDate by remember { mutableStateOf(Dates.todayStr()) }
    var placeLat by remember { mutableStateOf(0.0) }
    var placeLon by remember { mutableStateOf(0.0) }
    var placePickDate by remember { mutableStateOf(false) }
    var placeDetail by remember { mutableStateOf<com.ourspace.app.data.Place?>(null) }

    val places = state.places
    val markers = buildList {
        myPoint?.let { add(MapMarker(it.lat, it.lon, avatar = me.avatar)) }
        if (pPoint != null && active(pShare)) add(MapMarker(pPoint.lat, pPoint.lon, avatar = partner?.avatar ?: "cat"))
        places.forEach { p -> add(MapMarker(p.lat, p.lon, emoji = catEmoji(p.category))) }
    }

    CuteBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 110.dp)
        ) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("足迹", color = c.text, fontSize = 21.sp, fontWeight = FontWeight.Black)
                    Text("无论多远，都想离你近一点 ✨", color = c.sub, fontSize = 12.sp)
                }
                EmojiRound("🔄", onClick = { mapTick++; weatherTick++ })
            }

            // ---- 距离卡片 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth(), padding = 20.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (distKm != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (isEstimate) "🏙️ 城市中心估算距离" else "📍 实时定位距离", color = c.sub, fontSize = 12.sp)
                            Spacer(Modifier.width(6.dp))
                            PillTag(if (isEstimate) "估算" else "精确", if (isEstimate) c.accent else Color(0xFF4ED49A))
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                Geo.formatDistance(distKm, useMeters),
                                color = c.primaryDeep, fontSize = 36.sp, fontWeight = FontWeight.Black
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PillTag(myCity.ifEmpty { "我" }, c.primary)
                            Text("  ···💗···  ", color = c.sub, fontSize = 12.sp)
                            PillTag(partnerCity.ifEmpty { "TA" }, c.secondary)
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "我：${relativeTime(myPoint!!.ts)}更新" + (if (pPoint != null) "  ·  TA：${relativeTime(pPoint.ts)}更新" else ""),
                            color = c.sub, fontSize = 11.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.clip(RoundedCornerShape(50)).clickable { useMeters = false }) { PillTag("公里 km", c.primary, filled = !useMeters) }
                            Box(Modifier.clip(RoundedCornerShape(50)).clickable { useMeters = true }) { PillTag("米 m", c.primary, filled = useMeters) }
                        }
                    } else {
                        Text("💌", fontSize = 34.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("还没有你们的位置", color = c.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            if (partnerId == null) "等 TA 加入后，就可以一起点亮地图啦"
                            else "点下面的「更新我的位置」，再让 TA 也共享一下位置～",
                            color = c.sub, fontSize = 12.sp, textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("当前：我 ${if (active(myShare)) "已共享" else "未共享"} · TA ${if (active(pShare)) "已共享" else "未共享"}", color = c.sub, fontSize = 11.sp)
                    }
                }
            }

            // ---- 地图 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth(), padding = 8.dp) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("地图源：", color = c.sub, fontSize = 11.sp)
                        Box(Modifier.clip(RoundedCornerShape(50)).clickable {
                            mapSource = "amap"; repo.store.mapSource = "amap"; mapTick++
                        }.padding(2.dp)) { PillTag("🗺 高德（国内推荐）", c.primary, filled = mapSource == "amap") }
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.clip(RoundedCornerShape(50)).clickable {
                            mapSource = "osm"; repo.store.mapSource = "osm"; mapTick++
                        }.padding(2.dp)) { PillTag("🌍 OSM 国际", c.secondary, filled = mapSource == "osm") }
                    }
                    OsmMap(
                        modifier = Modifier.fillMaxWidth().height(300.dp),
                        initCenter = camCenter, initZoom = camZoom, markers = markers, repo = repo,
                        recenterKey = mapTick, mapSource = mapSource,
                        onCameraChange = { c1, z -> camCenter = c1; camZoom = z; camReady = true }
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton("定位我", {
                            myPoint?.let { camCenter = LatLon(it.lat, it.lon); camZoom = 12; mapTick++ }
                                ?: mainToast(ctx, "先共享一次你的位置吧")
                        }, icon = "🙋", gradient = false, small = true, modifier = Modifier.weight(1f))
                        CuteButton("看看 TA", {
                            pPoint?.let { camCenter = LatLon(it.lat, it.lon); camZoom = 12; mapTick++ }
                                ?: mainToast(ctx, "TA 还没有共享位置哦")
                        }, icon = "👀", gradient = false, small = true, modifier = Modifier.weight(1f))
                        CuteButton("看两人", {
                            if (myPoint != null && pPoint != null) {
                                camCenter = LatLon((myPoint.lat + pPoint.lat) / 2, (myPoint.lon + pPoint.lon) / 2); camZoom = 4; mapTick++
                            } else mainToast(ctx, "需要两个人的位置")
                        }, icon = "💞", gradient = false, small = true, modifier = Modifier.weight(1f))
                    }
                }
            }

            // ---- 我的位置共享 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    SectionTitle("我的位置共享", "🛰️", trailing = {
                        PillTag(if (active(myShare)) "共享中" else "未共享", if (active(myShare)) Color(0xFF4ED49A) else c.sub)
                    })
                    Spacer(Modifier.height(4.dp))
                    Text("默认不共享；只有你主动选择并授权，TA 才能看到你的位置，随时可以暂停。", color = c.sub, fontSize = 11.sp, lineHeight = 16.sp)
                    Spacer(Modifier.height(10.dp))
                    val modes = listOf("off" to "🚫 不共享", "city" to "🏙️ 仅城市", "exact" to "📍 精确位置")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        modes.forEach { (mode, label) ->
                            val sel = (myShare?.mode ?: "off") == mode
                            Box(
                                Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                                    .background(if (sel) c.primary.copy(alpha = 0.2f) else c.bgMid.copy(alpha = 0.7f))
                                    .then(if (sel) Modifier.border(2.dp, c.primary, RoundedCornerShape(16.dp)) else Modifier)
                                    .clickable {
                                        if (mode == "off") repo.stopMyLocationShare() else shareNow(mode, durationMin)
                                    }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) { Text(label, color = if (sel) c.primaryDeep else c.text, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("共享时长：", color = c.sub, fontSize = 12.sp)
                        listOf(15 to "15分钟", 60 to "1小时", 0 to "不限期").forEach { (m, label) ->
                            Spacer(Modifier.width(6.dp))
                            Box(Modifier.clip(RoundedCornerShape(50)).clickable { durationMin = m }) {
                                PillTag(label, c.secondary, filled = durationMin == m)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuteButton("更新我的位置", {
                            val mode = myShare?.mode?.takeIf { it != "off" } ?: "exact"
                            shareNow(mode, if (durationMin == 0) 0 else durationMin)
                        }, icon = "📍", small = true, modifier = Modifier.weight(1.2f))
                        CuteButton("暂停共享", { repo.stopMyLocationShare() }, icon = "⏸️", gradient = false, small = true, modifier = Modifier.weight(1f))
                    }
                    myShare?.let { s ->
                        if (s.point != null) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                "我的最近位置：${s.point.city.ifEmpty { "未知城市" }} · ${Dates.timeHM(s.point.ts)}更新" +
                                    (if (s.mode == "exact" && s.point.acc > 0) " · 精度 ±${s.point.acc.roundToInt()}m" else ""),
                                color = c.sub, fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            // ---- TA 的位置状态 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    SectionTitle("TA 的位置", "👀", trailing = {
                        val st = when {
                            active(pShare) && pShare!!.mode == "exact" -> "精确共享中" to Color(0xFF4ED49A)
                            active(pShare) -> "仅共享城市" to c.accent
                            pShare?.point != null -> "已过期 / 已暂停" to c.sub
                            else -> "未共享" to c.sub
                        }
                        PillTag(st.first, st.second)
                    })
                    Spacer(Modifier.height(8.dp))
                    if (partner == null) {
                        Text("绑定后就能看到 TA 的城市、当地时间和天气啦～", color = c.sub, fontSize = 12.sp)
                    } else if (pShare?.point == null) {
                        Text("TA 还没有共享过位置。位置是隐私数据，需要 TA 主动分享哦 🌙", color = c.sub, fontSize = 12.sp, lineHeight = 18.sp)
                    } else {
                        val expired = !active(pShare)
                        Text(
                            "城市：${pShare.point.city.ifEmpty { "未知" }}" + (if (pShare.mode == "exact") " · 精度 ±${pShare.point.acc.roundToInt()}m" else "（城市中心估算）"),
                            color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            (if (expired) "⚠️ 上次位置已过期 · " else "🕐 更新于 ") + relativeTime(pShare.point.ts) +
                                (if (pShare.until > 0 && pShare.until > now) " · 有效期至 ${Dates.timeHM(pShare.until)}" else ""),
                            color = if (expired) Color(0xFFE0A03C) else c.sub, fontSize = 12.sp
                        )
                        if (expired) {
                            Spacer(Modifier.height(4.dp))
                            Text("这份位置已经失效，只作为历史记录展示，不再实时更新。", color = c.sub, fontSize = 11.sp)
                        }
                    }
                }
            }

            // ---- 天气 ----
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Column {
                    SectionTitle("两座城市的天气", "🌤️", trailing = {
                        Text("刷新", color = c.primaryDeep, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(50)).clickable { weatherTick++ }.padding(horizontal = 8.dp, vertical = 4.dp))
                    })
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        WeatherCell("我", myCity, weather[myCity], me.avatar, repo, Modifier.weight(1f))
                        WeatherCell("TA", partnerCity, weather[partnerCity], partner?.avatar ?: "cat", repo, Modifier.weight(1f))
                    }
                    Text("天气数据来自 Open-Meteo（免费），离线时展示上次缓存并标注时间", color = c.sub, fontSize = 10.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }

            // ---- 共同地点 ----
            Spacer(Modifier.height(14.dp))
            SectionTitle("我们的地点收藏", "📌", trailing = {
                Text("＋ 添加", color = c.primaryDeep, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                        placeName = ""; placeNote = ""; placeCat = "其他"; placeDate = Dates.todayStr()
                        placeLat = myPoint?.lat ?: 0.0; placeLon = myPoint?.lon ?: 0.0
                        showAddPlace = true
                    }.padding(horizontal = 8.dp, vertical = 4.dp))
            })
            Spacer(Modifier.height(8.dp))
            if (places.isEmpty()) {
                GlassCard(Modifier.fillMaxWidth(), padding = 16.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("🏫", fontSize = 24.sp)
                        Spacer(Modifier.width(10.dp))
                        Text("把学校、家、常去的餐厅、第一次约会的地方都收藏起来吧～", color = c.sub, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                }
            } else {
                places.sortedByDescending { it.ts }.forEach { p ->
                    GlassCard(Modifier.fillMaxWidth().padding(bottom = 8.dp), onClick = { placeDetail = p }, padding = 14.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(40.dp).clip(CircleShape).background(c.primary.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) { Text(catEmoji(p.category), fontSize = 19.sp) }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(p.name, color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Spacer(Modifier.width(6.dp))
                                    PillTag(p.category, c.secondary)
                                }
                                if (p.note.isNotEmpty()) Text(p.note, color = c.sub, fontSize = 12.sp, maxLines = 1)
                                val d = if (myPoint != null && myPoint.lat != 0.0 && p.lat != 0.0) Geo.distanceKm(myPoint.lat, myPoint.lon, p.lat, p.lon) else null
                                Text(
                                    listOfNotNull(p.date.takeIf { it.isNotEmpty() }, d?.let { "距我 ${Geo.formatDistance(it)}" }).joinToString(" · "),
                                    color = c.sub, fontSize = 11.sp
                                )
                            }
                            Text("›", color = c.sub, fontSize = 20.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showAddPlace) {
        CuteDialog(
            title = "收藏一个新地点", emoji = "📌", confirmText = "保存地点", dismissText = "取消",
            onConfirm = {
                if (placeName.trim().isEmpty()) {
                    mainToast(ctx, "给这个地点起个名字吧～")
                } else if (placeLat == 0.0 && placeLon == 0.0) {
                    mainToast(ctx, "先点「用我现在的位置」获取坐标")
                } else {
                    repo.addPlace(placeName.trim(), placeLat, placeLon, placeNote.trim(), placeDate, placeCat)
                    showAddPlace = false
                }
            },
            onDismiss = { showAddPlace = false }
        ) {
            Column {
                CuteTextField(value = placeName, onValueChange = { placeName = it.take(16) }, label = "地点名称", placeholder = "比如：第一次约会的奶茶店")
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("学校", "家", "餐厅").forEach { cat ->
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { placeCat = cat }.padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                            PillTag(cat, c.primary, filled = placeCat == cat)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("旅行地", "第一次约会", "其他").forEach { cat ->
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { placeCat = cat }.padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                            PillTag(cat, c.primary, filled = placeCat == cat)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                CuteTextField(value = placeNote, onValueChange = { placeNote = it.take(40) }, label = "备注（选填）")
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CuteButton("📅 $placeDate", { placePickDate = true }, gradient = false, small = true)
                    Spacer(Modifier.width(8.dp))
                    CuteButton(
                        if (placeLat != 0.0 || placeLon != 0.0) "📍 已定位" else "📍 用我现在的位置",
                        {
                            ensureLoc {
                                repo.scope.launch {
                                    val loc = LocationHelper.currentLocation(ctx)
                                    if (loc != null) {
                                        placeLat = loc.latitude; placeLon = loc.longitude
                                        mainToast(ctx, "已记录坐标：${"%.4f".format(loc.latitude)}, ${"%.4f".format(loc.longitude)}")
                                    } else mainToast(ctx, "定位失败，请检查系统定位开关")
                                }
                            }
                        },
                        gradient = false, small = true
                    )
                }
            }
        }
    }
    if (placePickDate) {
        CuteDatePickerDialog(initial = placeDate, title = "选择日期", onPick = { placeDate = it }, onDismiss = { placePickDate = false })
    }
    placeDetail?.let { p ->
        CuteDialog(
            title = p.name, emoji = catEmoji(p.category), text = listOf(p.note, p.date).filter { it.isNotEmpty() }.joinToString("\n"),
            confirmText = "在地图上看", dismissText = "删除地点",
            onConfirm = {
                camCenter = LatLon(p.lat, p.lon); camZoom = 13; mapTick++
                placeDetail = null
            },
            onDismiss = {
                repo.deletePlace(p.id)
                placeDetail = null
            }
        )
    }
}

private fun catEmoji(cat: String): String = when (cat) {
    "学校" -> "🏫"
    "家" -> "🏠"
    "餐厅" -> "🍜"
    "旅行地" -> "✈️"
    "第一次约会" -> "💞"
    "图书馆" -> "📚"
    else -> "📍"
}

@Composable
private fun WeatherCell(label: String, city: String, info: WeatherInfo?, avatar: String, repo: SpaceRepository, modifier: Modifier = Modifier) {
    val c = LocalCute.current
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(c.bgMid.copy(alpha = 0.65f)).padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarView(repo, avatar, 24.dp)
            Spacer(Modifier.width(6.dp))
            Text("$label · ${city.ifEmpty { "未设置城市" }}", color = c.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
        if (info == null) {
            Text(city.ifEmpty { "—" }, color = c.sub, fontSize = 12.sp)
            Text(if (city.isEmpty()) "设置城市后显示天气" else "暂无数据，点刷新试试", color = c.sub, fontSize = 10.sp)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(info.emoji, fontSize = 26.sp)
                Spacer(Modifier.width(6.dp))
                Text("${info.temp.roundToInt()}°", color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Black)
            }
            Text("${info.desc} · ${info.low.roundToInt()}°~${info.high.roundToInt()}°", color = c.text, fontSize = 11.sp)
            Text("🌅 ${info.sunrise}  🌇 ${info.sunset}", color = c.sub, fontSize = 10.sp)
            Text("更新于 ${Dates.timeHM(info.ts)}", color = c.sub.copy(alpha = 0.8f), fontSize = 9.sp)
        }
    }
}
