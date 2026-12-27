# OurSpace 网页版（GitHub Pages）

本目录就是 GitHub Pages 的发布目录，全部为静态文件，直接访问即可：

**<https://maijiajian.github.io/distant-app/>**

## 文件

| 文件 | 作用 |
| --- | --- |
| `index.html` | 入口页面 |
| `style.css` | 深蓝星空主题样式（影院全屏 / 照片树 / 地图 / 弹窗 / 动画） |
| `core.js` | 协议核心：WebCrypto AES-GCM、ECDH P-256、HKDF、MQTT 3.1.1 over WebSocket、CRDT 合并 |
| `app.js` | 界面与同步引擎（绑定握手、照片分片、照片树摆放算法、位置地图、影院同步、弹幕…） |
| `hand-tree.webp` | 照片树的树身插画（照片按算法挂在上面） |
| `manifest.webmanifest`、`icon-*.png` | PWA（可添加到主屏幕） |
| `admin.html`、`admin.js` | 管理后台（输入管理口令，看登记过的空间：编号、成员、留言、照片、位置等） |
| `interop-vector.json`、`web-interop-test.js` | JS ↔ Kotlin 互通测试向量与校验脚本（`node docs/web-interop-test.js`） |
| `e2e-join-test.js` | Node 端模拟「加入方」的互通测试：`node docs/e2e-join-test.js <邀请码>`，配合网页里创建的邀请码可验证 握手 → 绑定 → 加密状态同步 全流程 |

## 开启 GitHub Pages

仓库 → **Settings** → **Pages** → Build and deployment：

- Source：`Deploy from a branch`
- Branch：`main`，目录选 `/docs` → Save

约 1 分钟后访问 <https://maijiajian.github.io/distant-app/> 即可。

## 与 App 数据互通

- 网页版与 Android App 使用完全相同的加密方式与 MQTT 主题结构
- 任意一端创建空间 → 另一端用邀请码加入（或反过来）→ 同一份 `spaceId / spaceKey` → 状态、消息、照片、电影房间实时同步
- 建议给页面一个 **https** 来源（GitHub Pages 本身就是 https）：浏览器只在 https / localhost 下开放 WebCrypto 与定位权限

## 已知限制（仅限网页版）

- B 站视频在网页里只能以 iframe 嵌入播放，读不到播放器进度，因此无法同步播放/暂停/倍速；b23.tv 短链也需要在 App 里解析
- iOS Safari 后台会冻结页面，可能收不到实时提醒（可以装 PWA 后从主屏幕打开）
