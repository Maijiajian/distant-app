# OurSpace · 双人专属空间 💞

异地情侣专属的小宇宙：两个人之间的**照片墙、一起看片、位置共享、纪念日、留言、想你一下**。
不用注册、不用自建服务器：所有内容在设备上先做 **AES-256-GCM 端到端加密**，再通过公共 MQTT 节点中转密文，只有你们两个人能解开。

同一套协议同时实现于 **Android App（Kotlin + Jetpack Compose）** 与 **网页版 PWA（纯前端）**，两边共用同一个空间、同一个邀请码、同一份加密数据 —— **数据实时互通**。

---

## 🌐 网页版（GitHub Pages，无需安装）

- 网址：<https://maijiajian.github.io/distant-app/>
- 目录：[`docs/`](./docs)（本仓库 GitHub Pages 的发布目录）
- 手机浏览器打开后可「添加到主屏幕」，像 App 一样使用
- 网页版可以：创建 / 加入空间（绑定握手）、留言、想你一下、签到、照片树（分片加密传输，越挂越满、摆放算法自动找空位不遮挡）、位置共享 + 距离 + 天气 + 高德足迹地图、纪念日与时间轴、影院（mp4/webm/m3u8 直链同步播放、本地视频边播边传、B 站视频嵌入播放）
- 每个空间有 8 位**空间编号**（由 spaceId 派生，两端一致）；设置「管理口令」后空间会加密登记到 **管理后台 [`docs/admin.html`](./docs/admin.html)**（App 里「我们 → 管理后台」同样可看），输入口令即可查看该空间的留言、照片、位置等数据

> ⚠️ 网页版暂不支持：B 站播放器的同步暂停/进度控制（App 支持）。

## 📱 Android App

- 安装包：[`release/OurSpace-v1.3.6.apk`](./release)（也可在仓库 Releases 页面下载）
- 支持：完整绑定流程、照片树（与网页版同一套悬挂摆放算法）、头像照片上传、实时同步观影（本地视频边播边传、B 站链接解析与同步播放、倍速/全屏/弹幕、操作提醒「电影开始了」推送）、位置共享与地图（高德瓦片）、足迹、回忆时间轴、桌面小组件、GitHub 云备份与 App 内更新

---

## 🔐 协议速览（App 与网页版完全一致）

| 用途 | 主题 / 说明 |
| --- | --- |
| 邀请通道 | `os/v1/i/{sha256("os-invite-v1|" + code).slice(0,28)}`，加入方每 5 秒发送一次 `JoinRequest` |
| 绑定响应 | 邀请主题 + `/r/{userId}`，内含临时 ECDH 公钥 + 响应 nonce；`BindPayload` 用 `HKDF(shared, respNonce, "ourspace-bind-v1")` 派生的密钥加密 |
| 共享状态 | `os/v1/s/{spaceId}/state`（retain，AAD = `state`），CRDT：LWW + 墓碑 + 消息并集 |
| 在线状态 | `os/v1/s/{spaceId}/p/{userId}`（retain，AAD = `presence`，MQTT 遗嘱自动置离线） |
| 照片分片 | `os/v1/s/{spaceId}/b/{blobId}/{idx}`，明文 = `[total u16be][data]`，AAD = `blob|{blobId}|{idx}` |
| 照片回执 | `os/v1/s/{spaceId}/ack`（AAD = `ack`） |
| 房间短消息 | `os/v1/s/{spaceId}/room`（AAD = `room`）：`poke / danmaku / buffering / blobreq / movie_invite / joined / lvneed / lvmiss` |

- 密文格式：`[0x01][nonce 12B][ciphertext + GCM tag 16B]`，密钥为 32 字节空间密钥
- 默认中转节点：`wss://broker.emqx.io:8084/mqtt`（App 端可切换）
- 客户端 `test` 中有一套 `WebInteropVectorTest`，会生成 `docs/interop-vector.json` 并可用 `node docs/web-interop-test.js` 校验 JS ↔ Kotlin 互通

---

## 📂 目录结构

```
.
├─ app/                 Android App 源码（Kotlin + Compose）
├─ docs/                网页版 PWA（GitHub Pages 发布目录）
├─ release/             已签名的 APK
├─ 使用说明.md           给使用者看的说明书
├─ build.gradle.kts / settings.gradle.kts / gradle.properties
└─ .gitignore           （keystore / keystore.properties / local.properties 不提交）
```

## 🛠 自行构建 APK

需要 JDK 17 与 Android SDK（compileSdk 35、build-tools 35.0.0）。

1. 在仓库根目录创建 `keystore.properties`（**不提交**）：
   ```properties
   storePassword=你的签名库口令
   keyAlias=ourspace
   keyPassword=你的签名口令
   ```
   并把签名文件放到 `app/keystore/ourspace.jks`；没有的话会用 debug 签名。
2. 创建 `local.properties`：`sdk.dir=<你的 Android SDK 路径>`
3. 构建：
   ```powershell
   gradle :app:assembleRelease
   # 产物：app/build/outputs/apk/release/app-release.apk
   ```
4. 单测：`gradle :app:testDebugUnitTest`

## 🚀 发版（自动构建 + 自动提醒更新）

每个版本自动出安装包、自动提醒更新，流程只有三步：

```bash
# 1. 改版本号（app/build.gradle.kts 里的 versionCode / versionName，例如 8 / 1.3.4）
# 2. 提交并推送代码
git add -A && git commit -m "release: v1.3.4" && git push
# 3. 打标签并推送 → GitHub Actions 自动构建正式签名 APK 并发布 Release
git tag v1.3.4 && git push origin v1.3.4
```

- 工作流：[`.github/workflows/android-release.yml`](./.github/workflows/android-release.yml)
- 签名密钥保存在仓库 Actions Secrets（`KEYSTORE_B64` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD`），不进入源码
- 构建完成后 Release 里会出现 `OurSpace-vX.Y.Z.apk`（同时可在 Actions 的 Artifacts 下载）
- **App 自动提醒更新**：App 启动 / 回到前台时会静默调用 GitHub `releases/latest`（6 小时节流），发现比当前 `versionName` 新的版本就弹出「🎉 发现新版本」对话框，一键下载并覆盖安装（同签名，数据保留）；「稍后提醒」只静音该版本
- 网页版推 `main` 即自动更新（GitHub Pages），始终是最新版

## 📄 文档

- 使用者说明：[使用说明.md](./使用说明.md)
- 网页版部署与限制：[docs/README.md](./docs/README.md)

## ⚠️ 说明

- 公共 MQTT 节点只中转密文，但消息可靠性与速率受免费节点限制；如自行部署 MQTT Broker 可在 App 里修改地址
- 备份到 GitHub 的数据同样先用空间密钥加密后再上传（GitHub 只能看到密文）
- 请勿在公开仓库的 Issues / 评论里粘贴邀请码、Token 等敏感信息
