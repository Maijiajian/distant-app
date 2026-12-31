package com.ourspace.app.sync

import com.ourspace.app.BuildConfig
import com.ourspace.app.core.Crypto
import com.ourspace.app.data.AppJson
import com.ourspace.app.data.SharedState
import com.ourspace.app.data.SpaceRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * GitHub 云备份 & 应用更新：
 * - 空间数据先用「情侣空间密钥」AES-256-GCM 加密，再通过 GitHub Contents API 写入仓库（GitHub 只能看到密文）
 * - 照片同样加密后逐个备份
 * - App 更新：读取仓库 latest Release 里的 .apk 资源，App 内下载并调起安装（同签名覆盖安装，数据不受影响）
 */
object GitHubCloud {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private const val UA = "OurSpace-App"

    sealed class Result<out T> {
        data class Ok<T>(val value: T) : Result<T>()
        data class Fail(val reason: String) : Result<Nothing>()
    }

    data class UpdateInfo(
        val version: String,
        val notes: String,
        val assetId: Long,
        val browserUrl: String,
        val size: Long
    )

    private data class HttpRes(val code: Int, val bytes: ByteArray?)

    private suspend fun exec(req: Request): HttpRes = withContext(Dispatchers.IO) {
        try {
            http.newCall(req).execute().use { resp ->
                HttpRes(resp.code, resp.body?.bytes() ?: ByteArray(0))
            }
        } catch (e: Exception) {
            HttpRes(-1, null)
        }
    }

    private fun Request.Builder.auth(token: String): Request.Builder =
        if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}") else this

    suspend fun getContentsBytes(repo: String, token: String, branch: String, path: String): ByteArray? {
        val url = "https://api.github.com/repos/${repo.trim()}/contents/$path?ref=$branch"
        val req = Request.Builder().url(url)
            .auth(token).header("Accept", "application/vnd.github.raw").header("User-Agent", UA)
            .build()
        val r = exec(req)
        return if (r.code == 200) r.bytes else null
    }

    suspend fun putFile(repo: String, token: String, branch: String, path: String, data: ByteArray, message: String): Result<String> {
        if (repo.isBlank() || token.isBlank()) return Result.Fail("请先填写 GitHub 仓库（用户名/仓库名）和 Token")
        val base = "https://api.github.com/repos/${repo.trim()}/contents/$path"
        var sha: String? = null
        run {
            val req = Request.Builder().url("$base?ref=$branch").auth(token)
                .header("Accept", "application/vnd.github+json").header("User-Agent", UA).build()
            val r = exec(req)
            if (r.code == 200 && r.bytes != null) {
                sha = try {
                    json.parseToJsonElement(String(r.bytes, Charsets.UTF_8)).jsonObject["sha"]?.jsonPrimitive?.contentOrNull
                } catch (_: Exception) {
                    null
                }
            }
        }
        val body = buildJsonObject {
            put("message", message)
            put("content", Base64.getEncoder().encodeToString(data))
            put("branch", branch)
            if (sha != null) put("sha", sha!!)
        }.toString()
        val put = Request.Builder().url(base).auth(token)
            .header("Accept", "application/vnd.github+json").header("User-Agent", UA)
            .put(body.toRequestBody("application/json".toMediaType()))
            .build()
        val r = exec(put)
        return when (r.code) {
            in 200..299 -> Result.Ok("ok")
            401 -> Result.Fail("Token 无效或已过期（401），请重新生成")
            403 -> Result.Fail("没有写入权限或触发限制（403）：请确认 Token 对该仓库有 Contents 读写权限")
            404 -> Result.Fail("仓库或分支不存在（404）：请检查「用户名/仓库名」与分支名")
            409 -> Result.Fail("仓库还是空的（409）：请先在 GitHub 上给仓库创建一个 README 初始化")
            422 -> Result.Fail("提交被拒绝（422）：请检查分支名是否正确")
            -1 -> Result.Fail("网络错误：连不上 GitHub（可以尝试切换网络/梯子）")
            else -> Result.Fail("请求失败：HTTP ${r.code}")
        }
    }

    // ==================== 备份 ====================

    suspend fun backupState(repo: SpaceRepository): Result<Unit> {
        val st = repo.store
        val spaceId = st.spaceId ?: return Result.Fail("还没有情侣空间，无法备份")
        val key = st.spaceKeyB64?.let { Crypto.b64d(it) } ?: return Result.Fail("缺少空间密钥")
        val plain = AppJson.encodeToString(SharedState.serializer(), repo.state.value).toByteArray(Charsets.UTF_8)
        val enc = Crypto.encrypt(key, plain, "cloud-state")
        val branch = st.ghBranch.ifBlank { "main" }
        return when (val r = putFile(st.ghRepo, st.ghToken, branch, "spaces/$spaceId/state.bin", enc, "ourspace: backup state ${System.currentTimeMillis()}")) {
            is Result.Ok -> {
                st.ghLastBackupAt = System.currentTimeMillis()
                Result.Ok(Unit)
            }
            is Result.Fail -> r
        }
    }

    /** 备份尚未上传的照片（每次最多 limit 张），返回 (成功数, 总数, 错误) */
    suspend fun backupPhotos(repo: SpaceRepository, limit: Int = 6): Triple<Int, Int, String> {
        val st = repo.store
        val spaceId = st.spaceId ?: return Triple(0, 0, "")
        val key = st.spaceKeyB64?.let { Crypto.b64d(it) } ?: return Triple(0, 0, "")
        val branch = st.ghBranch.ifBlank { "main" }
        val done = st.ghUploadedPhotos.toMutableSet()
        val todo = repo.state.value.photos.filter { it.id !in done && repo.blobFile(it.id).exists() }
        if (todo.isEmpty()) return Triple(0, 0, "")
        var ok = 0
        var err = ""
        for (p in todo.take(limit)) {
            val bytes = try {
                repo.blobFile(p.id).readBytes()
            } catch (e: Exception) {
                continue
            }
            val enc = Crypto.encrypt(key, bytes, "cloud-photo|${p.id}")
            when (val r = putFile(st.ghRepo, st.ghToken, branch, "spaces/$spaceId/photos/${p.id}.bin", enc, "ourspace: photo ${p.id}")) {
                is Result.Ok -> {
                    ok++
                    done.add(p.id)
                    st.ghUploadedPhotos = done
                }
                is Result.Fail -> {
                    err = r.reason
                    break
                }
            }
        }
        return Triple(ok, todo.size, err)
    }

    // ==================== 恢复 ====================

    suspend fun fetchStateForRestore(spaceId: String, key: ByteArray, repoStr: String, token: String, branch: String): Result<SharedState> {
        val enc = getContentsBytes(repoStr, token, branch.ifBlank { "main" }, "spaces/$spaceId/state.bin")
            ?: return Result.Fail("云端没有找到备份（spaces/$spaceId/state.bin）")
        val plain = Crypto.decrypt(key, enc, "cloud-state") ?: return Result.Fail("恢复码与云端备份不匹配（解密失败）")
        return try {
            Result.Ok(AppJson.decodeFromString(SharedState.serializer(), String(plain, Charsets.UTF_8)))
        } catch (e: Exception) {
            Result.Fail("云端备份数据损坏")
        }
    }

    /** 恢复照片（仅下载本地缺失的），返回成功数 */
    suspend fun restorePhotos(repo: SpaceRepository, state: SharedState, limit: Int = 30): Int {
        val st = repo.store
        val spaceId = st.spaceId ?: return 0
        val key = st.spaceKeyB64?.let { Crypto.b64d(it) } ?: return 0
        val branch = st.ghBranch.ifBlank { "main" }
        var ok = 0
        for (p in state.photos.take(limit)) {
            if (repo.blobFile(p.id).exists()) continue
            val enc = getContentsBytes(st.ghRepo, st.ghToken, branch, "spaces/$spaceId/photos/${p.id}.bin") ?: continue
            val plain = Crypto.decrypt(key, enc, "cloud-photo|${p.id}") ?: continue
            try {
                repo.blobFile(p.id).writeBytes(plain)
                ok++
                repo.blobEvents.tryEmit(p.id)
            } catch (_: Exception) {
            }
        }
        return ok
    }

    // ==================== 应用更新 ====================

    fun compareVersions(a: String, b: String): Int {
        val pa = a.trim().trimStart('v', 'V').split('.').mapNotNull { it.toIntOrNull() }
        val pb = b.trim().trimStart('v', 'V').split('.').mapNotNull { it.toIntOrNull() }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return if (x > y) 1 else -1
        }
        return 0
    }

    /**
     * 更新清单（放在 GitHub Pages / 多个 jsDelivr 节点 / raw 上）：
     * 国内网络下 github.io / raw.githubusercontent / api.github.com 都可能连不上或很慢，
     * 所以把能用的 CDN 节点都问一遍，取「版本号最高」的那份。
     */
    private val manifestUrls = listOf(
        "https://maijiajian.github.io/distant-app/latest.json",
        "https://fastly.jsdelivr.net/gh/Maijiajian/distant-app@main/docs/latest.json",
        "https://gcore.jsdelivr.net/gh/Maijiajian/distant-app@main/docs/latest.json",
        "https://testingcf.jsdelivr.net/gh/Maijiajian/distant-app@main/docs/latest.json",
        "https://cdn.jsdelivr.net/gh/Maijiajian/distant-app@main/docs/latest.json",
        "https://raw.githubusercontent.com/Maijiajian/distant-app/main/docs/latest.json"
    )

    /** 上次检查各来源的结果（给「检查更新」的诊断提示用） */
    var lastReport: String = ""
        private set

    private suspend fun fetchManifest(): UpdateInfo? {
        // 所有来源都问一遍，取「版本号最高」的那份：
        // 任何单一来源滞后（Pages 重新部署排队 / CDN 缓存 / 网络封锁）都不能就此下结论「已是最新」
        var best: UpdateInfo? = null
        val report = StringBuilder()
        for (base in manifestUrls) {
            val url = "$base${if (base.contains("?")) "&" else "?"}t=${System.currentTimeMillis()}"
            val req = Request.Builder().url(url).header("User-Agent", UA).build()
            val r = exec(req)
            val host = base.substringAfter("//").substringBefore("/")
            if (r.code != 200 || r.bytes == null) {
                report.append(shortHost(host)).append(":×").append(' ')
                continue
            }
            try {
                val o = json.parseToJsonElement(String(r.bytes, Charsets.UTF_8)).jsonObject
                val ver = (o["version"]?.jsonPrimitive?.contentOrNull ?: continue).trim().trimStart('v', 'V')
                report.append(shortHost(host)).append(':').append(ver).append(' ')
                val cur = UpdateInfo(
                    version = ver,
                    notes = o["notes"]?.jsonPrimitive?.contentOrNull ?: "",
                    assetId = 0L,
                    browserUrl = o["apk"]?.jsonPrimitive?.contentOrNull ?: "",
                    size = o["size"]?.jsonPrimitive?.longOrNull ?: 0L
                )
                if (best == null || compareVersions(cur.version, best!!.version) > 0) best = cur
            } catch (_: Exception) {
            }
        }
        lastReport = report.toString().trim()
        return best
    }

    private fun shortHost(host: String): String = when {
        host.contains("github.io") -> "pages"
        host.contains("fastly") -> "fastly"
        host.contains("gcore") -> "gcore"
        host.contains("testingcf") -> "cf"
        host.contains("cdn.jsdelivr") -> "jsd"
        host.contains("raw.") -> "raw"
        else -> host.take(12)
    }

    suspend fun checkLatestRelease(repoStr: String, token: String): Result<UpdateInfo?> {
        // 更新清单挂在 Pages / jsDelivr 上，不填仓库也能查；只有清单查不到时才需要走 GitHub API
        // 1) 先读 Pages/CDN 上的 latest.json：国内网络基本都能连，省事又不会触发 GitHub API 限流
        val fromManifest = fetchManifest()
        if (fromManifest != null && compareVersions(fromManifest.version, BuildConfig.VERSION_NAME) > 0) {
            return Result.Ok(fromManifest)
        }
        // 2) 清单里没看到更新的版本时，再问一次 GitHub Release
        // （Pages/CDN 可能滞后，任何单一来源过期都不能就此下结论「已是最新」）
        if (repoStr.isBlank()) return if (fromManifest != null) Result.Ok(null) else Result.Fail("更新清单读不到，且没填 GitHub 仓库（用户名/仓库名）")
        val fromApi = checkReleaseApi(repoStr, token)
        if (fromApi is Result.Ok && fromApi.value != null) {
            lastReport = (lastReport + " release:${fromApi.value.version}").trim()
            return fromApi
        }
        if (fromApi is Result.Fail) lastReport = (lastReport + " release:×").trim()
        // 清单能读到、Release 又查不到（比如没填仓库/被限流）→ 以清单为准
        return if (fromManifest != null) Result.Ok(null) else fromApi
    }

    private suspend fun checkReleaseApi(repoStr: String, token: String): Result<UpdateInfo?> {
        val req = Request.Builder().url("https://api.github.com/repos/${repoStr.trim()}/releases/latest")
            .auth(token).header("User-Agent", UA).header("Accept", "application/vnd.github+json").build()
        val r = exec(req)
        if (r.code == -1) return Result.Fail("网络错误：连不上更新服务（可换 WiFi / 流量再试，或检查是否开了拦截）")
        if (r.code == 401) return Result.Fail("Token 无效或已过期（401）：请重新生成并保存")
        if (r.code == 403) return Result.Fail("GitHub 接口被限流（403）：等一会儿再试，或填一个 Token")
        if (r.code == 404) return Result.Fail("该仓库还没有 Release：请在 GitHub 仓库里「创建 Release」并上传 APK 文件（标签写成 v1.3.0 这种格式）")
        if (r.code != 200 || r.bytes == null) return Result.Fail("检查更新失败：HTTP ${r.code}")
        return try {
            val root = json.parseToJsonElement(String(r.bytes, Charsets.UTF_8)).jsonObject
            val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull ?: return Result.Fail("Release 缺少版本号")
            val notes = root["body"]?.jsonPrimitive?.contentOrNull ?: ""
            val assets = root["assets"]?.jsonArray
            val apk = assets?.firstOrNull {
                (it.jsonObject["name"]?.jsonPrimitive?.contentOrNull ?: "").lowercase().endsWith(".apk")
            }?.jsonObject ?: return Result.Fail("最新 Release（$tag）里没有找到 .apk 文件")
            val info = UpdateInfo(
                version = tag.trim().trimStart('v', 'V'),
                notes = notes,
                assetId = apk["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                browserUrl = apk["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: "",
                size = apk["size"]?.jsonPrimitive?.longOrNull ?: 0L
            )
            if (compareVersions(info.version, BuildConfig.VERSION_NAME) > 0) Result.Ok(info) else Result.Ok(null)
        } catch (e: Exception) {
            Result.Fail("解析 Release 信息失败")
        }
    }

    private suspend fun downloadFrom(url: String, token: String, info: UpdateInfo, dest: File, onProgress: (Float) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            dest.parentFile?.mkdirs()
            val b = Request.Builder().url(url).header("User-Agent", UA).header("Accept", "application/octet-stream")
            // 仅对 GitHub 自己的域名带 Token（不要泄露给 jsDelivr 等第三方 CDN）
            if (token.isNotBlank() && (url.startsWith("https://api.github.com/") || url.startsWith("https://github.com/"))) b.auth(token)
            http.newCall(b.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext Result.Fail("HTTP ${resp.code}")
                val body = resp.body ?: return@withContext Result.Fail("空响应")
                val total = body.contentLength().let { if (it > 0) it else info.size }
                var done = 0L
                var lastPct = -1
                body.byteStream().use { ins ->
                    dest.outputStream().use { os ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            os.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                                }
                            }
                        }
                    }
                }
                if (dest.length() < 1024 * 100) return@withContext Result.Fail("下载不完整")
                Result.Ok(Unit)
            }
        } catch (e: Exception) {
            Result.Fail(e.message ?: "网络错误")
        }
    }

    suspend fun downloadApk(repoStr: String, token: String, info: UpdateInfo, dest: File, onProgress: (Float) -> Unit): Result<Unit> {
        val repo = repoStr.trim().ifBlank { "Maijiajian/distant-app" }
        val candidates = ArrayList<String>()
        if (token.isNotBlank() && info.assetId > 0) candidates.add("https://api.github.com/repos/$repo/releases/assets/${info.assetId}")
        if (info.browserUrl.isNotBlank()) candidates.add(info.browserUrl)
        // jsDelivr / Pages 镜像（国内网络通常可直连）
        candidates.add("https://cdn.jsdelivr.net/gh/$repo@main/release/OurSpace-v${info.version}.apk")
        candidates.add("https://maijiajian.github.io/distant-app/release/OurSpace-v${info.version}.apk")
        var last = "下载失败"
        for (u in candidates) {
            when (val r = downloadFrom(u, token, info, dest, onProgress)) {
                is Result.Ok -> return Result.Ok(Unit)
                is Result.Fail -> last = r.reason
            }
        }
        return Result.Fail("下载失败：$last（可换 WiFi / 流量再试）")
    }
}
