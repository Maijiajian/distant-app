/*!
 * OurSpace Web App (PWA) — 与 Android App 数据互通
 * 所有内容在本地用 AES-256-GCM 端到端加密，公共 MQTT 节点只做中转。
 */
(function () {
  'use strict';
  var C = globalThis.OSCore;
  // 网页版版本号：和 Android 包版本同步递增，用来确认自己打开的是不是最新版
  var APP_VER = '1.3.34';
  var $app = document.getElementById('app');
  var $toasts = document.getElementById('toasts');
  var $hearts = document.getElementById('hearts');
  var $ = function (id) { return document.getElementById(id); };
  var val = function (id) { var el = $(id); return el ? el.value : ''; };
  var sleep = function (ms) { return new Promise(function (r) { setTimeout(r, ms); }); };
  // 最近的 JS 异常：写进 localStorage（os.lastErr），「我们 → 看最近错误」能复制出来反馈
  var logErr = function (msg, src) {
    try {
      var box = JSON.parse(localStorage.getItem('os.lastErr') || '[]');
      box.push({ t: Date.now(), m: String(msg == null ? '' : msg).slice(0, 300), s: String(src == null ? '' : src).slice(0, 160) });
      localStorage.setItem('os.lastErr', JSON.stringify(box.slice(-6)));
    } catch (e) { }
  };
  globalThis.addEventListener('error', function (ev) {
    logErr((ev && ev.message) || 'error', (ev && (ev.filename || '') + ':' + (ev.lineno || 0)));
  });
  globalThis.addEventListener('unhandledrejection', function (ev) {
    var r = ev && ev.reason;
    logErr('promise: ' + ((r && (r.message || r.stack)) || r || 'unknown'), (r && r.stack ? String(r.stack).split('\n')[1] || '' : ''));
  });
  var esc = function (s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  };
  var LS = {
    get: function (k, d) { try { var v = localStorage.getItem(k); return v == null ? d : JSON.parse(v); } catch (e) { return d; } },
    set: function (k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) { } },
    del: function (k) { try { localStorage.removeItem(k); } catch (e) { } }
  };

  /* ============================================================
   *  全局状态
   * ============================================================ */
  function freshId() {
    var x = { userId: C.genUserId(), nickname: '', avatar: 'bunny', signature: '' };
    LS.set('os.id', x);
    return x;
  }
  var S = {
    id: LS.get('os.id', null) || freshId(),
    space: LS.get('os.space', null),
    state: null,
    view: 'welcome',
    tab: 0,
    chatOpen: false, chatDraft: '',
    modal: null,
    joinMsg: '',
    city: localStorage.getItem('os.city') || '',
    conn: false, connecting: false, mqtt: null, inviteTopic: '',
    clockOffset: 0,
    partnerPresence: LS.get('os.pp', null),
    partnerOnline: false,
    inviteRequests: [],
    join: null, joinTimer: null,
    approvedCache: {},
    pendingBlobs: LS.get('os.pending', []),
    blobProgress: {}, sentAt: {}, sendingBlob: {}, assemblies: {},
    urlCache: {},
    appliedVersion: -1, prevRoom: null,
    danmaku: [], filmDraft: '', durSec: 0, seekPreview: null,
    partnerBufferingAt: 0, movieBanner: '',
    cinemaFull: false, ctrlVisible: true, lastTouch: 0,
    videoKey: '', keepNode: null, keepNodeKey: '', hls: null, filmErr: '',
    recordedFilmKey: '',
    weather: LS.get('os.weather', {}),
    lastPos: null, locBusy: false, photoBusy: false,
    createDraft: { avatar: 'bunny' },
    placeDraft: null, lastPokeAt: 0,
    localVideo: null, vidAsm: {}, vidUrls: {}, vidRequested: {}, vidSent: {},
    mapZoom: null, lastViewKey: '', pendingInvite: '',
    adminPwd: LS.get('os.adminPwd', ''), adminRegAt: 0, spaceNo: '',
    filmFrames: {}, filmCapAt: 0, filmCardUrl: '', filmCardName: '', watchMs: 0, filmLooped: false, filmBestGap: 1e9,
    filmAligned: true, filmDriftBad: 0, filmLastSeekAt: 0, vidBudget: 1100000, vidCredit: 0, vidTickAt: 0
  };
  if (!S.id.nickname) S.id.nickname = '';
  LS.set('os.id', S.id);
  if (S.space && S.space.spaceId) {
    S.state = LS.get('os.state.' + S.space.spaceId, null) || C.defaultState();
    S.view = S.space.partnerId ? 'main' : 'invite';
  }
  try {
    var q = new URLSearchParams(location.search);
    var inv = q.get('invite') || q.get('code');
    if (inv) {
      var code = C.extractCode(inv);
      S.joinCodeDraft = C.formatCode(code);
      if (!S.space) S.view = 'join';
      else if (!S.space.partnerId) S.pendingInvite = S.joinCodeDraft;
    }
  } catch (e) { }

  /* ============================================================
   *  账号（OS-XXXXXX）：凭证包发布在 os/v1/acct/{hash}，broker 上只有密文
   * ============================================================ */
  S.acct = LS.get('os.acct', { account: '', salt: '', pwCheck: '' }) || { account: '', salt: '', pwCheck: '' };

  /** 开一条临时 MQTT 连接：读一个保留主题 / 发一条保留消息，用完就关 */
  function acctFetch(topic, timeoutMs) {
    return new Promise(function (resolve) {
      var done = false;
      var m = null;
      var finish = function (v) { if (done) return; done = true; try { if (m) m.stop(); } catch (e) { } resolve(v); };
      try {
        m = new C.Mqtt(brokerUrl(), 'os_acct_' + C.bytesToHex(C.rand(4)), {
          keepAlive: 45,
          onConnected: function () { m.subscribe([topic]); },
          onMessage: function (t, payload) {
            if (t !== topic) return;
            finish(C.fromUtf8(payload instanceof Uint8Array ? payload : new Uint8Array(payload)));
          },
          onDisconnected: function () { }
        });
        m.start();
      } catch (e) { finish(null); return; }
      setTimeout(function () { finish(null); }, timeoutMs || 9000);
    });
  }
  function acctPublish(topic, payload) {
    return new Promise(function (resolve) {
      var done = false;
      var m = null;
      var finish = function (v) { if (done) return; done = true; setTimeout(function () { try { if (m) m.stop(); } catch (e) { } }, 400); resolve(v); };
      try {
        m = new C.Mqtt(brokerUrl(), 'os_acct_' + C.bytesToHex(C.rand(4)), {
          keepAlive: 45,
          onConnected: function () { finish(m.publish(topic, C.utf8(payload), true)); },
          onMessage: function () { },
          onDisconnected: function () { }
        });
        m.start();
      } catch (e) { finish(false); return; }
      setTimeout(function () { finish(false); }, 9000);
    });
  }
  function acctDeviceId() {
    var s = (navigator.userAgent || 'web') + '|web';
    return C.bytesToHex(C.rand(6)).slice(0, 12) + '_' + (s.length % 97);
  }
  function buildVault(account) {
    return {
      v: 1, account: account, userId: S.id.userId,
      spaceId: (S.space && S.space.spaceId) || '', spaceKey: (S.space && S.space.spaceKeyB64) || '',
      profile: { nickname: S.id.nickname || '', avatar: S.id.avatar || '', signature: S.id.signature || '' },
      devices: [{ id: acctDeviceId(), name: '浏览器', platform: 'web', lastSeenAt: Date.now() }],
      updatedAt: Date.now()
    };
  }
  async function acctUpgrade(password) {
    var bad = C.passwordProblem(password);
    if (bad) throw new Error(bad);
    var account = S.acct.account || C.genAccount();
    if (!S.acct.account) {
      for (var i = 0; i < 8; i++) {
        var taken = await acctFetch(await C.accountTopic(account), 6000);
        if (!taken) break;
        account = C.genAccount();
      }
    }
    var salt = S.acct.salt || C.genSalt();
    var key = await C.pwKey(password, salt);
    var vault = buildVault(account);
    var ok = await acctPublish(await C.accountTopic(account), await C.sealVault(key, vault, salt));
    if (!ok) throw new Error('连不上账号节点（公共 MQTT），检查网络后重试');
    var rc = C.genRecoveryCode();
    await acctPublish(await C.accountRcTopic(account), await C.sealRecovery(rc, vault, C.genSalt()));
    S.acct = { account: account, salt: salt, pwCheck: await C.pwCheck(key) };
    LS.set('os.acct', S.acct);
    return { account: account, recovery: rc };
  }
  function applyAcctVault(vault, account, salt, keyBytes) {
    S.acct = { account: account, salt: salt, pwCheck: '' };
    LS.set('os.acct', S.acct);
    C.pwCheck(keyBytes).then(function (pc) { S.acct.pwCheck = pc; LS.set('os.acct', S.acct); });
    if (vault.userId && vault.userId !== S.id.userId) { S.id.userId = vault.userId; }
    if (vault.profile) {
      if (vault.profile.nickname) S.id.nickname = vault.profile.nickname;
      if (vault.profile.avatar) S.id.avatar = vault.profile.avatar;
      if (vault.profile.signature != null) S.id.signature = vault.profile.signature;
    }
    LS.set('os.id', S.id);
    if (vault.spaceId && vault.spaceKey) {
      S.space = { spaceId: vault.spaceId, spaceKeyB64: vault.spaceKey, partnerId: (S.space && S.space.spaceId === vault.spaceId && S.space.partnerId) || '' };
      LS.set('os.space', S.space);
      S.state = LS.get('os.state.' + S.space.spaceId, null) || C.defaultState();
      S.appliedVersion = -1;
      S.view = 'main';
    }
  }
  async function acctLogin(accountRaw, password) {
    var account = C.normalizeAccount(accountRaw);
    if (!C.isAccount(account)) throw new Error('账号格式：OS- 加 6 位数字，例如 OS-123456');
    if (!password) throw new Error('请输入密码');
    var envJson = await acctFetch(await C.accountTopic(account));
    if (!envJson) throw new Error('账号或密码不对');
    var env = null; try { env = JSON.parse(envJson); } catch (e) { env = null; }
    if (!env || !env.salt) throw new Error('账号或密码不对');
    var key = await C.pwKey(password, env.salt);
    var vault = await C.openVault(key, envJson);
    if (!vault) throw new Error('账号或密码不对');
    applyAcctVault(vault, account, env.salt, key);
    return true;
  }
  async function acctReset(accountRaw, rcCode, newPassword) {
    var account = C.normalizeAccount(accountRaw);
    if (!C.isAccount(account)) throw new Error('账号格式：OS- 加 6 位数字，例如 OS-123456');
    var bad = C.passwordProblem(newPassword);
    if (bad) throw new Error(bad);
    var rcJson = await acctFetch(await C.accountRcTopic(account));
    var vault = rcJson ? await C.openRecovery(rcCode, rcJson) : null;
    if (!vault) throw new Error('账号或恢复码不对');
    var salt = C.genSalt();
    var key = await C.pwKey(newPassword, salt);
    vault = Object.assign({}, vault, { account: account, updatedAt: Date.now() });
    var ok = await acctPublish(await C.accountTopic(account), await C.sealVault(key, vault, salt));
    if (!ok) throw new Error('连不上账号节点（公共 MQTT），检查网络后重试');
    var rc = C.genRecoveryCode();
    await acctPublish(await C.accountRcTopic(account), await C.sealRecovery(rc, vault, C.genSalt()));
    applyAcctVault(vault, account, salt, key);
    return { recovery: rc };
  }
  async function acctChangePassword(oldPw, newPw) {
    var a = S.acct || {};
    if (!a.account) throw new Error('还没有账号，请先升级账号');
    var bad = C.passwordProblem(newPw);
    if (bad) throw new Error(bad);
    var oldKey = await C.pwKey(oldPw, a.salt || '');
    if (a.pwCheck && (await C.pwCheck(oldKey)) !== a.pwCheck) throw new Error('旧密码不对');
    var envJson = await acctFetch(await C.accountTopic(a.account));
    var vault = (envJson ? await C.openVault(oldKey, envJson) : null) || buildVault(a.account);
    var salt = C.genSalt();
    var key = await C.pwKey(newPw, salt);
    vault = Object.assign({}, vault, { account: a.account, updatedAt: Date.now() });
    var ok = await acctPublish(await C.accountTopic(a.account), await C.sealVault(key, vault, salt));
    if (!ok) throw new Error('连不上账号节点（公共 MQTT），检查网络后重试');
    S.acct = { account: a.account, salt: salt, pwCheck: await C.pwCheck(key) };
    LS.set('os.acct', S.acct);
    return true;
  }

  /* ============================================================
   *  轻量 UI 反馈
   * ============================================================ */
  function toast(msg, ms) {
    var d = document.createElement('div');
    d.className = 'toast';
    d.textContent = msg;
    $toasts.appendChild(d);
    setTimeout(function () {
      d.style.transition = 'opacity .3s'; d.style.opacity = '0';
      setTimeout(function () { if (d.parentNode) d.parentNode.removeChild(d); }, 320);
    }, ms || 2400);
  }
  function hearts(n) {
    var arr = ['⭐', '💫', '✨', '💙', '🪐'];
    for (var i = 0; i < (n || 8); i++) {
      var s = document.createElement('span');
      s.textContent = arr[i % arr.length];
      s.style.left = (8 + Math.random() * 84) + 'vw';
      s.style.bottom = '10vh';
      s.style.animationDelay = (Math.random() * 0.4) + 's';
      $hearts.appendChild(s);
      (function (el) { setTimeout(function () { if (el.parentNode) el.parentNode.removeChild(el); }, 2900); })(s);
    }
  }
  function vibrate(ms) { try { if (navigator.vibrate) navigator.vibrate(ms); } catch (e) { } }

  /* ============================================================
   *  本地存储：IndexedDB（照片原图）
   * ============================================================ */
  var dbp = null;
  function idb() {
    if (!dbp) {
      dbp = new Promise(function (res, rej) {
        var r = indexedDB.open('ourspace', 1);
        r.onupgradeneeded = function () {
          var db = r.result;
          if (!db.objectStoreNames.contains('blobs')) db.createObjectStore('blobs');
        };
        r.onsuccess = function () { res(r.result); };
        r.onerror = function () { rej(r.error); };
      });
    }
    return dbp;
  }
  async function blobPut(id, bytes) {
    var db = await idb();
    return new Promise(function (res, rej) {
      var t = db.transaction('blobs', 'readwrite');
      t.objectStore('blobs').put(bytes, id);
      t.oncomplete = function () { res(); };
      t.onerror = function () { rej(t.error); };
    });
  }
  async function blobGet(id) {
    try {
      var db = await idb();
      return await new Promise(function (res, rej) {
        var r = db.transaction('blobs').objectStore('blobs').get(id);
        r.onsuccess = function () { res(r.result || null); };
        r.onerror = function () { rej(r.error); };
      });
    } catch (e) { return null; }
  }
  async function blobDel(id) {
    try {
      var db = await idb();
      return await new Promise(function (res) {
        var t = db.transaction('blobs', 'readwrite');
        t.objectStore('blobs').delete(id);
        t.oncomplete = function () { res(); };
        t.onerror = function () { res(); };
      });
    } catch (e) { }
  }
  function blobUrl(id, bytes) {
    if (S.urlCache[id]) return S.urlCache[id];
    var u = URL.createObjectURL(new Blob([bytes], { type: 'image/jpeg' }));
    S.urlCache[id] = u;
    return u;
  }

  /* ============================================================
   *  空间与状态存取
   * ============================================================ */
  var spaceKey = function () { return C.b64uToBytes(S.space.spaceKeyB64); };
  function persistState() { if (S.space && S.state) LS.set('os.state.' + S.space.spaceId, S.state); }
  function saveSpace() { if (S.space) LS.set('os.space', S.space); else LS.del('os.space'); }
  function savePending() { LS.set('os.pending', S.pendingBlobs); }
  function myProfile() {
    var old = (S.state && S.state.profiles && S.state.profiles[S.id.userId]) || {};
    return Object.assign({
      userId: S.id.userId, nickname: S.id.nickname || '小星', avatar: S.id.avatar || 'bunny',
      birthday: '', city: S.city || '', tz: C.tzId(), signature: S.id.signature || '',
      status: 'online', statusText: '', favColor: '#7BD8FF'
    }, old, { userId: S.id.userId, updatedAt: old.updatedAt || Date.now() });
  }
  function profileOf(uid) { return (S.state && S.state.profiles && S.state.profiles[uid]) || null; }
  function partnerOf() { return S.space && S.space.partnerId ? profileOf(S.space.partnerId) : null; }
  /** 合并完 state 后，把本机缓存的「我的昵称 / 头像 / 签名」对齐到合并结果（网页改过名或 App 改过名，两边显示才会一致） */
  function syncSelfFromState() {
    try {
      var me = profileOf(S.id.userId);
      if (!me) return;
      var changed = false;
      if (me.nickname && me.nickname !== S.id.nickname) { S.id.nickname = me.nickname; changed = true; }
      if (me.avatar && me.avatar !== S.id.avatar) { S.id.avatar = me.avatar; changed = true; }
      if (me.signature != null && me.signature !== S.id.signature) { S.id.signature = me.signature; changed = true; }
      if (changed) LS.set('os.id', S.id);
    } catch (e) { }
  }
  function nickOf(uid) {
    if (!uid) return 'TA';
    if (uid === S.id.userId) {
      var me = profileOf(uid);
      return (me && me.nickname) || S.id.nickname || '我';
    }
    var p = profileOf(uid);
    return (p && p.nickname) || 'TA';
  }
  function mutateState(fn, doRender) {
    if (!S.state) return;
    try { S.state = fn(S.state) || S.state; } catch (e) { console.warn('mutateState', e); }
    persistState();
    schedulePublish(240);
    if (doRender !== false) scheduleRender();
  }
  var pubTimer = null;
  function schedulePublish(ms) {
    if (pubTimer) clearTimeout(pubTimer);
    pubTimer = setTimeout(function () { pubTimer = null; publishState(); }, ms == null ? 240 : ms);
  }
  async function publishState() {
    if (!S.space || !S.state || !S.mqtt || !S.mqtt.connected) return;
    try {
      var enc = await C.aesEnc(spaceKey(), C.utf8(JSON.stringify(S.state)), 'state');
      S.mqtt.publish(C.topics.state(S.space.spaceId), enc, true);
    } catch (e) { console.warn('publishState', e); }
    registerAdmin(false);
  }

  /* ============================================================
   *  后台管理登记：把「空间编号 + 空间密钥 + 基本信息」用管理口令加密后保留发布
   *  只有知道管理口令的人（管理后台）才能解开，公共节点上只有密文
   * ============================================================ */
  function refreshSpaceNo() {
    if (!S.space || !S.space.spaceId) { S.spaceNo = ''; return Promise.resolve(''); }
    return C.spaceNo(S.space.spaceId).then(function (no) { S.spaceNo = no; return no; });
  }
  function adminRegPayload() {
    var st = S.state || C.defaultState();
    var live = function (arr) { return (arr || []).filter(function (x) { return x && !x.deleted; }); };
    var members = [];
    [S.id.userId, S.space.partnerId].forEach(function (uid) {
      if (!uid) return;
      var p = profileOf(uid) || (uid === S.id.userId ? myProfile() : null);
      members.push({ id: uid, nick: (p && p.nickname) || 'TA', av: (p && p.avatar) || 'bunny' });
    });
    return {
      v: 1, spaceId: S.space.spaceId, spaceNo: S.spaceNo || '',
      key: S.space.spaceKeyB64, name: (st.meta && st.meta.spaceName) || '我们的星河小屋',
      boundAt: S.space.boundAt || 0, regAt: Date.now(), device: 'web',
      members: members,
      stats: {
        photos: live(st.photos).length, msgs: (st.messages || []).length,
        annivs: live(st.anniversaries).length, events: live(st.events).length, places: live(st.places).length
      }
    };
  }
  async function registerAdmin(force) {
    if (!S.space || !S.space.spaceId || !S.adminPwd || !S.mqtt || !S.mqtt.connected) return false;
    if (!force && Date.now() - (S.adminRegAt || 0) < 30000) return false;
    try {
      if (!S.spaceNo) await refreshSpaceNo();
      var key = await C.adminKey(S.adminPwd);
      var enc = await C.aesEnc(key, C.utf8(JSON.stringify(adminRegPayload())), C.ADMIN_REG_AAD);
      var ok = S.mqtt.publish(C.adminRegTopic(S.space.spaceId), enc, true);
      if (ok) S.adminRegAt = Date.now();
      if (force) scheduleRender();
      return !!ok;
    } catch (e) { console.warn('registerAdmin', e); return false; }
  }
  function setAdminPwd(pwd) {
    S.adminPwd = String(pwd || '').trim();
    if (S.adminPwd) LS.set('os.adminPwd', S.adminPwd); else LS.del('os.adminPwd');
    S.adminRegAt = 0;
    registerAdmin(true);
    toast(S.adminPwd ? '🛠 管理口令已保存，这个空间已登记到后台' : '已清空管理口令：后台将看不到这个空间', 2600);
  }

  /* ============================================================
   *  MQTT：空间连接
   * ============================================================ */
  function brokerUrl() { return localStorage.getItem('os.broker') || 'wss://broker.emqx.io:8084/mqtt'; }
  function disconnectMqtt() {
    if (S.joinTimer) { clearInterval(S.joinTimer); S.joinTimer = null; }
    var old = S.mqtt;
    S.mqtt = null; S.conn = false; S.connecting = false;
    if (old) { try { old.stop(); } catch (e) { } }
  }
  async function presencePayload(online, ts) {
    var p = profileOf(S.id.userId) || myProfile();
    var obj = {
      userId: S.id.userId, online: !!online, status: p.status || 'online', statusText: p.statusText || '',
      tz: C.tzId(), city: S.city || p.city || '', ts: ts || Date.now(),
      battery: S.battery ? Math.round(S.battery.level * 100) : -1, charging: S.battery ? !!S.battery.charging : false
    };
    return C.aesEnc(spaceKey(), C.utf8(JSON.stringify(obj)), 'presence');
  }
  try {
    if (navigator.getBattery) {
      navigator.getBattery().then(function (b) {
        S.battery = b;
        b.addEventListener('levelchange', function () { publishPresence(true); });
        b.addEventListener('chargingchange', function () { publishPresence(true); });
      }).catch(function () { });
    }
  } catch (e) { }
  async function publishPresence(online, ts) {
    if (!S.space || !S.mqtt) return;
    try {
      var enc = await presencePayload(online !== false, ts);
      S.willPayload = enc;
      S.mqtt.publish(C.topics.presence(S.space.spaceId, S.id.userId), enc, true);
    } catch (e) { }
  }
  async function connectSpace() {
    disconnectMqtt();
    if (!S.space || !S.space.spaceId) return;
    var sid = S.space.spaceId, uid = S.id.userId;
    S.connecting = true;
    scheduleRender();
    var will = null;
    try { will = await presencePayload(false, Date.now()); } catch (e) { }
    S.inviteTopic = '';
    var m = new C.Mqtt(brokerUrl(), 'os_web_' + uid + '_' + C.bytesToHex(C.rand(3)), {
      willTopic: C.topics.presence(sid, uid), willPayload: will || new Uint8Array(0), willRetain: true,
      keepAlive: 45,
      onConnected: function () {
        S.conn = true; S.connecting = false;
        publishPresence(true);
        publishState();
        kickBlobs();
        refreshSpaceNo().then(function () { registerAdmin(false); scheduleRender(); });
        scheduleRender();
      },
      onDisconnected: function () { S.conn = false; scheduleRender(); },
      onMessage: function (t, p) { handleSpaceMessage(t, p); }
    });
    m.subscribe([C.topics.state(sid), C.topics.presenceAll(sid), C.topics.blobWild(sid), C.topics.ack(sid), C.topics.room(sid)]);
    if (!S.space.partnerId && S.space.inviteActive && S.space.inviteCode) {
      C.inviteTopic(S.space.inviteCode).then(function (t) {
        S.inviteTopic = t;
        if (S.mqtt === m) m.subscribe([t]);
      });
    }
    S.mqtt = m;
    m.start();
  }
  function reconnect() { if (S.space) connectSpace(); else if (S.join) connectJoin(); }

  /* ---------- 收到空间消息 ---------- */
  function handleSpaceMessage(topic, payload) {
    if (!S.space) return;
    var sid = S.space.spaceId;
    if (topic === C.topics.state(sid)) { handleRemoteState(payload); return; }
    if (topic.indexOf('os/v1/s/' + sid + '/p/') === 0) { handlePresence(payload); return; }
    if (topic.indexOf('os/v1/s/' + sid + '/b/') === 0) { handleBlobChunk(topic, payload); return; }
    if (topic === C.topics.ack(sid)) { handleAck(payload); return; }
    if (topic === C.topics.room(sid)) { handleRoomMsg(payload); return; }
    if (S.inviteTopic && topic === S.inviteTopic) handleJoinRequest(payload);
  }

  async function handleRemoteState(payload) {
    var plain = await C.aesDec(spaceKey(), payload, 'state');
    if (!plain) return;
    var remote;
    try { remote = JSON.parse(C.fromUtf8(plain)); } catch (e) { return; }
    if (remote.unbound) { await onUnboundByPartner(remote); return; }
    S.state = C.merge(S.state, remote);
    persistState();
    syncSelfFromState();
    ensureBlobUrls();
    requestMissingBlobs();
    scheduleRender();
  }

  async function handlePresence(payload) {
    var plain = await C.aesDec(spaceKey(), payload, 'presence');
    if (!plain) return;
    var p;
    try { p = JSON.parse(C.fromUtf8(plain)); } catch (e) { return; }
    if (!p.userId || p.userId === S.id.userId) return;
    S.partnerPresence = p;
    LS.set('os.pp', p);
    if (p.online && p.ts) {
      var sample = p.ts - Date.now();
      S.clockOffset = S.clockOffset ? Math.round(S.clockOffset * 0.8 + sample * 0.2) : sample;
    }
    if (p.city && S.state && S.state.profiles[p.userId]) {
      var pr = S.state.profiles[p.userId];
      if (pr.city !== p.city || (p.tz && pr.tz !== p.tz)) {
        S.state.profiles[p.userId] = Object.assign({}, pr, { city: p.city, tz: p.tz || pr.tz });
        persistState();
      }
    }
    recomputeOnline();
    kickBlobs();
    scheduleRender();
  }
  function recomputeOnline() {
    var p = S.partnerPresence;
    var on = !!(p && p.online && Date.now() - (p.ts || 0) < 80000);
    if (on !== S.partnerOnline) {
      S.partnerOnline = on;
      if (on && S.state && S.state.filmRoom && S.state.filmRoom.active && S.tab === 2) toast('💗 ' + nickOf(S.space.partnerId) + ' 来一起看啦');
      scheduleRender();
    }
  }

  /* ---------- 房间短消息 ---------- */
  async function sendRoom(type, text, extra) {
    if (!S.space || !S.mqtt || !S.mqtt.connected) { toast('还没连上网络，稍等一下再试'); return; }
    try {
      var msg = { type: type, from: S.id.userId, ts: Date.now(), text: text || '', extra: extra || '' };
      var enc = await C.aesEnc(spaceKey(), C.utf8(JSON.stringify(msg)), 'room');
      S.mqtt.publish(C.topics.room(S.space.spaceId), enc, false);
    } catch (e) { }
  }
  async function handleRoomMsg(payload) {
    var plain = await C.aesDec(spaceKey(), payload, 'room');
    if (!plain) return;
    var m;
    try { m = JSON.parse(C.fromUtf8(plain)); } catch (e) { return; }
    if (!m || m.from === S.id.userId) return;
    var name = nickOf(m.from);
    switch (m.type) {
      case 'poke':
        S.lastPokeAt = Date.now();
        toast('💗 ' + name + ' 想你了');
        hearts(10);
        vibrate(80);
        scheduleRender();
        break;
      case 'danmaku':
        S.danmaku.push({ from: m.from, name: name, text: m.text || '', ts: Date.now() });
        S.danmaku = S.danmaku.slice(-40);
        renderDanmaku();
        break;
      case 'buffering':
        S.partnerBufferingAt = Date.now();
        scheduleRender();
        break;
      case 'blobreq':
        if (m.extra) uploadBlob(m.extra);
        break;
      case 'vidreq':
        if (S.localVideo && S.localVideo.id === (m.extra || '')) sendVideoChunks(S.localVideo.id, S.localVideo.file || S.localVideo.bytes);
        break;
      case 'movie_invite':
        S.movieBanner = m.text || '一部电影';
        toast('🎬 ' + name + ' 开始了《' + S.movieBanner + '》，快来一起看！', 4200);
        vibrate(160);
        scheduleRender();
        break;
      case 'joined':
        toast('💗 ' + name + ' 来一起看啦');
        break;
      case 'touch':
        onTouchReceived(m.text || 'heart', name);
        break;
      case 'rtc_offer':
      case 'rtc_answer':
      case 'rtc_need':
      case 'rtc_ice':
      case 'rtc_bye':
        onRtcSignal(m.type, m.text || '');
        break;
    }
  }

  /* ============================================================
   *  视频通话（WebRTC，信令走现有加密房间通道）
   * ============================================================ */
  var CALL = {
    pc: null, local: null, remote: null, cam: false, mic: false, front: true,
    conn: '', err: '', pendingIce: [], remoteSet: false, active: false,
    videoTrack: null, audioTrack: null, offering: false, remoteCam: false,
    pip: null, minimized: false, x: null, y: null, showSelf: true, selfNode: null, videoNode: null,
    audioUnlocked: false, movieVol: 1, touchBarShown: false
  };
  var RTC_ICE = [
    { urls: 'stun:stun.l.google.com:19302' },
    { urls: 'stun:stun.cloudflare.com:3478' },
    { urls: 'stun:stun.qq.com:3478' },
    { urls: 'stun:stun.miwifi.com:3478' },
    { urls: 'turn:relay.metered.ca:80', username: 'openrelayproject', credential: 'openrelayproject' },
    { urls: 'turn:relay.metered.ca:443?transport=tcp', username: 'openrelayproject', credential: 'openrelayproject' }
  ];
  function rtcSupported() {
    return !!(navigator.mediaDevices && navigator.mediaDevices.getUserMedia && globalThis.RTCPeerConnection);
  }
  function touchLabel(kind) {
    var map = { headpat: '摸摸头', heart: '爱心', hug: '抱抱', poke: '戳一戳', miss: '想你了' };
    return map[kind] || (kind && kind.length <= 12 ? kind : '互动');
  }
  function onTouchReceived(kind, name) {
    S.lastTouch = { kind: kind, from: name || 'TA', ts: Date.now() };
    toast('💞 ' + (name || 'TA') + ' 给你' + touchLabel(kind), 2600);
    if (kind === 'heart' || kind === 'miss') hearts(8);
  }
  function sendTouch(kind) {
    if (!S.space) return;
    sendRoom('touch', kind || 'heart');
    toast('已' + touchLabel(kind || 'heart') + ' 💗', 1600);
  }
  /* 谁 userId 小谁主叫：双方同时点摄像头也不会互抢 offer（跟 App 端同一套规矩） */
  function iAmOfferer() {
    var partner = (S.space && S.space.partnerId) || '';
    return !partner || (S.id.userId < partner);
  }
  function callEnsurePc(offerer) {
    if (!rtcSupported()) {
      CALL.err = '这个浏览器不支持视频通话（请用 Chrome / Edge / Safari 新版）';
      toast(CALL.err, 3600);
      return null;
    }
    if (CALL.pc) return CALL.pc;
    var pc = new RTCPeerConnection({ iceServers: RTC_ICE });
    CALL.pc = pc;
    pc.onicecandidate = function (e) {
      if (e.candidate) sendRoom('rtc_ice', JSON.stringify(e.candidate));
    };
    pc.oniceconnectionstatechange = function () {
      var st = pc.iceConnectionState;
      CALL.conn = st === 'connected' || st === 'completed' ? 'connected'
        : st === 'disconnected' ? 'reconnecting' : st === 'failed' ? 'failed'
        : st === 'checking' ? 'connecting' : CALL.conn;
      callRenderUi();
    };
    pc.ontrack = function (ev) {
      var track = ev.track;
      var stream = (ev.streams && ev.streams[0]) || CALL.remote || new MediaStream();
      try {
        if (!stream.getTracks().some(function (x) { return x.id === track.id; })) stream.addTrack(track);
      } catch (e) { }
      CALL.remote = stream;
      CALL.active = true;
      if (track.kind === 'video') {
        // 对方的视频轨在「收不到画面」时是 muted 的，这时别显示黑屏，显示对方头像更清楚
        if (CALL.remoteCam !== !track.muted) { CALL.remoteCam = !track.muted; callRenderUi(); }
        try { track.onunmute = function () { CALL.remoteCam = true; callRenderUi(); }; } catch (e) { }
        try { track.onmute = function () { CALL.remoteCam = false; callRenderUi(); }; } catch (e) { }
      }
      callBuildPip();
      if (CALL.videoNode) { try { CALL.videoNode.srcObject = stream; CALL.videoNode.play().catch(function () { }); } catch (e) { } }
      callRenderUi();
      scheduleRender();
    };
    if (offerer) {
      try {
        pc.addTransceiver('video', { direction: 'sendrecv' });
        pc.addTransceiver('audio', { direction: 'sendrecv' });
      } catch (e) { }
    }
    return pc;
  }
  async function callGetMedia(cam, mic) {
    var audio = mic ? { echoCancellation: true, noiseSuppression: true, autoGainControl: true } : false;
    var video = cam ? { facingMode: CALL.front ? 'user' : 'environment', width: { ideal: 640 }, height: { ideal: 480 } } : false;
    if (!audio && !video) return null;
    toast(cam ? '正在请求摄像头权限…' : '正在请求麦克风权限…', 2200);
    var req = navigator.mediaDevices.getUserMedia({ audio: audio, video: video });
    return await Promise.race([
      req,
      new Promise(function (_, rej) { setTimeout(function () { rej(new Error('等权限超时（请在地址栏允许摄像头/麦克风后重试）')); }, 20000); })
    ]);
  }
  /* 把本地轨贴到已经协商好的 transceiver 上（不新增 m-line，也不用重新 offer） */
  function callAttachTracks() {
    var pc = CALL.pc;
    if (!pc || !pc.getTransceivers) return;
    try {
      pc.getTransceivers().forEach(function (t) {
        var kind = (t.receiver && t.receiver.track && t.receiver.track.kind) || '';
        if (kind === 'video' && CALL.videoTrack) { try { t.sender.replaceTrack(CALL.videoTrack); t.direction = 'sendrecv'; } catch (e) { } }
        if (kind === 'audio' && CALL.audioTrack) { try { t.sender.replaceTrack(CALL.audioTrack); t.direction = 'sendrecv'; } catch (e) { } }
      });
    } catch (e) { }
  }
  /* 收到对方 offer 后，把每条轨都摆成 sendrecv（就算现在还没开摄像头）：这样之后打开摄像头不用再协商，
     否则 answer 里是 recvonly，后开的画面永远发不出去 */
  function callForceSendRecv() {
    var pc = CALL.pc;
    if (!pc || !pc.getTransceivers) return;
    try {
      pc.getTransceivers().forEach(function (t) {
        var kind = (t.receiver && t.receiver.track && t.receiver.track.kind) || (t.sender && t.sender.track && t.sender.track.kind) || '';
        if (kind === 'video' || kind === 'audio') {
          try { t.direction = 'sendrecv'; } catch (e) { }
        }
      });
    } catch (e) { }
  }
  /* 等 ICE 候选收集完（最多 2.5 秒）再把 SDP 发出去：公共节点偶尔会吞 rtc_ice 消息，
     把候选直接写进 SDP 里，少丢几条也能连上 */
  function callSendSdp(type) {
    var pc = CALL.pc;
    if (!pc) return;
    var t0 = Date.now();
    (function poll() {
      if (CALL.pc !== pc) return;
      var st = pc.iceGatheringState;
      if (st !== 'complete' && Date.now() - t0 < 2500) { setTimeout(poll, 250); return; }
      var sdp = (pc.localDescription && pc.localDescription.sdp) || '';
      if (!sdp) return;
      sendRoom(type === 'offer' ? 'rtc_offer' : 'rtc_answer', JSON.stringify({ type: type, sdp: sdp }));
    })();
  }
  async function callStartOrNegotiate() {
    var pc = CALL.pc;
    if (!pc) return;
    if (CALL.remoteSet) {
      // 已经连过一次（通道协商完了）：新打开的摄像头要再协商一次，否则对方收不到画面
      callAttachTracks();
      if (iAmOfferer()) await callRenegotiate(); else sendRoom('rtc_need', '');
      return;
    }
    if (iAmOfferer()) { callAttachTracks(); await callRenegotiate(); }
    else sendRoom('rtc_need', '');
  }
  async function callSetCam(on) {
    if (on && !rtcSupported()) { CALL.err = '这个浏览器不支持视频通话'; callRenderUi(); return; }
    try {
      if (on) {
        var s = await callGetMedia(true, false);
        if (!s) return;
        CALL.videoTrack = s.getVideoTracks()[0] || null;
        CALL.local = CALL.local || new MediaStream();
        if (CALL.videoTrack) CALL.local.addTrack(CALL.videoTrack);
        callEnsurePc(iAmOfferer());
        CALL.cam = true; CALL.active = true; CALL.err = '';
        callBuildPip();
        await callStartOrNegotiate();
      } else {
        if (CALL.videoTrack) {
          try { CALL.pc && callAttachTracks(); } catch (e) { }
          try {
            CALL.pc && CALL.pc.getTransceivers().forEach(function (t) {
              var kind = (t.receiver && t.receiver.track && t.receiver.track.kind) || '';
              if (kind === 'video') t.sender.replaceTrack(null);
            });
          } catch (e) { }
          try { CALL.videoTrack.stop(); } catch (e) { }
          try { CALL.local && CALL.local.removeTrack(CALL.videoTrack); } catch (e) { }
          CALL.videoTrack = null;
        }
        CALL.cam = false;
      }
    } catch (e) {
      CALL.cam = false;
      CALL.err = '摄像头打开失败：' + ((e && (e.name === 'NotAllowedError' ? '你拒绝了摄像头权限' : e.message)) || '未知错误');
      toast(CALL.err, 3600);
    }
    callRenderUi(); scheduleRender();
  }
  async function callSetMic(on) {
    try {
      if (on) {
        var s = await callGetMedia(false, true);
        if (!s) return;
        CALL.audioTrack = s.getAudioTracks()[0] || null;
        CALL.local = CALL.local || new MediaStream();
        if (CALL.audioTrack) CALL.local.addTrack(CALL.audioTrack);
        callEnsurePc(iAmOfferer());
        CALL.mic = true; CALL.active = true; CALL.err = '';
        callBuildPip();
        await callStartOrNegotiate();
      } else {
        if (CALL.audioTrack) {
          try {
            CALL.pc && CALL.pc.getTransceivers().forEach(function (t) {
              var kind = (t.receiver && t.receiver.track && t.receiver.track.kind) || '';
              if (kind === 'audio') t.sender.replaceTrack(null);
            });
          } catch (e) { }
          try { CALL.audioTrack.stop(); } catch (e) { }
          try { CALL.local && CALL.local.removeTrack(CALL.audioTrack); } catch (e) { }
          CALL.audioTrack = null;
        }
        CALL.mic = false;
      }
    } catch (e) {
      CALL.mic = false;
      CALL.err = '麦克风打开失败：' + ((e && (e.name === 'NotAllowedError' ? '你拒绝了麦克风权限' : e.message)) || '未知错误');
      toast(CALL.err, 3600);
    }
    callRenderUi(); scheduleRender();
  }
  async function callSwitchCamera() {
    if (!CALL.cam) return;
    CALL.front = !CALL.front;
    await callSetCam(false);
    await callSetCam(true);
    toast(CALL.front ? '已切到前置摄像头' : '已切到后置摄像头', 1600);
  }
  async function callRenegotiate() {
    var pc = CALL.pc;
    if (!pc) return;
    if (!iAmOfferer()) { sendRoom('rtc_need', ''); return; }
    if (CALL.offering) return;
    CALL.offering = true;
    try {
      if (pc.signalingState && pc.signalingState !== 'stable') { CALL.offering = false; return; }
      var offer = await pc.createOffer();
      await pc.setLocalDescription(offer);
      CALL.offering = false;
      callSendSdp('offer');
    } catch (e) {
      CALL.offering = false;
      CALL.err = '通话连接失败：' + (e.message || '');
      callRenderUi();
    }
  }
  async function onRtcSignal(type, text) {
    var data = null;
    try { data = JSON.parse(text); } catch (e) { data = null; }
    if (type === 'rtc_bye') { callRemoteHungUp(); return; }
    if (!rtcSupported()) return;
    try {
      if (type === 'rtc_need') {
        if (iAmOfferer()) {
          callEnsurePc(true);
          callForceSendRecv();
          callAttachTracks();
          await callRenegotiate();
        }
        return;
      }
      if (type === 'rtc_offer' && iAmOfferer()) return; // 我才是主叫方，忽略对方抢发的 offer
      if (type === 'rtc_offer') {
        var pc = callEnsurePc(false);
        if (!pc) return;
        CALL.active = true;
        await pc.setRemoteDescription({ type: 'offer', sdp: data && data.sdp });
        CALL.remoteSet = true;
        callFlushIce();
        callForceSendRecv();
        callAttachTracks();
        var ans = await pc.createAnswer();
        await pc.setLocalDescription(ans);
        callSendSdp('answer');
        callBuildPip();
        callRenderUi();
      } else {
        var pc2 = CALL.pc || callEnsurePc(iAmOfferer());
        if (!pc2) return;
        if (type === 'rtc_answer') {
          await pc2.setRemoteDescription({ type: 'answer', sdp: data && data.sdp });
          CALL.remoteSet = true;
          callFlushIce();
          callAttachTracks();
        } else if (type === 'rtc_ice') {
          if (!CALL.remoteSet) CALL.pendingIce.push(data);
          else await pc2.addIceCandidate(data);
        }
      }
    } catch (e) { CALL.err = '接听失败：' + (e.message || ''); callRenderUi(); }
  }
  function callFlushIce() {
    var list = CALL.pendingIce.splice(0);
    list.forEach(function (c) { try { CALL.pc && CALL.pc.addIceCandidate(c); } catch (e) { } });
  }
  function callRemoteHungUp() {
    var had = CALL.cam || CALL.mic || CALL.active;
    callTeardown();
    if (had) toast('📴 对方的视频通话已结束', 2600);
    scheduleRender();
  }
  function callHangUp(notify) {
    if (notify !== false) sendRoom('rtc_bye', '');
    callTeardown();
    scheduleRender();
  }
  function callTeardown() {
    try { CALL.local && CALL.local.getTracks().forEach(function (t) { t.stop(); }); } catch (e) { }
    try { CALL.videoTrack && CALL.videoTrack.stop(); } catch (e) { }
    try { CALL.audioTrack && CALL.audioTrack.stop(); } catch (e) { }
    try { CALL.pc && CALL.pc.close(); } catch (e) { }
    CALL.local = null; CALL.remote = null; CALL.pc = null; CALL.cam = false; CALL.mic = false;
    CALL.videoTrack = null; CALL.audioTrack = null; CALL.offering = false;
    CALL.active = false; CALL.conn = ''; CALL.remoteSet = false; CALL.pendingIce = [];
    CALL.remoteCam = false;
    if (CALL.pip && CALL.pip.parentNode) CALL.pip.parentNode.removeChild(CALL.pip);
    CALL.pip = null;
  }
  function callBuildPip() {
    if (!CALL.active || !CALL.local && !CALL.remote) return;
    if (CALL.pip) return;
    var d = document.createElement('div');
    d.className = 'call-pip';
    d.id = 'callPip';
    d.innerHTML = '<div class="cp-main"><video id="callRemote" autoplay playsinline muted="false"></video>' +
      '<div class="cp-avatar" id="callAvatar" style="display:none"><div class="cp-ava" id="callAvaEmoji"></div><div class="cp-name" id="callAvaName"></div><div class="cp-state" id="callAvaState"></div></div>' +
      '<video id="callSelf" class="cp-self" autoplay playsinline muted></video></div>' +
      '<div class="cp-bar" id="callBar">' +
      '<button data-act="call-cam" id="callCamBtn">📷</button>' +
      '<button data-act="call-mic" id="callMicBtn">🎙</button>' +
      '<button data-act="call-switch" id="callSwBtn">🔄</button>' +
      '<button data-act="call-min" id="callMinBtn">➖</button>' +
      '<button data-act="call-hangup" id="callHangBtn">⛔</button></div>' +
      '<div class="cp-msg" id="callMsg"></div>';
    document.body.appendChild(d);
    CALL.pip = d;
    CALL.videoNode = d.querySelector('#callRemote');
    CALL.selfNode = d.querySelector('#callSelf');
    if (CALL.remote) { try { CALL.videoNode.srcObject = CALL.remote; CALL.videoNode.play().catch(function () { }); } catch (e) { } }
    if (CALL.local) { try { CALL.selfNode.srcObject = CALL.local; CALL.selfNode.play().catch(function () { }); } catch (e) { } }
    // 拖动
    var dragging = false, sx = 0, sy = 0, ox = 0, oy = 0;
    d.querySelector('.cp-main').addEventListener('pointerdown', function (e) {
      if (e.target && e.target.tagName === 'BUTTON') return;
      dragging = true; sx = e.clientX; sy = e.clientY;
      var r = d.getBoundingClientRect(); ox = r.left; oy = r.top;
      try { d.setPointerCapture(e.pointerId); } catch (err) { }
    });
    d.addEventListener('pointermove', function (e) {
      if (!dragging) return;
      var w = d.offsetWidth, h = d.offsetHeight;
      var nx = Math.max(0, Math.min(window.innerWidth - w, ox + (e.clientX - sx)));
      var ny = Math.max(0, Math.min(window.innerHeight - h, oy + (e.clientY - sy)));
      d.style.left = nx + 'px'; d.style.top = ny + 'px'; d.style.right = 'auto'; d.style.bottom = 'auto';
    });
    d.addEventListener('pointerup', function () { dragging = false; });
    callRenderUi();
  }
  function callRenderUi() {
    if (!CALL.pip) return;
    var camBtn = CALL.pip.querySelector('#callCamBtn');
    var micBtn = CALL.pip.querySelector('#callMicBtn');
    var swBtn = CALL.pip.querySelector('#callSwBtn');
    var msg = CALL.pip.querySelector('#callMsg');
    var ava = CALL.pip.querySelector('#callAvatar');
    var v = CALL.pip.querySelector('#callRemote');
    var self = CALL.pip.querySelector('#callSelf');
    if (camBtn) camBtn.className = CALL.cam ? 'on' : '';
    if (micBtn) micBtn.className = CALL.mic ? 'on' : '';
    if (swBtn) swBtn.style.display = CALL.cam ? '' : 'none';
    var showVideo = !!(CALL.remoteCam && CALL.remote);
    if (ava) ava.style.display = showVideo ? 'none' : '';
    if (v) v.style.display = showVideo ? '' : 'none';
    if (self) self.style.display = CALL.cam ? '' : 'none';
    if (!showVideo && ava) {
      var p = partnerProfile();
      var av = p && p.avatar;
      var emoji = (C.AVATAR_EMOJI && C.AVATAR_EMOJI[av]) || '🐱';
      CALL.pip.querySelector('#callAvaEmoji').textContent = av && av.indexOf('p:') === 0 ? '💗' : emoji;
      CALL.pip.querySelector('#callAvaName').textContent = (p && p.nickname) || 'TA';
      CALL.pip.querySelector('#callAvaState').textContent = CALL.conn === 'connected' ? (CALL.remote ? '语音通话中' : '等你打开摄像头') : '连接中…';
    }
    if (msg) msg.textContent = CALL.err || (CALL.conn === 'connected' ? '已连接' : CALL.conn === 'connecting' ? '连接中…' : CALL.conn === 'reconnecting' ? '重连中…' : CALL.conn === 'failed' ? '连接失败' : '等待对方…');
    if (CALL.pip) CALL.pip.classList.toggle('min', !!CALL.minimized);
  }

  /* ---------- 照片分片 ---------- */
  async function handleBlobChunk(topic, payload) {
    if (!S.space) return;
    var prefix = 'os/v1/s/' + S.space.spaceId + '/b/';
    var rest = topic.slice(prefix.length);
    var i = rest.lastIndexOf('/');
    if (i <= 0) return;
    var blobId = rest.slice(0, i);
    var idx = parseInt(rest.slice(i + 1), 10);
    if (!isFinite(idx)) return;
    if (blobId.indexOf('lvs_') === 0) return; // App 端「边下边播」实时流分片，网页不支持这种流
    // 自己发的分片会被 broker 回显给自己：本地待发送/本地视频直接忽略
    if (S.pendingBlobs.indexOf(blobId) >= 0 || (S.localVideo && S.localVideo.id === blobId)) return;
    var dec = await C.aesDec(spaceKey(), payload, 'blob|' + blobId + '|' + idx);
    if (!dec || dec.length < 3) return;
    var total = C.readU16(dec, 0);
    if (total <= 0 || total > 60000) return;
    var data = dec.slice(2);
    if (blobId.indexOf('vid_') === 0) { handleVideoChunk(blobId, idx, total, data); return; }
    var asm = S.assemblies[blobId];
    if (!asm || asm.total !== total) { asm = { total: total, parts: new Array(total), have: 0 }; S.assemblies[blobId] = asm; }
    if (asm.parts[idx] === undefined) { asm.parts[idx] = data; asm.have++; }
    asm.updatedAt = Date.now();
    S.blobProgress[blobId] = asm.have / total;
    if (S.view === 'main' && S.tab === 3) scheduleRender();
    if (asm.have === asm.total) {
      delete S.assemblies[blobId];
      var size = 0;
      asm.parts.forEach(function (p) { size += p.length; });
      var out = new Uint8Array(size), o = 0;
      asm.parts.forEach(function (p) { out.set(p, o); o += p.length; });
      await blobPut(blobId, out);
      blobUrl(blobId, out);
      delete S.blobProgress[blobId];
      sendAck(blobId);
      scheduleRender();
    }
  }
  async function sendAck(photoId) {
    if (!S.space || !S.mqtt || !S.mqtt.connected) return;
    try {
      var ack = { from: S.id.userId, photoId: photoId, ts: Date.now() };
      var enc = await C.aesEnc(spaceKey(), C.utf8(JSON.stringify(ack)), 'ack');
      S.mqtt.publish(C.topics.ack(S.space.spaceId), enc, false);
    } catch (e) { }
  }
  async function handleAck(payload) {
    var plain = await C.aesDec(spaceKey(), payload, 'ack');
    if (!plain) return;
    var a;
    try { a = JSON.parse(C.fromUtf8(plain)); } catch (e) { return; }
    if (!a || a.from === S.id.userId || !a.photoId) return;
    var had = S.pendingBlobs.indexOf(a.photoId) >= 0;
    if (had) { S.pendingBlobs = S.pendingBlobs.filter(function (x) { return x !== a.photoId; }); savePending(); }
    delete S.blobProgress[a.photoId];
    if (had) scheduleRender();
  }

  /* ============================================================
   *  绑定：邀请 / 申请 / 同意 / 加入
   * ============================================================ */
  function doCreate() {
    var nick = val('c-nick').trim() || '小星';
    var sig = val('c-sig').trim();
    var spaceName = val('c-space').trim() || '我们的星河小屋';
    var since = val('c-since') || '';
    S.id.nickname = nick; S.id.avatar = S.createDraft.avatar || 'bunny'; S.id.signature = sig;
    LS.set('os.id', S.id);
    var now = Date.now();
    var spaceId = C.genSpaceId(), key = C.genSpaceKey(), code = C.genInviteCode();
    var st = C.defaultState();
    st.meta = Object.assign({}, st.meta, { spaceName: spaceName, togetherSince: since, updatedAt: now });
    st.profiles[S.id.userId] = Object.assign(myProfile(), { nickname: nick, avatar: S.id.avatar, signature: sig, updatedAt: now });
    S.space = {
      spaceId: spaceId, spaceKeyB64: C.bytesToB64u(key), partnerId: '', inviteCode: code,
      inviteExpiresAt: now + 24 * 3600 * 1000, inviteActive: true, boundAt: 0, isInviter: true
    };
    S.state = st;
    saveSpace(); persistState();
    S.view = 'invite';
    render();
    connectSpace();
  }
  function inviteLink() {
    var code = S.space && S.space.inviteCode ? S.space.inviteCode : '';
    var base = location.origin + location.pathname;
    return base + '?invite=' + encodeURIComponent(code);
  }
  function copyText(text, okMsg) {
    var done = function () { toast(okMsg || '已复制'); };
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(done, function () { fallbackCopy(text, done); });
    } else fallbackCopy(text, done);
  }
  function fallbackCopy(text, done) {
    try {
      var ta = document.createElement('textarea');
      ta.value = text;
      ta.style.position = 'fixed'; ta.style.opacity = '0';
      document.body.appendChild(ta); ta.select();
      document.execCommand('copy');
      document.body.removeChild(ta);
      done();
    } catch (e) { toast('复制失败，请手动长按复制'); }
  }
  function regenInvite() {
    if (!S.space) return;
    S.space.inviteCode = C.genInviteCode();
    S.space.inviteExpiresAt = Date.now() + 24 * 3600 * 1000;
    S.space.inviteActive = true;
    S.inviteRequests = [];
    saveSpace();
    render();
    connectSpace();
    toast('已生成新邀请码');
  }
  function revokeInvite() {
    if (!S.space) return;
    S.space.inviteActive = false;
    S.space.inviteCode = '';
    S.inviteRequests = [];
    saveSpace();
    render();
    connectSpace();
    toast('已撤销邀请，别人无法再加入');
  }

  async function handleJoinRequest(payload) {
    if (!S.space) return;
    var req;
    try { req = JSON.parse(C.fromUtf8(payload)); } catch (e) { return; }
    if (!req.userId || req.userId === S.id.userId || !req.ts) return;
    if (S.space.partnerId) {
      var cached = S.approvedCache[req.userId];
      if (req.userId === S.space.partnerId && cached && Date.now() - cached.ts < 120000 && S.mqtt && S.inviteTopic) {
        S.mqtt.publish(C.inviteRespTopic(S.inviteTopic, req.userId), cached.bytes, false);
      }
      return;
    }
    if (!S.space.inviteActive) return;
    if (Date.now() > (S.space.inviteExpiresAt || 0)) return;
    if (req.ts > Date.now() + 10 * 60000) return;
    var i = -1;
    for (var k = 0; k < S.inviteRequests.length; k++) if (S.inviteRequests[k].userId === req.userId) { i = k; break; }
    if (i >= 0) S.inviteRequests[i] = req; else S.inviteRequests.push(req);
    if (S.view !== 'invite') S.view = 'invite';
    if (S.view === 'main') { S.tab = 4; }
    scheduleRender();
    if (i < 0) { toast('💌 收到 ' + (req.nickname || 'TA') + ' 的绑定申请', 3600); hearts(6); vibrate(120); }
  }

  async function approveJoin(req) {
    try {
      if (!S.mqtt || !S.mqtt.connected) { toast('还没连上网络，稍后再试'); return; }
      if (!S.inviteTopic) await C.inviteTopic(S.space.inviteCode || '').then(function (t) { S.inviteTopic = t; });
      var eph = await C.genEcKey();
      var shared = await C.ecdh(eph.priv, req.ecdhPub);
      var respNonce = C.rand(16);
      var session = await C.hkdf(shared, respNonce, 'ourspace-bind-v1', 32);
      var bind = { spaceId: S.space.spaceId, spaceKey: S.space.spaceKeyB64, inviter: myProfile(), meta: S.state.meta, ts: Date.now() };
      var cipher = await C.aesEnc(session, C.utf8(JSON.stringify(bind)), 'bind-v1');
      var resp = { v: 1, ok: true, reason: '', ecdhPub: eph.pubB64, nonce: C.bytesToB64u(respNonce), payload: C.bytesToB64u(cipher) };
      var bytes = C.utf8(JSON.stringify(resp));
      var topic = C.inviteRespTopic(S.inviteTopic, req.userId);
      S.approvedCache[req.userId] = { ts: Date.now(), bytes: bytes };
      for (var i = 0; i < 3; i++) {
        S.mqtt.publish(topic, bytes, false);
        await sleep(350);
      }
      var now = Date.now();
      S.space.partnerId = req.userId;
      S.space.boundAt = now;
      S.space.inviteActive = false;
      S.space.inviteCode = '';
      saveSpace();
      S.state = Object.assign({}, S.state, {
        profiles: Object.assign({}, S.state.profiles, {
          // 用申请里的资料；等对方上线后会推送正式资料覆盖
          [req.userId]: Object.assign({}, {
            userId: req.userId, nickname: req.nickname || 'TA', avatar: req.avatar || 'bunny',
            birthday: '', city: '', tz: '', signature: req.signature || '', status: 'online',
            statusText: '', favColor: '#7BD8FF', updatedAt: now
          })
        }),
        messages: (S.state.messages || []).concat([{ id: C.genId(), from: req.userId, ts: now, type: 'system', text: '我们绑定成功啦 💗', extra: '' }]).slice(-150)
      });
      persistState();
      S.inviteRequests = [];
      S.view = 'bound';
      render();
      hearts(12);
      connectSpace();
    } catch (e) {
      console.warn('approveJoin', e);
      toast('同意失败：' + ((e && e.message) || e));
    }
  }
  async function rejectJoin(userId) {
    try {
      if (S.mqtt && S.mqtt.connected && S.inviteTopic) {
        var resp = { v: 1, ok: false, reason: '对方拒绝了这次绑定', ecdhPub: '', nonce: '', payload: '' };
        S.mqtt.publish(C.inviteRespTopic(S.inviteTopic, userId), C.utf8(JSON.stringify(resp)), false);
      }
    } catch (e) { }
    S.inviteRequests = S.inviteRequests.filter(function (r) { return r.userId !== userId; });
    render();
    toast('已拒绝');
  }

  async function startJoin() {
    var raw = val('joinCodeInput') || S.joinCodeDraft || '';
    S.joinCodeDraft = raw;
    var code8 = C.extractCode(raw);
    if (code8.length !== 8) { toast('邀请码是 8 位字母数字，例如 ABCD-EFGH（也可以直接粘贴 TA 发来的邀请链接）', 3200); return; }
    S.joinCodeDraft = C.formatCode(code8);
    var jn = val('j-nick').trim();
    if (jn) S.id.nickname = jn;
    if (!S.id.nickname) S.id.nickname = '小星';
    LS.set('os.id', S.id);
    var ec = await C.genEcKey();
    var nonce = C.rand(16);
    var req = {
      v: 1, userId: S.id.userId, nickname: S.id.nickname || '小星', avatar: S.id.avatar || 'bunny',
      signature: S.id.signature || '', ecdhPub: ec.pubB64, nonce: C.bytesToB64u(nonce), ts: Date.now()
    };
    var inv = await C.inviteTopic(code8);
    S.join = { code: code8, inv: inv, ec: ec, nonce: nonce, req: req };
    S.view = 'join-wait';
    S.joinMsg = '';
    render();
    connectJoin();
  }
  function connectJoin() {
    var j = S.join;
    if (!j) return;
    disconnectMqtt();
    S.connecting = true;
    var respTopic = C.inviteRespTopic(j.inv, S.id.userId);
    var m = new C.Mqtt(brokerUrl(), 'os_webj_' + S.id.userId + '_' + C.bytesToHex(C.rand(3)), {
      keepAlive: 45,
      onConnected: function () {
        S.conn = true; S.connecting = false;
        publishJoinReq();
        scheduleRender();
      },
      onDisconnected: function () { S.conn = false; scheduleRender(); },
      onMessage: function (t, p) { if (t === respTopic) handleJoinResponse(p); }
    });
    m.subscribe([respTopic]);
    S.mqtt = m;
    m.start();
    if (S.joinTimer) clearInterval(S.joinTimer);
    S.joinTimer = setInterval(publishJoinReq, 5000);
  }
  function publishJoinReq() {
    var j = S.join;
    if (!j || !S.mqtt || !S.mqtt.connected) return;
    try {
      j.req.ts = Date.now();
      S.mqtt.publish(j.inv, C.utf8(JSON.stringify(j.req)), false);
    } catch (e) { }
  }
  function cancelJoin() {
    S.join = null;
    S.joinMsg = '';
    S.view = S.space ? 'main' : 'welcome';
    disconnectMqtt();
    if (S.space) connectSpace();
    render();
  }
  async function handleJoinResponse(payload) {
    var j = S.join;
    if (!j || S.space) return;
    var resp;
    try { resp = JSON.parse(C.fromUtf8(payload)); } catch (e) { return; }
    if (!resp.ok) {
      S.join = null; S.joinMsg = resp.reason || '对方暂时无法绑定';
      disconnectMqtt();
      S.view = 'join';
      render();
      toast('😢 ' + S.joinMsg, 3200);
      return;
    }
    if (!resp.ecdhPub || !resp.nonce || !resp.payload) return;
    try {
      var shared = await C.ecdh(j.ec.priv, resp.ecdhPub);
      var session = await C.hkdf(shared, C.b64uToBytes(resp.nonce), 'ourspace-bind-v1', 32);
      var plain = await C.aesDec(session, C.b64uToBytes(resp.payload), 'bind-v1');
      if (!plain || S.space) return;
      var bind = JSON.parse(C.fromUtf8(plain));
      if (!bind.spaceId || !bind.spaceKey || !bind.inviter || !bind.inviter.userId) return;
      var now = Date.now();
      var me = myProfile();
      var st = C.defaultState();
      st.meta = bind.meta || st.meta;
      st.profiles = {};
      st.profiles[S.id.userId] = me;
      st.profiles[bind.inviter.userId] = bind.inviter;
      st.messages = [{ id: C.genId(), from: S.id.userId, ts: now, type: 'system', text: '我们绑定成功啦 💗', extra: '' }];
      S.space = {
        spaceId: bind.spaceId, spaceKeyB64: bind.spaceKey, partnerId: bind.inviter.userId,
        boundAt: now, inviteActive: false, inviteCode: '', inviteExpiresAt: 0, isInviter: false
      };
      S.state = st;
      S.join = null;
      if (S.joinTimer) { clearInterval(S.joinTimer); S.joinTimer = null; }
      saveSpace(); persistState();
      S.view = 'bound';
      render();
      hearts(12);
      connectSpace();
    } catch (e) { console.warn('handleJoinResponse', e); }
  }

  async function onUnboundByPartner(remote) {
    if (!S.space) return;
    var name = nickOf(S.space.partnerId);
    // 对方已退出 → 我也退出：两人都退出，空间自动消失（清掉中转节点保留消息）
    await wipeRetained();
    await sleep(200);
    cleanupSpace();
    toast('💔 ' + name + ' 退出了，你们俩都退出了，这个空间已自动消失 💫', 4200);
  }
  async function doUnbind() {
    if (!S.space) return;
    if (!S.space.partnerId) { cleanupSpace(); toast('已退出当前空间'); return; }
    var pid = S.space.partnerId;
    var partnerLeftAlready = !!(S.state && (S.state.unbound || (S.state.leftUsers || []).indexOf(pid) >= 0));
    mutateState(function (s) {
      return Object.assign({}, s, {
        unbound: true, unboundAt: Date.now(),
        leftUsers: (s.leftUsers || []).concat([S.id.userId]).filter(function (x, i, arr) { return x && arr.indexOf(x) === i; })
      });
    }, false);
    persistState();
    await publishState();
    await sleep(700);
    if (partnerLeftAlready) {
      await wipeRetained();
      await sleep(200);
      cleanupSpace();
      toast('你们俩都退出了，这个空间已经自动消失 💫', 3600);
    } else {
      await clearMyPresence();
      await sleep(200);
      cleanupSpace();
      toast('已解除绑定');
    }
  }
  /** 清掉中转节点上的保留消息（state / 在线状态）：空间两人都退出后即彻底消失 */
  async function wipeRetained() {
    if (!S.space || !S.mqtt || !S.mqtt.connected) return;
    try {
      var sid = S.space.spaceId;
      S.mqtt.publish(C.topics.state(sid), new Uint8Array(0), true);
      var users = [S.id.userId].concat(S.space.partnerId ? [S.space.partnerId] : []);
      users.forEach(function (u) { if (u) S.mqtt.publish(C.topics.presence(sid, u), new Uint8Array(0), true); });
    } catch (e) { }
  }
  async function clearMyPresence() {
    if (!S.space || !S.mqtt || !S.mqtt.connected) return;
    try { S.mqtt.publish(C.topics.presence(S.space.spaceId, S.id.userId), new Uint8Array(0), true); } catch (e) { }
  }
  /** 退出当前空间（已绑定走解绑；只是自己的空间直接退出），可指定退出后去哪个页面 */
  async function leaveSpace(nextView, nextCode) {
    if (!S.space) return;
    if (S.space.partnerId) { await doUnbind(); return; }
    if (nextCode) S.joinCodeDraft = C.formatCode(nextCode);
    await wipeRetained();
    await sleep(200);
    cleanupSpace(nextView || 'welcome');
    toast('已退出当前空间');
  }
  function cleanupSpace(nextView) {
    var sid = S.space && S.space.spaceId;
    disconnectMqtt();
    if (sid) LS.del('os.state.' + sid);
    LS.del('os.pp');
    S.space = null; S.state = null;
    LS.del('os.space');
    S.pendingBlobs = []; savePending();
    S.tab = 0; S.chatOpen = false; S.modal = null;
    S.partnerOnline = false; S.partnerPresence = null;
    S.appliedVersion = -1; S.prevRoom = null; S.cinemaFull = false; S.keepNode = null;
    S.view = nextView || 'welcome';
    render();
  }

  /* ============================================================
   *  照片：压缩 / 上传 / 补齐
   * ============================================================ */
  var CHUNK = 96 * 1024;
  async function compressImage(file, maxDim, quality) {
    var url = URL.createObjectURL(file);
    try {
      var img = await new Promise(function (res, rej) {
        var im = new Image();
        im.onload = function () { res(im); };
        im.onerror = function () { rej(new Error('图片无法读取')); };
        im.src = url;
      });
      var scale = Math.min(1, (maxDim || 1280) / Math.max(img.width, img.height));
      var w = Math.max(1, Math.round(img.width * scale)), h = Math.max(1, Math.round(img.height * scale));
      var cv = document.createElement('canvas');
      cv.width = w; cv.height = h;
      cv.getContext('2d').drawImage(img, 0, 0, w, h);
      var blob = await new Promise(function (res) { cv.toBlob(res, 'image/jpeg', quality || 0.82); });
      var bytes = new Uint8Array(await blob.arrayBuffer());
      return { bytes: bytes, w: w, h: h };
    } finally { URL.revokeObjectURL(url); }
  }

  async function uploadBlob(id) {
    if (!S.space || !S.mqtt || !S.mqtt.connected || S.sendingBlob[id]) return;
    var bytes = await blobGet(id);
    if (!bytes || !bytes.length) return;
    S.sendingBlob[id] = true;
    try {
      var total = Math.ceil(bytes.length / CHUNK);
      if (!total || total > 60000) return;
      var key = spaceKey();
      for (var i = 0; i < total; i++) {
        if (!S.mqtt || !S.mqtt.connected) break;
        var part = bytes.subarray(i * CHUNK, Math.min(bytes.length, (i + 1) * CHUNK));
        var plain = C.concat(C.u16(total), part);
        var enc = await C.aesEnc(key, plain, 'blob|' + id + '|' + i);
        S.mqtt.publish(C.topics.blob(S.space.spaceId, id, i), enc, false);
        S.blobProgress[id] = (i + 1) / total;
        if (S.tab === 3 && S.view === 'main') scheduleRender();
        // 边播边传本地视频时，照片分片放慢（150ms/片），把带宽留给实时视频
        var liveBusy = S.localVideo && S.space && S.state && S.state.filmRoom && S.state.filmRoom.active && S.state.filmRoom.kind === 'local';
        if (i < total - 1) await sleep(liveBusy ? 150 : 8);
      }
    } finally {
      S.sendingBlob[id] = false;
      delete S.blobProgress[id];
      scheduleRender();
    }
  }

  function kickBlobs() {
    if (!S.space || !S.mqtt || !S.mqtt.connected) return;
    if (!S.pendingBlobs.length) return;
    // 正在边播边传本地视频：照片补发让路（对方明确 blobreq 的仍会立刻补），否则同一条连接被抢爆、视频必卡
    var liveBusy = S.localVideo && S.state && S.state.filmRoom && S.state.filmRoom.active && S.state.filmRoom.kind === 'local';
    if (liveBusy) return;
    var now = Date.now();
    // 以前要求「TA 在线」才补发：一旦对方在线状态没收到（或对方刚上线那一下丢了消息），照片就永远卡住
    var gap = S.partnerOnline ? 5000 : 20000;
    for (var i = 0; i < S.pendingBlobs.length; i++) {
      var id = S.pendingBlobs[i];
      if (now - (S.sentAt[id] || 0) < gap) continue;
      S.sentAt[id] = now;
      uploadBlob(id);
    }
  }

  /* ---------- 本地视频：边播边传（96KB 分片走 blob 通道，格式与 App 的 [total][data] 一致） ---------- */
  var VCHUNK = 96 * 1024;
  function handleVideoChunk(blobId, idx, total, data) {
    var asm = S.vidAsm[blobId];
    if (!asm || asm.total !== total) { asm = { total: total, parts: new Array(total), have: 0 }; S.vidAsm[blobId] = asm; }
    if (asm.parts[idx] !== undefined) return;
    asm.parts[idx] = data;
    asm.have++;
    S.blobProgress[blobId] = asm.have / total;
    var st = $('vidStatus');
    if (st) st.innerHTML = '📡 正在实时接收本地视频 ' + Math.round(asm.have / total * 100) + '%…<br>收完会自动接到同一进度播放';
    if (asm.have === asm.total) {
      delete S.vidAsm[blobId];
      var size = 0;
      asm.parts.forEach(function (p) { size += p.length; });
      var out = new Uint8Array(size), o = 0;
      asm.parts.forEach(function (p) { out.set(p, o); o += p.length; });
      var r = S.state && S.state.filmRoom;
      var mime = (r && r.videoId === blobId && r.fileSig) || 'video/mp4';
      try { S.vidUrls[blobId] = URL.createObjectURL(new Blob([out], { type: mime })); } catch (e) { }
      delete S.blobProgress[blobId];
      S.keepNode = null; S.keepNodeKey = '';
      scheduleRender();
      toast('🎬 本地视频收到啦，马上同步播放');
    }
  }
  function sendVideoChunks(id, src) {
    if (!src || !id || S.vidSent[id]) return;
    S.vidSent[id] = true;
    (async function () {
      try {
        var size = src.size || 0;
        var total = Math.ceil(size / VCHUNK);
        if (!total || total > 60000) return;
        var key = spaceKey();
        // 令牌桶限速：公共免费节点吃不下 96KB/6ms（≈16MB/s），超了只会丢包让对方卡住
        S.vidBudget = 1100000; S.vidCredit = 0; S.vidTickAt = Date.now();
        for (var i = 0; i < total; i++) {
          var guard = 0;
          while (S.space && (!S.mqtt || !S.mqtt.connected) && guard < 120) { await sleep(500); guard++; }
          if (!S.space || !S.mqtt || !S.mqtt.connected) break;
          // 等令牌（最多攒 400ms 的量，避免一阵猛发）
          while (true) {
            var nowT = Date.now();
            S.vidCredit = Math.min(S.vidBudget * 0.4, S.vidCredit + S.vidBudget * (nowT - S.vidTickAt) / 1000);
            S.vidTickAt = nowT;
            if (S.vidCredit >= VCHUNK) { S.vidCredit -= VCHUNK; break; }
            await sleep(16);
          }
          // 分块读（不再把整个 300MB 读进内存）
          var slice = src.slice(i * VCHUNK, Math.min(size, (i + 1) * VCHUNK));
          var part = new Uint8Array(await slice.arrayBuffer());
          var enc = await C.aesEnc(key, C.concat(C.u16(total), part), 'blob|' + id + '|' + i);
          S.mqtt.publish(C.topics.blob(S.space.spaceId, id, i), enc, false);
          S.blobProgress[id] = (i + 1) / total;
          if (i % 6 === 0) {
            var el = $('vidSendStatus');
            if (el) el.textContent = '📤 正在实时传给 TA：' + Math.round(S.blobProgress[id] * 100) + '%';
          }
          if (i % 8 === 7) await sleep(0);   // 让出主线程，别把 <video> 的帧率拖下去
        }
      } catch (e) { console.warn('sendVideoChunks', e); }
      finally { S.vidSent[id] = false; delete S.blobProgress[id]; }
    })();
  }
  async function handleLocalVideoFile(file) {
    if (!file || !S.space || !S.state) return;
    if (file.size > 320 * 1024 * 1024) { toast('本地视频太大啦（建议 300MB 以内）', 3600); return; }
    try {
      toast('🎞️ 正在读取本地视频…', 1500);
      var id = 'vid_' + C.genId();
      if (S.localVideo) { try { URL.revokeObjectURL(S.localVideo.url); } catch (e) { } }
      // 只保留 File 引用，边传边按块读（以前 arrayBuffer() 会把 300MB 整个读进内存 → 卡死/白屏）
      S.localVideo = { id: id, name: file.name || '本地视频', mime: file.type || 'video/mp4', size: file.size, file: file, url: URL.createObjectURL(file) };
      var title = String(file.name || '本地视频').replace(/\.[a-z0-9]{2,5}$/i, '') || '本地视频';
      var old = baseRoom();
      var next = Object.assign({}, C.defaultRoom(), {
        active: true, title: title, url: '', kind: 'local', fileSig: S.localVideo.mime, videoId: id,
        videoSize: S.localVideo.size, videoOwner: S.id.userId, playing: false, posMs: 0, anchorTs: Date.now(), speed: 1,
        version: (old.version || 0) + 1, actor: S.id.userId, updatedAt: Date.now()
      });
      S.state.filmRoom = next;
      S.appliedVersion = next.version;
      S.prevRoom = Object.assign({}, next);
      S.tab = 2; S.movieBanner = ''; S.filmErr = ''; S.durSec = 0; S.recordedFilmKey = '';
      S.keepNode = null; S.keepNodeKey = '';
      persistState(); schedulePublish(60);
      render();
      sendRoom('movie_invite', title);
      sendVideoChunks(id, file);
      toast('🎬 本地视频开始播放啦，正在边播边加密传给 TA');
    } catch (e) { toast('读取视频失败：' + ((e && e.message) || e)); }
  }
  function ensureLocalVideo() {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active || r.kind !== 'local' || !r.videoId) return;
    if (r.videoOwner === S.id.userId) return;
    if (S.vidUrls[r.videoId] || S.vidAsm[r.videoId]) return;
    var now = Date.now();
    if (S.vidRequested[r.videoId] && now - S.vidRequested[r.videoId] < 15000) return;
    S.vidRequested[r.videoId] = now;
    sendRoom('vidreq', '', r.videoId);
  }

  var blobReqAt = {};
  function requestMissingBlobs() {
    if (!S.space || !S.state || !S.mqtt || !S.mqtt.connected) return;
    var now = Date.now();
    var ask = function (id) {
      if (!id || S.urlCache[id] || S.sendingBlob[id]) return;
      if (S.pendingBlobs.indexOf(id) >= 0) return;
      var asm = S.assemblies[id];
      if (asm && now - (asm.updatedAt || 0) < 12000) return; // 正在收而且还在动，先别重复要
      if (now - (blobReqAt[id] || 0) < 3500) return;
      if (asm) delete S.assemblies[id]; // 收了一半卡住：丢掉残片重新要一次
      blobReqAt[id] = now;
      sendRoom('blobreq', '', id);
    };
    var profs = S.state.profiles || {};
    Object.keys(profs).forEach(function (u) {
      var av = profs[u] && profs[u].avatar;
      if (av && av.indexOf('p:') === 0) ask(av.slice(2));
    });
    (S.state.photos || []).forEach(function (p) { ask(p.id); });
    // 观影纪念卡那一帧：记录里带了 frame 而本地还没有 → 去要一次
    (S.state.filmHistory || []).filter(function (f) { return f && f.frame; }).slice(-3).forEach(function (f) { ask(f.frame); });
  }

  function ensureBlobUrls() {
    if (!S.state) return;
    var ids = {};
    var profs = S.state.profiles || {};
    Object.keys(profs).forEach(function (u) {
      var av = profs[u] && profs[u].avatar;
      if (av && av.indexOf('p:') === 0) ids[av.slice(2)] = 1;
    });
    (S.state.photos || []).forEach(function (p) { if (p && p.id) ids[p.id] = 1; });
    if (S.state.meta && S.state.meta.coverPhotoId) ids[S.state.meta.coverPhotoId] = 1;
    var list = Object.keys(ids).filter(function (id) { return !S.urlCache[id]; });
    if (!list.length) return;
    (async function () {
      var loaded = 0;
      for (var i = 0; i < list.length; i++) {
        var b = await blobGet(list[i]);
        if (b) { blobUrl(list[i], b); loaded++; }
      }
      if (loaded) scheduleRender();
    })();
  }

  async function handlePhotoFiles(files) {
    if (!files || !files.length || S.photoBusy || !S.space) return;
    S.photoBusy = true;
    try {
      var now = Date.now();
      for (var i = 0; i < files.length; i++) {
        var f = files[i];
        if (!/^image\//i.test(f.type || '')) continue;
        try {
          toast('📸 正在处理照片 ' + (i + 1) + '/' + files.length, 1400);
          var out = await compressImage(f, 1280, 0.82);
          var id = C.genId();
          await blobPut(id, out.bytes);
          blobUrl(id, out.bytes);
          S.pendingBlobs.push(id);
          savePending();
          S.sentAt[id] = Date.now();
          mutateState(function (s) {
            return Object.assign({}, s, {
              photos: (s.photos || []).concat([{
                id: id, from: S.id.userId, ts: now + i, title: '', desc: '', takenDate: C.todayStr(),
                place: S.city || '', category: '日常', x: 0, y: 0, rot: 0, scale: 1, z: 0,
                w: out.w, h: out.h, hash: C.bytesToHex(C.rand(6)), updatedAt: now + i, deleted: false
              }]).slice(-90)
            });
          }, true);
          uploadBlob(id);
        } catch (e) { console.warn('photo', e); toast('有一张照片处理失败：' + ((e && e.message) || e)); }
      }
      toast('💗 照片已加入照片墙，正在加密传给 TA');
    } finally { S.photoBusy = false; render(); }
  }
  async function handleAvatarFile(file) {
    if (!file || !S.space) return;
    try {
      toast('正在设置头像…', 1200);
      var out = await compressImage(file, 512, 0.86);
      // 头像 blobId 带版本号：对方本地已有旧头像也会看到新 blobId → 立刻来拉新头像
      var id = 'av_' + S.id.userId + '_' + C.genId();
      await blobPut(id, out.bytes);
      blobUrl(id, out.bytes);
      // 清掉自己以前的旧头像，避免占空间
      var prefix = 'av_' + S.id.userId;
      var oldKeys = Object.keys(S.urlCache).filter(function (k) { return k.indexOf(prefix) === 0 && k !== id; });
      for (var i = 0; i < oldKeys.length; i++) {
        try { URL.revokeObjectURL(S.urlCache[oldKeys[i]]); } catch (e) { }
        delete S.urlCache[oldKeys[i]];
        blobDel(oldKeys[i]);
      }
      S.pendingBlobs = S.pendingBlobs.filter(function (x) { return x.indexOf(prefix) !== 0; });
      if (S.pendingBlobs.indexOf(id) < 0) S.pendingBlobs.push(id);
      savePending();
      S.sentAt[id] = Date.now();
      var me = myProfile();
      me.avatar = 'p:' + id; me.updatedAt = Date.now();
      S.id.avatar = 'p:' + id;
      LS.set('os.id', S.id);
      mutateState(function (s) {
        return Object.assign({}, s, { profiles: Object.assign({}, s.profiles, { [S.id.userId]: me }) });
      }, true);
      schedulePublish(60);
      uploadBlob(id);
      publishPresence(true);
    } catch (e) { toast('头像设置失败：' + ((e && e.message) || e)); }
  }
  function deletePhoto(id) {
    var now = Date.now();
    mutateState(function (s) {
      return Object.assign({}, s, {
        photos: (s.photos || []).filter(function (p) { return p.id !== id; }),
        tombstones: (s.tombstones || []).concat([{ key: 'photo:' + id, updatedAt: now }]).slice(-400)
      });
    }, true);
    S.modal = null;
    S.pendingBlobs = S.pendingBlobs.filter(function (x) { return x !== id; });
    savePending();
    blobDel(id);
    var u = S.urlCache[id];
    if (u) { try { URL.revokeObjectURL(u); } catch (e) { } delete S.urlCache[id]; }
    schedulePublish(80);
    toast('已删除照片');
  }
  function setPhotoTitle(id, title) {
    mutateState(function (s) {
      return Object.assign({}, s, {
        photos: (s.photos || []).map(function (p) {
          return p.id === id ? Object.assign({}, p, { title: title, updatedAt: Date.now() }) : p;
        })
      });
    }, false);
    S.modal = null;
    schedulePublish(60);
    render();
    toast('已保存');
  }
  function setCoverPhoto(id) {
    mutateState(function (s) {
      return Object.assign({}, s, { meta: Object.assign({}, s.meta, { coverPhotoId: id, updatedAt: Date.now() }) });
    }, false);
    S.modal = null;
    schedulePublish(60);
    render();
    toast('已设为封面');
  }

  /* ============================================================
   *  定位 / 反查地名 / 天气
   * ============================================================ */
  function geoErr(e) {
    var m = { 1: '定位权限被拒绝，请在浏览器/系统设置里允许定位', 2: '暂时获取不到位置，请检查网络或定位服务', 3: '定位超时，请重试一次' };
    return m[e && e.code] || '定位失败';
  }
  function getMyPos() {
    return new Promise(function (res, rej) {
      if (!navigator.geolocation) { rej(new Error('这个浏览器不支持定位')); return; }
      navigator.geolocation.getCurrentPosition(
        function (p) { res({ lat: p.coords.latitude, lon: p.coords.longitude, acc: p.coords.accuracy || 0 }); },
        function (e) { rej(new Error(geoErr(e))); },
        { enableHighAccuracy: true, timeout: 15000, maximumAge: 60000 }
      );
    });
  }
  async function reverseGeo(lat, lon) {
    try {
      var r = await fetch('https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=' + lat + '&longitude=' + lon + '&localityLanguage=zh');
      var j = await r.json();
      return j.city || j.locality || j.principalSubdivision || j.countryName || '';
    } catch (e) { return ''; }
  }
  function weatherInfo(code) {
    var map = {
      0: ['☀️', '晴'], 1: ['🌤️', '晴间多云'], 2: ['⛅', '多云'], 3: ['☁️', '阴'],
      45: ['🌫️', '雾'], 48: ['🌫️', '雾'], 51: ['🌦️', '毛毛雨'], 53: ['🌦️', '小雨'], 55: ['🌧️', '小雨'],
      61: ['🌧️', '雨'], 63: ['🌧️', '中雨'], 65: ['🌧️', '大雨'], 66: ['🌧️', '冻雨'], 67: ['🌧️', '冻雨'],
      71: ['🌨️', '雪'], 73: ['❄️', '雪'], 75: ['❄️', '大雪'], 77: ['🌨️', '雪粒'],
      80: ['🌦️', '阵雨'], 81: ['🌧️', '阵雨'], 82: ['⛈️', '暴雨'], 85: ['🌨️', '阵雪'], 86: ['❄️', '阵雪'],
      95: ['⛈️', '雷阵雨'], 96: ['⛈️', '雷阵雨伴冰雹'], 99: ['⛈️', '强雷暴']
    };
    return map[code] || ['🌤️', ''];
  }
  function weatherKey(lat, lon) { return lat.toFixed(1) + ',' + lon.toFixed(1); }
  async function fetchWeather(lat, lon) {
    var key = weatherKey(lat, lon);
    if (S.weather[key] && Date.now() - (S.weather[key].ts || 0) < 30 * 60000) return;
    try {
      var r = await fetch('https://api.open-meteo.com/v1/forecast?latitude=' + lat + '&longitude=' + lon + '&current=temperature_2m,weather_code&timezone=auto');
      var j = await r.json();
      if (j && j.current && typeof j.current.temperature_2m === 'number') {
        S.weather[key] = { t: Math.round(j.current.temperature_2m), code: j.current.weather_code, ts: Date.now() };
        LS.set('os.weather', S.weather);
        scheduleRender();
      }
    } catch (e) { }
  }
  async function shareLocation() {
    if (S.locBusy || !S.space) return;
    S.locBusy = true;
    toast('📍 正在定位…', 1800);
    try {
      var p = await getMyPos();
      S.lastPos = p;
      var city = await reverseGeo(p.lat, p.lon);
      if (city) { S.city = city; localStorage.setItem('os.city', city); }
      var now = Date.now();
      var loc = {
        userId: S.id.userId, mode: 'exact', until: now + 24 * 3600 * 1000,
        point: { lat: p.lat, lon: p.lon, acc: p.acc, ts: now, city: city || S.city, tz: C.tzId() }, updatedAt: now
      };
      mutateState(function (s) {
        return Object.assign({}, s, { locations: Object.assign({}, s.locations, { [S.id.userId]: loc }) });
      }, true);
      var me = myProfile();
      me.city = city || S.city; me.updatedAt = Date.now();
      mutateState(function (s) {
        return Object.assign({}, s, { profiles: Object.assign({}, s.profiles, { [S.id.userId]: me }) });
      }, false);
      publishPresence(true);
      fetchWeather(p.lat, p.lon);
      toast('📍 位置已共享给 TA');
    } catch (e) { toast('📍 ' + ((e && e.message) || e), 3200); }
    finally { S.locBusy = false; render(); }
  }
  function stopLocation() {
    if (!S.space) return;
    mutateState(function (s) {
      return Object.assign({}, s, {
        locations: Object.assign({}, s.locations, {
          [S.id.userId]: { userId: S.id.userId, mode: 'off', until: 0, point: null, updatedAt: Date.now() }
        })
      });
    }, true);
    toast('已停止共享位置');
  }
  function activeLocation(uid) {
    var l = S.state && S.state.locations ? S.state.locations[uid] : null;
    if (!l || l.mode === 'off' || !l.point) return null;
    if (l.until && Date.now() > l.until) return null;
    return l;
  }
  function addPlaceKind() {
    if (!S.space) return;
    S.placeDraft = { lat: 0, lon: 0, city: S.city || '' };
    var fill = function (lat, lon) { S.placeDraft = { lat: lat, lon: lon, city: S.city || '' }; S.modal = { type: 'place' }; render(); };
    if (S.lastPos) { fill(S.lastPos.lat, S.lastPos.lon); return; }
    toast('📍 先获取一下当前位置…', 1500);
    getMyPos().then(function (p) {
      S.lastPos = p;
      fill(p.lat, p.lon);
    }, function (e) { toast('拿不到位置，先用文字记一下吧（' + ((e && e.message) || e) + '）'); S.placeDraft = { lat: 0, lon: 0, city: '' }; S.modal = { type: 'place' }; render(); });
  }
  function savePlace() {
    var name = val('pl-name').trim() || '一个特别的地方';
    var note = val('pl-note').trim();
    var date = val('pl-date') || C.todayStr();
    var cat = val('pl-cat') || '其他';
    var d = S.placeDraft || { lat: 0, lon: 0 };
    var now = Date.now();
    mutateState(function (s) {
      return Object.assign({}, s, {
        places: (s.places || []).concat([{
          id: C.genId(), name: name, lat: d.lat || 0, lon: d.lon || 0, note: note, date: date,
          category: cat, photoId: '', from: S.id.userId, ts: now, updatedAt: now, deleted: false
        }])
      });
    }, true);
    S.modal = null;
    render();
    toast('📍 地点已收藏');
  }
  function delPlace(id) {
    var now = Date.now();
    mutateState(function (s) {
      return Object.assign({}, s, {
        places: (s.places || []).filter(function (p) { return p.id !== id; }),
        tombstones: (s.tombstones || []).concat([{ key: 'place:' + id, updatedAt: now }]).slice(-400)
      });
    }, true);
    schedulePublish(60);
    toast('已删除地点');
  }

  /* ============================================================
   *  资料 / 空间设置 / 纪念日
   * ============================================================ */
  function saveProfile() {
    var nick = val('p-nick').trim() || '小星';
    var sig = val('p-sig').trim();
    var av = S.profileAvatarPick || S.id.avatar || 'bunny';
    if (av.indexOf('p:') !== 0) S.id.avatar = av;
    S.id.nickname = nick; S.id.signature = sig;
    LS.set('os.id', S.id);
    var me = myProfile();
    me.nickname = nick; me.signature = sig; me.avatar = av; me.birthday = val('p-bday') || ''; me.city = val('p-city').trim() || me.city;
    me.updatedAt = Date.now();
    S.profileAvatarPick = null;
    mutateState(function (s) {
      return Object.assign({}, s, { profiles: Object.assign({}, s.profiles, { [S.id.userId]: me }) });
    }, false);
    S.modal = null;
    schedulePublish(60);
    publishPresence(true);
    render();
    toast('资料已保存');
  }
  function saveMeta() {
    var spaceName = val('m-name').trim() || '我们的星河小屋';
    var since = val('m-since') || '';
    var met = val('m-met') || '';
    var next = val('m-next') || '';
    mutateState(function (s) {
      return Object.assign({}, s, {
        meta: Object.assign({}, s.meta, {
          spaceName: spaceName, togetherSince: since, metSince: met, nextMeet: next, updatedAt: Date.now()
        })
      });
    }, false);
    S.modal = null;
    schedulePublish(60);
    render();
    toast('已保存');
  }
  function saveAnniv() {
    var title = val('an-title').trim() || '纪念日';
    var date = val('an-date') || '';
    if (!date) { toast('选一个日期吧'); return; }
    var yearly = val('an-yearly') !== '0';
    var now = Date.now();
    mutateState(function (s) {
      return Object.assign({}, s, {
        anniversaries: (s.anniversaries || []).concat([{
          id: C.genId(), title: title, date: date, yearly: yearly, from: S.id.userId, ts: now, updatedAt: now, deleted: false
        }])
      });
    }, false);
    S.modal = null;
    schedulePublish(60);
    render();
    toast('🎂 已添加纪念日');
  }
  function delAnniv(id) {
    var now = Date.now();
    mutateState(function (s) {
      return Object.assign({}, s, {
        anniversaries: (s.anniversaries || []).filter(function (a) { return a.id !== id; }),
        tombstones: (s.tombstones || []).concat([{ key: 'anniv:' + id, updatedAt: now }]).slice(-400)
      });
    }, true);
    schedulePublish(60);
    toast('已删除');
  }

  /* ============================================================
   *  状态 / 聊天 / 想你 / 签到
   * ============================================================ */
  function setStatus(key, text) {
    var me = myProfile();
    me.status = key; me.statusText = text || ''; me.updatedAt = Date.now();
    mutateState(function (s) {
      return Object.assign({}, s, { profiles: Object.assign({}, s.profiles, { [S.id.userId]: me }) });
    }, false);
    S.modal = null;
    schedulePublish(60);
    publishPresence(true);
    render();
    toast('状态已更新');
  }
  function doPoke() {
    sendRoom('poke');
    hearts(8);
    toast('💗 已经告诉 TA 你想 TA 啦');
    mutateState(function (s) {
      return Object.assign({}, s, {
        messages: (s.messages || []).concat([{ id: C.genId(), from: S.id.userId, ts: Date.now(), type: 'poke', text: '想你一下 💗', extra: '' }]).slice(-150)
      });
    }, true);
  }
  function doCheckin() {
    var today = C.todayStr(), me = S.id.userId;
    var done = (S.state.checkins || []).some(function (c) { return c.userId === me && c.date === today; });
    if (done) { toast('今天已经签到过啦 💗'); return; }
    var now = Date.now();
    mutateState(function (s) {
      return Object.assign({}, s, {
        checkins: (s.checkins || []).concat([{ id: C.genId(), userId: me, date: today, ts: now }]).slice(-200)
      });
    }, true);
    sendRoom('poke');
    toast('✅ 签到成功，今天也想你 365 次');
  }
  function sendChat() {
    var text = (val('chatInput') || S.chatDraft || '').trim();
    if (!text) return;
    S.chatDraft = '';
    var now = Date.now();
    mutateState(function (s) {
      return Object.assign({}, s, {
        messages: (s.messages || []).concat([{ id: C.genId(), from: S.id.userId, ts: now, type: 'text', text: text, extra: '' }]).slice(-150)
      });
    }, true);
    setTimeout(function () { scrollChat(); }, 30);
  }
  function scrollChat() {
    var el = $('chatScroll');
    if (el) el.scrollTop = el.scrollHeight;
    var d = $('danChat');
    if (d) d.scrollTop = d.scrollHeight;
  }
  function sendDanmaku() {
    var text = (val('filmChatInput') || val('filmChatInputFs') || S.filmDraft || '').trim();
    if (!text) return;
    S.filmDraft = '';
    sendDanmakuText(text);
    var inp = $('filmChatInput') || $('filmChatInputFs');
    if (inp) inp.value = '';
    var chat = $('danChat');
    if (chat) chat.scrollTop = chat.scrollHeight;
  }
  /** 发一条弹幕：飘屏 + 写进观影聊天记录（type=film，跟 App 的「边看边聊」同一份，会同步、会留存） */
  function sendDanmakuText(text) {
    text = String(text || '').trim();
    if (!text) return;
    sendRoom('danmaku', text);
    S.danmaku.push({ from: S.id.userId, name: nickOf(S.id.userId), text: text, ts: Date.now() });
    S.danmaku = S.danmaku.slice(-40);
    mutateState(function (s) {
      return Object.assign({}, s, {
        messages: (s.messages || []).concat([{ id: C.genId(), from: S.id.userId, ts: Date.now(), type: 'film', text: text, extra: '' }]).slice(-150)
      });
    }, false);
    renderDanmaku();
  }
  function exportData() {
    try {
      var blob = new Blob([JSON.stringify(S.state, null, 2)], { type: 'application/json' });
      var a = document.createElement('a');
      a.href = URL.createObjectURL(blob);
      a.download = 'ourspace-backup-' + C.todayStr() + '.json';
      document.body.appendChild(a); a.click();
      setTimeout(function () { URL.revokeObjectURL(a.href); if (a.parentNode) a.parentNode.removeChild(a); }, 800);
      toast('已导出加密空间的数据（JSON）');
    } catch (e) { toast('导出失败'); }
  }

  /* ============================================================
   *  影院：状态同步
   * ============================================================ */
  function videoKeyOf(r) { return (r.kind || 'url') + '|' + (r.url || '') + '|' + (r.videoId || ''); }
  function filmPosMs(r, now) {
    if (!r.playing) return r.posMs || 0;
    var nowA = r.actor === S.id.userId ? now : now + S.clockOffset;
    return (r.posMs || 0) + Math.max(0, nowA - (r.anchorTs || now)) * (r.speed || 1);
  }
  function baseRoom() {
    return Object.assign({}, C.defaultRoom(), S.state.filmRoom || {});
  }
  function filmOp(fn, silent) {
    var old = baseRoom();
    var next = Object.assign({}, old, fn(old), {
      version: (old.version || 0) + 1, updatedAt: Date.now(), actor: S.id.userId
    });
    S.state.filmRoom = next;
    persistState();
    schedulePublish(60);
    S.appliedVersion = next.version;
    S.prevRoom = Object.assign({}, next);
    applyFilmState(true);
    if (!silent) render();
  }
  function parseBili(text) {
    var s = text || '';
    var m = /(BV[0-9A-Za-z]{10})/.exec(s);
    if (m) return m[1];
    var av = /bilibili\.com\/video\/av(\d+)/i.exec(s);
    if (av) return 'av' + av[1];
    return '';
  }
  function guessTitle(url) {
    try {
      var path = url.split('?')[0].split('#')[0];
      var last = path.substring(path.lastIndexOf('/') + 1);
      last = decodeURIComponent(last);
      return last.replace(/\.[a-z0-9]{2,5}$/i, '') || '一起看';
    } catch (e) { return '一起看'; }
  }
  function addFilmRecord(r) {
    if (!r || !r.title) return;
    var key = djb2(r.title + '|' + C.todayStr());
    var id = 'fh_' + key;
    var now = Date.now();
    var sec = Math.round((r.watchedSec || r.posMs || 0) / 1000);
    var both = !!r.watchedBoth;
    mutateState(function (s) {
      var list = s.filmHistory || [];
      var cur = list.filter(function (x) { return x.id === id; })[0];
      if (cur) {
        if (both && !cur.watchedBoth) {
          return Object.assign({}, s, {
            filmHistory: list.map(function (x) {
              return x.id === id ? Object.assign({}, x, { watchedBoth: true, watchedSec: Math.max(x.watchedSec || 0, sec), updatedAt: now }) : x;
            })
          });
        }
        return s;
      }
      return Object.assign({}, s, {
        filmHistory: list.concat([{
          id: id, title: r.title, url: r.url || '', date: C.todayStr(),
          durationSec: sec, watchedBoth: both, watchedSec: sec, scores: {}, notes: {},
          from: S.id.userId, ts: now, updatedAt: now, deleted: false
        }]).slice(-90)
      });
    }, false);
  }
  function djb2(s) {
    var h = 5381;
    for (var i = 0; i < s.length; i++) h = ((h << 5) + h + s.charCodeAt(i)) >>> 0;
    return h.toString(16);
  }
  function filmRecordIdOf(r) { return 'fh_' + djb2((r && r.title || '') + '|' + C.todayStr()); }

  /* ---------- 观影纪念卡：播放时抓一帧画面留着，随时能预览 / 下载 ---------- */
  function captureFilmFrame(r, v) {
    if (!r || !r.active || !v) return;
    if (v.readyState < 2 || !v.videoWidth) return;
    var now = Date.now();
    if (now - (S.filmCapAt || 0) < 4000) return;
    S.filmCapAt = now;
    var id = filmRecordIdOf(r);
    var mid = (isFinite(v.duration) && v.duration > 0) ? v.duration / 2 : v.currentTime;
    var gap = Math.abs(v.currentTime - mid);
    if (gap > (S.filmBestGap == null ? 1e9 : S.filmBestGap)) return;
    S.filmBestGap = gap;
    try {
      var cw = 900;
      var ch = Math.round(cw * v.videoHeight / v.videoWidth);
      if (!isFinite(ch) || ch <= 0) return;
      var cv = document.createElement('canvas');
      cv.width = cw; cv.height = ch;
      cv.getContext('2d').drawImage(v, 0, 0, cw, ch);
      var url = cv.toDataURL('image/jpeg', 0.82);
      if (url && S.filmFrames[id] !== url) {
        S.filmFrames[id] = url;
        blobPut('filmframe_' + id, url).catch(function () { });
        shareFilmFrame(id, cv);
      }
    } catch (e) { /* 跨域视频不能截图：忽略，纪念卡会显示占位 */ }
  }
  /** 把这一帧也放进 blob 通道（id=frm_<记录id>）并写进记录的 frame 字段：对方手机上用同一张画面生成纪念卡 */
  function shareFilmFrame(recId, cv) {
    var bid = 'frm_' + recId;
    try {
      cv.toBlob(function (blob) {
        if (!blob || !blob.arrayBuffer) return;
        blob.arrayBuffer().then(function (buf) {
          var bytes = new Uint8Array(buf);
          blobPut(bid, bytes).catch(function () { });
          mutateState(function (s) {
            var list = s.filmHistory || [];
            if (!list.some(function (x) { return x.id === recId && (x.frame || '') !== bid; })) return s;
            return Object.assign({}, s, {
              filmHistory: list.map(function (x) {
                return x.id === recId ? Object.assign({}, x, { frame: bid, updatedAt: Date.now() }) : x;
              })
            });
          }, false);
          if (S.pendingBlobs.indexOf(bid) < 0) { S.pendingBlobs.push(bid); savePending(); }
        }).catch(function () { });
      }, 'image/jpeg', 0.82);
    } catch (e) { }
  }
  async function filmFrameOf(recId) {
    if (S.filmFrames[recId]) return S.filmFrames[recId];
    var v = await blobGet('filmframe_' + recId);
    if (typeof v === 'string' && v.indexOf('data:') === 0) { S.filmFrames[recId] = v; return v; }
    // 这一帧是对方手机上抓的：走 blob 通道同步过来了就用它，两边纪念卡才是同一张
    var bid = 'frm_' + recId;
    var b = S.urlCache[bid] || await blobGet(bid);
    if (b && typeof b !== 'string') {
      var u = blobUrl(bid, b);
      if (u) return u;
    }
    return '';
  }
  /** 老记录没有截图：按链接偷偷抓一帧（服务器不允许跨域就算了，退回占位） */
  function grabRemoteFrame(url) {
    return new Promise(function (res) {
      if (!url || !/^https?:\/\//i.test(url)) { res(''); return; }
      try {
        var v = document.createElement('video');
        v.crossOrigin = 'anonymous';
        v.muted = true; v.preload = 'auto';
        var done = false;
        var finish = function (out) { if (done) return; done = true; try { v.pause(); v.src = ''; } catch (e) { } res(out); };
        setTimeout(function () { finish(''); }, 6000);
        v.onloadeddata = function () { try { v.currentTime = Math.min(3, (v.duration || 6) / 2); } catch (e) { } };
        v.onseeked = function () {
          try {
            var cw = 900, ch = Math.round(cw * v.videoHeight / v.videoWidth);
            var cv = document.createElement('canvas'); cv.width = cw; cv.height = ch;
            cv.getContext('2d').drawImage(v, 0, 0, cw, ch);
            finish(cv.toDataURL('image/jpeg', 0.82));
          } catch (e) { finish(''); }
        };
        v.onerror = function () { finish(''); };
        v.src = url;
      } catch (e) { res(''); }
    });
  }
  /** 画观影纪念卡（奶油白 × 雾蓝星空票根风，和 App 端一致） */
  function renderFilmCard(rec, frameUrl, cb) {
    var W = 1024, H = 1536;
    var cv = document.createElement('canvas');
    cv.width = W; cv.height = H;
    var x = cv.getContext('2d');
    var serif = 'Georgia, "Times New Roman", serif';
    var italic = 'italic ' + serif;
    function sparkle(cx, cy, r, color, a) {
      x.save();
      x.globalAlpha = (a == null ? 1 : a) * 0.32;
      x.fillStyle = color || '#fff';
      x.beginPath(); x.arc(cx, cy, r * 1.5, 0, Math.PI * 2); x.fill();
      x.restore();
      x.save();
      x.globalAlpha = (a == null ? 1 : a);
      x.fillStyle = color || '#fff';
      x.beginPath();
      var inner = r * 0.17;
      x.moveTo(cx, cy - r);
      x.quadraticCurveTo(cx + inner, cy - inner, cx + r, cy);
      x.quadraticCurveTo(cx + inner, cy + inner, cx, cy + r);
      x.quadraticCurveTo(cx - inner, cy + inner, cx - r, cy);
      x.quadraticCurveTo(cx - inner, cy - inner, cx, cy - r);
      x.closePath(); x.fill();
      x.restore();
    }
    function txt(s, px, py, size, font, color, align, spacing) {
      x.save();
      x.font = size + 'px ' + font;
      x.fillStyle = color || '#fff';
      x.textAlign = align || 'left';
      x.textBaseline = 'alphabetic';
      if (spacing) { try { x.letterSpacing = (spacing / size) + 'em'; } catch (e) { } }
      x.shadowColor = 'rgba(0,0,0,0.18)';
      x.shadowBlur = size * 0.14;
      x.shadowOffsetY = 2;
      x.fillText(s, px, py);
      x.restore();
    }
    function roundRect(px, py, w, h, r) {
      x.beginPath();
      x.moveTo(px + r, py);
      x.arcTo(px + w, py, px + w, py + h, r);
      x.arcTo(px + w, py + h, px, py + h, r);
      x.arcTo(px, py + h, px, py, r);
      x.arcTo(px, py, px + w, py, r);
      x.closePath();
    }
    function draw() {
      // 背景
      var g = x.createLinearGradient(0, 0, W, H);
      g.addColorStop(0, '#F4EFE6');
      g.addColorStop(0.24, '#C4D0E8');
      g.addColorStop(0.52, '#7285BC');
      g.addColorStop(0.78, '#5B6DAA');
      g.addColorStop(1, '#CFD8EC');
      x.fillStyle = g; x.fillRect(0, 0, W, H);
      // 柔光
      x.fillStyle = 'rgba(255,255,255,0.33)'; x.beginPath(); x.arc(80, 50, 230, 0, 6.3); x.fill();
      x.fillStyle = 'rgba(255,255,255,0.27)'; x.beginPath(); x.arc(930, 130, 280, 0, 6.3); x.fill();
      x.fillStyle = 'rgba(255,255,255,0.19)'; x.beginPath(); x.arc(880, 1400, 230, 0, 6.3); x.fill();
      x.fillStyle = 'rgba(255,255,255,0.15)'; x.beginPath(); x.arc(130, 1270, 190, 0, 6.3); x.fill();
      // 轨道弧线
      x.save(); x.strokeStyle = 'rgba(255,255,255,0.34)'; x.lineWidth = 3;
      x.beginPath(); x.ellipse(900, 110, 340, 260, 0, Math.PI * 0.55, Math.PI * 1.6); x.stroke();
      x.beginPath(); x.ellipse(150, 1360, 350, 300, 0, Math.PI * 1.4, Math.PI * 2.3); x.stroke();
      x.beginPath(); x.ellipse(70, 640, 150, 150, 0, Math.PI * 0.4, Math.PI * 1.8); x.stroke();
      x.restore();
      // 卡片：深蓝玻璃
      var cg = x.createLinearGradient(0, 96, 0, 1456);
      cg.addColorStop(0, 'rgba(78,97,160,0.95)');
      cg.addColorStop(0.62, 'rgba(68,87,148,0.90)');
      cg.addColorStop(1, 'rgba(90,108,166,0.85)');
      x.save(); x.fillStyle = cg; roundRect(56, 96, 912, 1360, 64); x.fill();
      x.strokeStyle = 'rgba(255,255,255,0.53)'; x.lineWidth = 3.5; roundRect(56, 96, 912, 1360, 64); x.stroke();
      // 票根缺口
      x.beginPath(); x.arc(56, 1190, 40, -Math.PI / 2, Math.PI / 2); x.stroke();
      x.restore();
      // 抬头
      sparkle(146, 180, 30);
      txt('S H A R E D', 214, 170, 40, serif);
      txt('M O M E N T', 214, 222, 40, serif);
      x.save(); x.strokeStyle = 'rgba(255,255,255,0.53)'; x.lineWidth = 2.5;
      x.beginPath(); x.moveTo(486, 196); x.lineTo(660, 196); x.stroke(); x.restore();
      sparkle(692, 196, 13, '#fff', 0.8);
      txt('Any video,', 766, 176, 40, italic);
      txt('with you.', 792, 232, 40, italic);
      sparkle(912, 276, 17, '#fff', 0.9);
      sparkle(904, 348, 42);
      sparkle(878, 1040, 16, '#fff', 0.9);
      sparkle(150, 1352, 14, '#fff', 0.9);
      sparkle(100, 1500, 22, '#fff', 0.85);
      sparkle(922, 520, 15, '#fff', 0.85);
      // 剧照
      var sx0 = 96, sy0 = 372, sw = 832, sh = 520;
      x.save(); roundRect(sx0, sy0, sw, sh, 56); x.clip();
      x.fillStyle = 'rgba(16,32,72,0.55)'; x.fillRect(sx0, sy0, sw, sh);
      if (frameImg && frameImg.width) {
        var sc = Math.max(sw / frameImg.width, sh / frameImg.height);
        var dw = frameImg.width * sc, dh = frameImg.height * sc;
        x.drawImage(frameImg, sx0 + (sw - dw) / 2, sy0 + (sh - dh) / 2, dw, dh);
      } else {
        x.textAlign = 'center'; x.textBaseline = 'middle';
        x.font = '110px serif'; x.fillStyle = 'rgba(255,255,255,0.65)';
        x.fillText('🎬', sx0 + sw / 2, sy0 + sh / 2);
      }
      x.restore();
      x.save(); x.strokeStyle = 'rgba(255,255,255,0.8)'; x.lineWidth = 4; roundRect(sx0, sy0, sw, sh, 56); x.stroke();
      // 取景角标
      x.lineWidth = 4.5;
      x.beginPath(); x.moveTo(128, 404); x.lineTo(182, 404); x.moveTo(128, 404); x.lineTo(128, 458);
      x.moveTo(128, 860); x.lineTo(182, 860); x.moveTo(128, 860); x.lineTo(128, 806); x.stroke();
      // 播放键
      x.fillStyle = 'rgba(255,255,255,0.24)'; x.beginPath(); x.arc(512, 632, 58, 0, 6.3); x.fill();
      x.strokeStyle = 'rgba(255,255,255,0.8)'; x.lineWidth = 3; x.beginPath(); x.arc(512, 632, 58, 0, 6.3); x.stroke();
      x.fillStyle = 'rgba(255,255,255,0.9)'; x.beginPath();
      x.moveTo(498, 610); x.lineTo(538, 632); x.lineTo(498, 654); x.closePath(); x.fill();
      x.restore();
      // 波形 + 片名
      var bars = [16, 30, 46, 24, 56, 34, 18, 42, 26, 14];
      x.save(); x.fillStyle = 'rgba(255,255,255,0.95)';
      bars.forEach(function (bh, bi) {
        var bx = 122 + bi * 15;
        roundRect(bx, 1000 - bh / 2, 7, bh, 4); x.fill();
      });
      x.strokeStyle = 'rgba(255,255,255,0.6)'; x.lineWidth = 3;
      x.beginPath(); x.moveTo(304, 960); x.lineTo(304, 1040); x.stroke();
      x.restore();
      var title = String(rec.title || '我们的电影');
      var tSize = 46;
      if (title.length > 9) { tSize = 34; }
      if (title.length > 16) { title = title.slice(0, 16) + '…'; }
      txt(title, 344, 1012, tSize, serif, '#fff', 'left');
      x.save(); x.strokeStyle = 'rgba(255,255,255,0.6)'; x.lineWidth = 3;
      x.beginPath(); x.moveTo(344, 1040); x.lineTo(846, 1040); x.stroke(); x.restore();
      // 留言
      var notes = [];
      var myId = S.id.userId, pId = S.space && S.space.partnerId;
      if (rec.notes && rec.notes[myId]) notes.push(rec.notes[myId]);
      if (pId && rec.notes && rec.notes[pId]) notes.push(rec.notes[pId]);
      if (notes.length) txt('“' + notes.join('  ·  ').slice(0, 16) + '”', 344, 1102, 32, italic, 'rgba(255,255,255,0.87)', 'left');
      // WATCHED WITH
      x.save(); x.strokeStyle = 'rgba(255,255,255,0.8)'; x.lineWidth = 3.5;
      x.beginPath(); x.arc(146, 1180, 12, 0, 6.3); x.stroke();
      x.beginPath(); x.arc(146, 1218, 24, Math.PI * 1.15, Math.PI * 1.85); x.stroke();
      x.restore();
      txt('W A T C H E D   W I T H', 188, 1190, 26, serif, 'rgba(255,255,255,0.8)', 'left');
      x.save(); x.fillStyle = 'rgba(255,255,255,0.18)'; roundRect(110, 1224, 456, 78, 39); x.fill();
      x.strokeStyle = 'rgba(255,255,255,0.53)'; x.lineWidth = 3; roundRect(110, 1224, 456, 78, 39); x.stroke(); x.restore();
      var me = (S.state.profiles || {})[myId] || {};
      var pp = pId ? ((S.state.profiles || {})[pId] || {}) : {};
      var names = [me.nickname || S.id.nickname || '我', pp.nickname || ''].filter(function (s) { return s; }).join(' & ').slice(0, 12) || '我们';
      txt(names, 338, 1275, 32, serif, '#fff', 'center');
      x.save(); x.strokeStyle = 'rgba(255,255,255,0.53)'; x.lineWidth = 3;
      x.beginPath(); x.moveTo(606, 1224); x.lineTo(606, 1302); x.stroke();
      // 心形
      x.beginPath();
      x.moveTo(676, 1194);
      x.bezierCurveTo(662, 1180, 640, 1184, 640, 1200);
      x.bezierCurveTo(640, 1214, 660, 1222, 676, 1236);
      x.bezierCurveTo(692, 1222, 712, 1214, 712, 1200);
      x.bezierCurveTo(712, 1184, 690, 1180, 676, 1194);
      x.stroke(); x.restore();
      txt('B Y', 730, 1190, 26, serif, 'rgba(255,255,255,0.8)', 'left');
      x.save(); x.fillStyle = 'rgba(255,255,255,0.18)'; roundRect(640, 1224, 274, 78, 39); x.fill();
      x.strokeStyle = 'rgba(255,255,255,0.53)'; x.lineWidth = 3; roundRect(640, 1224, 274, 78, 39); x.stroke(); x.restore();
      var myS = rec.scores && rec.scores[myId] || 0, pS = (pId && rec.scores && rec.scores[pId]) || 0;
      var scoreTxt = (myS <= 0 && pS <= 0) ? '还没打分' : ('⭐' + (myS || '-') + '  ⭐' + (pS || '-'));
      txt(scoreTxt, 777, 1275, 30, serif, '#fff', 'center');
      // 日期
      x.save(); x.strokeStyle = 'rgba(255,255,255,0.4)'; x.lineWidth = 2.5;
      x.beginPath(); x.moveTo(110, 1342); x.lineTo(914, 1342); x.stroke();
      x.strokeStyle = 'rgba(255,255,255,0.8)'; x.lineWidth = 3.5;
      roundRect(122, 1378, 52, 52, 10); x.stroke();
      x.beginPath(); x.moveTo(122, 1392); x.lineTo(174, 1392);
      x.moveTo(136, 1370); x.lineTo(136, 1384); x.moveTo(160, 1370); x.lineTo(160, 1384); x.stroke();
      x.restore();
      txt('D A T E', 198, 1394, 26, serif, 'rgba(255,255,255,0.8)', 'left');
      txt(String(rec.date || C.todayStr()).replace(/-/g, ' - '), 198, 1440, 40, serif, '#fff', 'left');
      txt('Good Times,', 676, 1392, 42, italic);
      txt('Always.', 726, 1446, 42, italic);
      txt('OurSpace · 一起看过的电影', 512, 1512, 26, serif, 'rgba(42,58,102,0.72)', 'center');
    }
    var frameImg = null;
    if (frameUrl) {
      var im = new Image();
      im.onload = function () { frameImg = im; draw(); cb(cv); };
      im.onerror = function () { draw(); cb(cv); };
      im.src = frameUrl;
    } else { draw(); cb(cv); }
  }
  /** 打开纪念卡预览弹窗（没有画面就按链接补抓一帧） */
  async function openFilmCard(recId) {
    var rec = (S.state.filmHistory || []).filter(function (f) { return f.id === recId; })[0];
    if (!rec) { toast('没找到这次观影记录'); return; }
    toast('🎴 正在生成观影纪念卡…', 1200);
    var frame = await filmFrameOf(rec.id);
    if (!frame && rec.url) {
      frame = await grabRemoteFrame(rec.url);
      if (frame) { S.filmFrames[rec.id] = frame; blobPut('filmframe_' + rec.id, frame).catch(function () { }); }
    }
    renderFilmCard(rec, frame, function (cv) {
      S.filmCardUrl = cv.toDataURL('image/png');
      S.filmCardName = 'film_card_' + rec.id + '.png';
      S.modal = { type: 'filmcard', arg: rec.id, noFrame: !frame };
      render();
    });
  }
  function filmStartUrl() {
    var raw = val('filmUrl').trim();
    if (!raw) { toast('先把视频直链粘贴进来'); return; }
    var bv = parseBili(raw);
    if (bv) { filmStartBili(bv, raw); return; }
    if (!/^https?:\/\//i.test(raw)) { toast('链接需要以 http:// 或 https:// 开头'); return; }
    if (/b23\.tv/i.test(raw) && !bv) { toast('b23.tv 短链需要 App 解析，或把完整视频链接（带 BV 号）粘进来', 3600); return; }
    var title = guessTitle(raw);
    var old = baseRoom();
    var next = Object.assign({}, C.defaultRoom(), {
      active: true, title: title, url: raw, kind: 'url', playing: false, posMs: 0, anchorTs: Date.now(),
      speed: 1, version: (old.version || 0) + 1, actor: S.id.userId, updatedAt: Date.now()
    });
    S.state.filmRoom = next;
    S.appliedVersion = next.version;
    S.prevRoom = Object.assign({}, next);
    S.tab = 2; S.movieBanner = ''; S.filmErr = ''; S.durSec = 0; S.recordedFilmKey = '';
    S.keepNode = null; S.keepNodeKey = '';
    persistState(); schedulePublish(60);
    render();
    sendRoom('movie_invite', title);
    toast('🎬 影院开好啦，TA 会马上收到提醒');
  }
  function filmStartBili(bv, raw) {
    var title = 'B站视频 ' + bv;
    var old = baseRoom();
    var next = Object.assign({}, C.defaultRoom(), {
      active: true, title: title, url: raw || ('https://www.bilibili.com/video/' + bv), kind: 'bili', videoId: bv,
      playing: false, posMs: 0, anchorTs: Date.now(), speed: 1,
      version: (old.version || 0) + 1, actor: S.id.userId, updatedAt: Date.now()
    });
    S.state.filmRoom = next;
    S.appliedVersion = next.version;
    S.prevRoom = Object.assign({}, next);
    S.tab = 2; S.movieBanner = ''; S.filmErr = '';
    S.keepNode = null; S.keepNodeKey = '';
    persistState(); schedulePublish(60);
    render();
    sendRoom('movie_invite', title);
    toast('📺 已嵌入 B 站播放器（网页里无法控制 B 站播放，App 端可同步）', 3600);
  }
  function togglePlay() {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active) return;
    if (r.kind === 'bili') { toast('网页里的 B 站播放器只能自己点播放/暂停，App 端可同步 💡', 3000); return; }
    var v = $('filmVideo');
    var now = Date.now();
    var curMs = v && isFinite(v.currentTime) ? Math.round(v.currentTime * 1000) : Math.max(0, filmPosMs(r, now));
    if (r.playing) filmOp(function (b) { return Object.assign({}, b, { playing: false, posMs: curMs }); });
    else filmOp(function (b) { return Object.assign({}, b, { playing: true, posMs: curMs, anchorTs: now, ended: false }); });
  }
  function seekTo(ms) {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active) return;
    if (r.kind === 'bili') { toast('网页无法控制 B 站播放进度'); return; }
    filmOp(function (b) { return Object.assign({}, b, { posMs: Math.max(0, Math.round(ms)), anchorTs: Date.now(), ended: false }); });
  }
  var SPEEDS = [0.5, 0.75, 1, 1.25, 1.5, 2];
  function cycleSpeed() {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active) return;
    if (r.kind === 'bili') { toast('网页无法控制 B 站倍速'); return; }
    var cur = r.speed || 1;
    var i = SPEEDS.indexOf(cur);
    var next = SPEEDS[(i + 1) % SPEEDS.length];
    var v = $('filmVideo');
    var now = Date.now();
    var curMs = v && isFinite(v.currentTime) ? Math.round(v.currentTime * 1000) : Math.max(0, filmPosMs(r, now));
    filmOp(function (b) { return Object.assign({}, b, { speed: next, posMs: curMs, anchorTs: now }); });
    toast('⏩ 倍速 ' + next + 'x');
  }
  /* 「我也看完了」：幂等，只写一次；双方都在 endedBy 里才落一条观影记录 */
  function filmMarkEnded() {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active) return;
    var me = S.id.userId;
    if ((r.endedBy || []).indexOf(me) >= 0) return;
    var v = $('filmVideo');
    var ms = (v && isFinite(v.duration) && v.duration > 0) ? Math.round(v.duration * 1000) : Math.round(filmPosMs(r, Date.now()));
    filmOp(function (b) {
      return Object.assign({}, b, {
        playing: false, posMs: ms || 0, anchorTs: Date.now(), ended: true,
        endedBy: (b.endedBy || []).concat([me])
      });
    });
    ensureBothEndedRecord();
  }
  function filmReplay() {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active) return;
    filmOp(function (b) {
      return Object.assign({}, b, { ended: false, endedBy: [], posMs: 0, anchorTs: Date.now(), playing: true });
    });
    var v = $('filmVideo');
    if (v) { try { v.currentTime = 0; v.play(); } catch (e) { } }
    S.filmAligned = false;
    S.filmDriftBad = 0;
    scheduleRender();
  }
  function ensureBothEndedRecord() {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active) return;
    var eb = r.endedBy || [];
    if (eb.indexOf(S.id.userId) < 0) return;
    if (!eb.some(function (u) { return u !== S.id.userId; })) return;
    addFilmRecord(Object.assign({}, r, { watchedBoth: true, watchedSec: (S.watchMs || 0) || Math.round((S.durSec || 0) * 1000) }));
    scheduleRender();
  }
  function filmEndHtml(full) {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active) return '';
    var eb = r.endedBy || [];
    if (eb.indexOf(S.id.userId) < 0) return '';
    var both = eb.some(function (u) { return u !== S.id.userId; });
    var recId = filmRecordIdOf(r);
    var rec = (S.state.filmHistory || []).filter(function (x) { return x.id === recId && !x.deleted; })[0];
    return '<div class="film-end' + (full ? ' full' : '') + '"><div class="fe-card">' +
      '<div class="fe-emoji">🎬</div><div class="fe-t">观看完成</div><div class="fe-en">Viewing Completed</div>' +
      '<div class="fe-name">' + esc(r.title || '一起看') + '</div>' +
      '<div class="fe-meta">一起看了 ' + fmtTime(Math.round((S.watchMs || 0) / 1000) || Math.round(S.durSec || 0)) + ' · ' + C.todayStr() + '</div>' +
      '<div class="fe-note">' + (both ? '你们一起看完啦，已经把这次观影收进纪念册 ❤️' : 'TA 还在看，看完就一起生成纪念卡 🍿') + '</div>' +
      '<div class="row wrap mt10" style="justify-content:center">' +
      '<button class="btn sm" data-act="film-replay">▶️ 重新播放</button>' +
      (rec ? '<button class="btn sm ghost" data-act="film-card" data-arg="' + esc(rec.id) + '">🎴 纪念卡</button>' : '') +
      '</div><div class="row wrap mt6" style="justify-content:center">' +
      '<button class="btn sm ghost" data-act="film-leave">返回双人世界</button></div>' +
      '</div></div>';
  }
  function filmLeave() {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active) return;
    addFilmRecord(Object.assign({}, r, {
      watchedBoth: (r.endedBy || []).some(function (u) { return u !== S.id.userId; }),
      watchedSec: (S.watchMs || 0) || Math.round((S.durSec || 0) * 1000)
    }));
    var who = r.actor === S.id.userId ? '我' : nickOf(r.actor);
    filmOp(function (b) { return Object.assign({}, b, { active: false, playing: false, posMs: 0, finishedBy: S.id.userId }); }, true);
    S.cinemaFull = false; S.keepNode = null; S.keepNodeKey = ''; S.filmErr = '';
    S.watchMs = 0; S.filmLooped = false; S.filmBestGap = 1e9;
    if (S.hls) { try { S.hls.destroy(); } catch (e) { } S.hls = null; }
    if (CALL.active) callHangUp(true);
    if (S.localVideo && r.videoId === S.localVideo.id) {
      try { URL.revokeObjectURL(S.localVideo.url); } catch (e) { }
      delete S.vidSent[r.videoId];
      S.localVideo = null;
    }
    toast('🎬 ' + (who === '我' ? '你' : who) + ' 结束了这次观影 · 下面可以生成 🎴 纪念卡');
    render();
  }
  function checkRoomChange() {
    if (!S.state) return;
    var r = S.state.filmRoom;
    if (!r) return;
    if (r.version === S.appliedVersion) return;
    var old = S.prevRoom || (S.appliedVersion < 0 ? Object.assign({}, r) : C.defaultRoom());
    S.appliedVersion = r.version;
    S.prevRoom = Object.assign({}, r);
    if (r.active && r.kind === 'local') ensureLocalVideo();
    var mine = r.actor === S.id.userId;
    var name = nickOf(r.actor);
    if (!old.active && r.active) {
      if (!mine) {
        S.movieBanner = r.title || '一部电影';
        toast('🎬 ' + name + ' 开始了《' + S.movieBanner + '》');
        vibrate(150);
        hearts(6);
      }
    } else if (old.active && r.active) {
      if (!mine) {
        if (old.playing !== r.playing) toast(r.playing ? '▶️ ' + name + ' 点了播放' : '⏸️ ' + name + ' 暂停了');
        else if ((old.speed || 1) !== (r.speed || 1)) toast('⏩ ' + name + ' 把倍速调成 ' + r.speed + 'x');
        else if (old.anchorTs !== r.anchorTs || Math.abs((old.posMs || 0) - (r.posMs || 0)) > 2000) toast('⏩ ' + name + ' 调整了进度');
        if ((old.title || '') !== (r.title || '')) toast('🎬 ' + name + ' 换了影片：' + (r.title || ''));
      }
    } else if (old.active && !r.active) {
      addFilmRecord(old);
      if (!mine) toast('🎬 ' + name + ' 结束了观影');
      S.cinemaFull = false; S.keepNode = null; S.keepNodeKey = ''; S.filmErr = '';
      if (S.hls) { try { S.hls.destroy(); } catch (e) { } S.hls = null; }
    }
    scheduleRender();
    applyFilmState(true);
    ensureBothEndedRecord();
  }
  function applyFilmState(force) {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active || (r.kind !== 'url' && r.kind !== 'local')) return;
    var v = $('filmVideo');
    if (!v) return;
    var target = Math.max(0, filmPosMs(r, Date.now())) / 1000;
    var baseRate = Math.min(3, Math.max(0.25, r.speed || 1));
    // 只有「还没对齐过 / 我自己拖的 / 差得离谱(>6s)」才硬拽进度；
    // 其余交给 updateCinemaUi 里的三层纠偏（否则对方每几秒重发一次状态就抖一下）
    var mine = r.actor === S.id.userId;
    var diff = Math.abs(v.currentTime - target);
    if (force && (!S.filmAligned || mine || diff > 6)) {
      try { v.currentTime = target; } catch (e) { }
      S.filmAligned = true;
    }
    try { v.playbackRate = baseRate; } catch (e) { }
    if (r.playing) {
      var p = v.play();
      if (p && p.catch) p.catch(function () { });
    } else { try { v.pause(); } catch (e) { } }
  }
  function mountVideo() {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active) return;
    var slot = $('videoSlot');
    if (!slot) return;
    var key = videoKeyOf(r);
    var keep = S.keepNode;
    if (keep && S.keepNodeKey === key) {
      slot.appendChild(keep);
      if (r.kind === 'url' || r.kind === 'local') applyFilmState(true);
      return;
    }
    if (keep) { try { keep.remove(); } catch (e) { } }
    S.keepNode = null; S.keepNodeKey = '';
    if (r.kind === 'bili') {
      var f = document.createElement('iframe');
      f.src = 'https://player.bilibili.com/player.html?bvid=' + encodeURIComponent(r.videoId || '') + '&page=1&high_quality=1&danmaku=0&autoplay=0';
      f.setAttribute('allowfullscreen', 'true');
      f.setAttribute('allow', 'autoplay; fullscreen; encrypted-media');
      f.setAttribute('frameborder', '0');
      f.setAttribute('scrolling', 'no');
      slot.appendChild(f);
      S.keepNode = f; S.keepNodeKey = key;
      return;
    }
    var v = document.createElement('video');
    v.id = 'filmVideo';
    v.playsInline = true;
    v.setAttribute('playsinline', '');
    v.preload = 'auto';
    v.controls = false;
    slot.appendChild(v);
    S.keepNode = v; S.keepNodeKey = key; S.videoKey = key;
    S.filmAligned = false; S.filmDriftBad = 0;
    v.addEventListener('error', function () {
      S.filmErr = r.kind === 'local'
        ? '这个本地视频浏览器放不了（建议 MP4 / H.264），可以换成直链播放'
        : '视频加载失败：请确认是可直接播放的直链（mp4 / webm / m3u8）';
      render();
    });
    v.addEventListener('loadedmetadata', function () {
      if (isFinite(v.duration) && v.duration > 0) S.durSec = v.duration;
      S.filmErr = '';
      applyFilmState(true);
      scheduleRender();
    });
    v.addEventListener('waiting', function () { if (S.space) sendRoom('buffering'); });
    v.addEventListener('ended', function () {
      // 播完直接循环，不弹「观看完成」（只有用户自己点结束才进结束态）
      var cur = S.state.filmRoom;
      if (cur && cur.active) {
        filmOp(function (b) { return Object.assign({}, b, { posMs: 0, anchorTs: Date.now(), playing: true, ended: false }); });
        try { v.currentTime = 0; v.play(); } catch (e) { }
        S.filmLooped = true;
      }
      scheduleRender();
    });
    var src = '';
    if (r.kind === 'local') {
      src = (r.videoOwner === S.id.userId && S.localVideo && S.localVideo.id === r.videoId)
        ? S.localVideo.url : (S.vidUrls[r.videoId] || '');
      if (!src) { try { v.remove(); } catch (e) { } S.keepNode = null; S.keepNodeKey = ''; return; }
    } else src = r.url || '';
    if (/\.m3u8(\?|#|$)/i.test(src)) {
      var H = globalThis.Hls;
      if (H && H.isSupported && H.isSupported()) {
        try {
          if (S.hls) { try { S.hls.destroy(); } catch (e) { } }
          S.hls = new H();
          S.hls.loadSource(src);
          S.hls.attachMedia(v);
          S.hls.on(H.Events && H.Events.ERROR ? H.Events.ERROR : 'hlsError', function (ev, data) {
            if (data && data.fatal) { S.filmErr = 'm3u8 加载失败（可能是跨域/防盗链或网络问题）'; render(); }
          });
        } catch (e) { S.filmErr = 'm3u8 播放器初始化失败'; render(); }
      } else {
        S.filmErr = '当前浏览器不支持 m3u8（HLS），请改用 mp4 直链或使用 App';
        render();
      }
    } else {
      v.src = src;
      try { v.load(); } catch (e) { }
    }
    applyFilmState(true);
  }
  function fmtTime(sec) {
    sec = Math.max(0, Math.floor(sec || 0));
    var h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60;
    return (h ? h + ':' : '') + C.pad2(m) + ':' + C.pad2(s);
  }
  /* 飞行弹幕：每条弹幕自己占一条随机泳道，从右往左飘过视频画面。
     记在 DM_FLIGHTS 里，整页重绘（render）之后还能按原来的进度接着飘，不会闪回起点。 */
  var DM_FLIGHTS = {};
  var DM_LIFE = 9000;
  function dmFlightOf(d, now) {
    var key = String(d.ts) + '|' + (d.from || '') + '|' + (d.text || '');
    if (!DM_FLIGHTS[key]) {
      DM_FLIGHTS[key] = {
        key: key,
        text: (d.from === S.id.userId ? '' : (d.name ? d.name + '：' : '')) + (d.text || ''),
        top: 5 + Math.random() * 66,
        startedAt: now,
        dur: 6800 + Math.random() * 2600,
        hue: [0, 190, 280, 330, 45][Math.floor(Math.random() * 5)]
      };
    }
    return DM_FLIGHTS[key];
  }
  function renderDmLayer() {
    var now = Date.now();
    Object.keys(DM_FLIGHTS).forEach(function (k) {
      if (now - DM_FLIGHTS[k].startedAt > DM_FLIGHTS[k].dur + 600) delete DM_FLIGHTS[k];
    });
    var layer = $('danmakuLayer');
    if (!layer) return;
    var have = {};
    Array.prototype.slice.call(layer.children).forEach(function (el) { have[el.getAttribute('data-k')] = el; });
    S.danmaku.forEach(function (d) { if (now - d.ts < DM_LIFE) dmFlightOf(d, d.ts || now); });
    Object.keys(DM_FLIGHTS).forEach(function (k) {
      var f = DM_FLIGHTS[k];
      var age = now - f.startedAt;
      if (age > f.dur) {
        if (have[k]) have[k].remove();
        return;
      }
      if (have[k]) return;
      var el = document.createElement('span');
      el.className = 'dm-fly';
      el.setAttribute('data-k', k);
      el.textContent = f.text;
      el.style.top = f.top.toFixed(1) + '%';
      el.style.animationDuration = Math.round(f.dur) + 'ms';
      el.style.setProperty('--dur', Math.round(f.dur) + 'ms');
      el.style.animationDelay = '-' + Math.max(0, Math.round(age)) + 'ms';
      if (f.hue) {
        el.style.borderColor = 'hsla(' + f.hue + ',95%,78%,.55)';
        el.style.boxShadow = '0 0 12px hsla(' + f.hue + ',95%,70%,.35)';
      }
      layer.appendChild(el);
    });
  }
  function renderDanmaku() {
    var now = Date.now();
    S.danmaku = S.danmaku.filter(function (d) { return now - d.ts < 25000; });
    renderDmLayer();
    var chat = $('danChat');
    if (chat) {
      chat.innerHTML = danChatHtml();
      chat.scrollTop = chat.scrollHeight;
    }
  }
  function danChatHtml() {
    var msgs = ((S.state && S.state.messages) || []).filter(function (m) { return m && m.type === 'film'; }).slice(-40);
    if (!msgs.length) return '<div class="sysmsg">还没有人说话，来发第一条弹幕吧～</div>';
    return msgs.map(function (m) {
      var me = m.from === S.id.userId;
      return '<div class="bub ' + (me ? 'me' : 'ta') + '">' + esc(m.text) + '<div class="tm">' + esc(me ? '我' : nickOf(m.from)) + ' · ' + C.fmtDateTime(m.ts) + '</div></div>';
    }).join('');
  }
  function toggleCtrl() {
    S.ctrlVisible = !S.ctrlVisible;
    S.lastTouch = Date.now();
    applyCtrl();
  }
  function applyCtrl() {
    var a = $('filmCtrl'), b = $('filmTop');
    if (a) a.className = 'film-ctrl' + (S.ctrlVisible ? '' : ' hide');
    if (b) b.className = 'film-top' + (S.ctrlVisible ? '' : ' hide');
  }

  /* ============================================================
   *  渲染
   * ============================================================ */
  var renderTimer = 0;
  function scheduleRender() {
    if (renderTimer) return;
    renderTimer = setTimeout(function () { renderTimer = 0; render(); }, 140);
  }
  function avatarHtml(av, cls) {
    var c = 'avatar' + (cls ? ' ' + cls : '');
    if (av && String(av).indexOf('p:') === 0) {
      var u = S.urlCache[String(av).slice(2)];
      if (u) return '<div class="' + c + '"><img src="' + u + '" alt=""></div>';
    }
    return '<div class="' + c + '">' + (C.AVATAR_EMOJI[av] || '🐰') + '</div>';
  }
  function connText() {
    if (!S.conn) return S.connecting ? '正在连接网络…' : '网络已断开，点右上角刷新';
    if (S.partnerOnline) return '💗 与 ' + nickOf(S.space.partnerId) + ' 在线同步中';
    return '已联网 · TA 不在线（内容会自动补发）';
  }
  function msgPreview(m) {
    if (!m) return '';
    if (m.type === 'poke') return '想你一下 💗';
    if (m.type === 'photo') return '📸 分享了一张照片';
    if (m.type === 'film') return '🎬 ' + (m.text || '一起看片');
    if (m.type === 'checkin') return '✅ 签到';
    return m.text || '';
  }
  function weatherLine(lat, lon) {
    var w = S.weather[weatherKey(lat, lon)];
    if (!w) { fetchWeather(lat, lon); return '<span class="chip gray">天气…</span>'; }
    var wi = weatherInfo(w.code);
    return '<span class="chip acc">' + wi[0] + ' ' + w.t + '°C' + (wi[1] ? ' ' + wi[1] : '') + '</span>';
  }
  function nextAnnivInfo() {
    var list = (S.state.anniversaries || []).map(function (a) { return { title: a.title, date: a.date, n: C.nextAnniversary(a.date) }; })
      .filter(function (x) { return !!x.n; });
    var since = S.state.meta && S.state.meta.togetherSince;
    if (since && C.parseDate(since)) list.push({ title: '在一起纪念日', date: since, n: C.nextAnniversary(since) });
    list.sort(function (a, b) { return a.n.days - b.n.days; });
    return list[0] || null;
  }

  function render() {
    if (!C || !$app) return;
    var html = '';
    if (S.view === 'main' && S.space && S.state) html = mainHtml();
    else if (S.view === 'create') html = createHtml();
    else if (S.view === 'invite') html = inviteHtml();
    else if (S.view === 'join') html = joinHtml();
    else if (S.view === 'join-wait') html = joinWaitHtml();
    else if (S.view === 'bound') html = boundHtml();
    else if (S.view === 'login') html = loginHtml();
    else html = welcomeHtml();
    $app.className = (S.view === 'main' && S.cinemaFull && S.state && S.state.filmRoom && S.state.filmRoom.active) ? 'no-pad' : '';
    var vk = S.view + ':' + S.tab + ':' + (S.chatOpen ? 'c' : '') + (S.cinemaFull ? 'f' : '') + (S.state && S.state.filmRoom && S.state.filmRoom.active ? 'r' : '');
    var changed = vk !== S.lastViewKey;
    S.lastViewKey = vk;
    $app.innerHTML = html;
    if (changed) {
      // 只有切换页面/页签时才播放入场动效；播完立刻移除 class，避免后续数据刷新时元素反复重播导致按钮“跳位”
      $app.classList.remove('anim');
      void $app.offsetWidth;
      $app.classList.add('anim');
      clearTimeout(S.animTimer);
      S.animTimer = setTimeout(function () { $app.classList.remove('anim'); }, 900);
    } else {
      $app.classList.remove('anim');
    }
    afterRender();
  }
  /* ---------- 账号：界面动作 ---------- */
  function acctMsg(id, text) {
    var el = $(id);
    if (el) el.textContent = text || '';
  }
  async function doAcctLogin() {
    var acc = val('acct-acc') || (S.acctDraft && S.acctDraft.acc) || '';
    var pw = val('acct-pw') || '';
    S.acctDraftAccount = acc;
    acctMsg('acct-msg', '正在登录…');
    try {
      await acctLogin(acc, pw);
      toast('✅ 登录成功，欢迎回来', 2600);
      S.view = 'main';
      connectSpace();
      render();
    } catch (e) {
      acctMsg('acct-msg', e.message || '登录失败');
    }
  }
  async function doAcctReset() {
    var acc = val('acct-acc') || '';
    var rc = val('acct-rc') || '';
    var np = val('acct-newpw') || '';
    acctMsg('acct-msg', '正在重设…');
    try {
      var r = await acctReset(acc, rc, np);
      acctMsg('acct-msg', '新恢复码：' + r.recovery + '（旧的已作废，请重新抄下来）');
      toast('✅ 密码已重设，正在进入你的世界', 3000);
      S.view = 'main';
      connectSpace();
      render();
    } catch (e) {
      acctMsg('acct-msg', e.message || '重设失败');
    }
  }
  async function doAcctUpgrade() {
    var pw1 = val('acct-pw') || '', pw2 = val('acct-pw2') || '';
    if (pw1 !== pw2) { acctMsg('acct-rcbox', '两次输入的密码不一样'); return; }
    var bad = C.passwordProblem(pw1);
    if (bad) { acctMsg('acct-rcbox', bad); return; }
    acctMsg('acct-rcbox', '正在生成账号与凭证包…');
    try {
      var r = await acctUpgrade(pw1);
      S.acctUpgrading = false;
      S.acctGen = '';
      S.acctNewRecovery = r.recovery;
      toast('✅ 账号已生成：' + r.account + '（恢复码已显示，请抄下来）', 4200);
      render();
      if (navigator.clipboard && navigator.clipboard.writeText) { try { navigator.clipboard.writeText(r.recovery); } catch (e) { } }
    } catch (e) {
      acctMsg('acct-rcbox', e.message || '升级失败');
    }
  }
  async function doAcctChangePassword() {
    var oldPw = val('acct-old') || '', newPw = val('acct-newpw') || '';
    acctMsg('acct-mainmsg', '正在修改…');
    try {
      await acctChangePassword(oldPw, newPw);
      S.acctChg = false;
      toast('✅ 密码已修改', 2400);
      render();
    } catch (e) {
      acctMsg('acct-mainmsg', e.message || '修改失败');
    }
  }

  function afterRender() {
    if (S.view === 'main' && S.tab === 2 && S.state && S.state.filmRoom && S.state.filmRoom.active) {
      if (S.state.filmRoom.kind === 'local') ensureLocalVideo();
      mountVideo();
      renderDanmaku();
    }
    scrollChat();
    updateClocks();
    if (S.focusId) {
      var el = $(S.focusId);
      S.focusId = '';
      if (el) { try { el.focus(); } catch (e) { } }
    }
  }

  function mascotScene() {
    return '<svg class="mascot-scene" viewBox="0 0 240 140" role="img" aria-label="兔兔和猫猫在星空下看月亮">' +
      '<use href="#m-moon" x="84" y="-10" width="88" height="88" opacity=".92"/>' +
      '<use href="#m-sparkle" x="12" y="6" width="20" height="20" style="color:#FFD27A"/>' +
      '<use href="#m-sparkle" x="214" y="14" width="15" height="15" style="color:#8FE8FF"/>' +
      '<use href="#m-sparkle" x="198" y="98" width="13" height="13" style="color:#FFD27A"/>' +
      '<use href="#m-sparkle" x="28" y="106" width="12" height="12" style="color:#C4B0FF"/>' +
      '<use href="#m-bunny" x="0" y="18" width="116" height="116"/>' +
      '<use href="#m-heart" x="88" y="34" width="56" height="56"/>' +
      '<use href="#m-cat" x="116" y="16" width="116" height="116"/>' +
      '</svg>';
  }
  function welcomeHtml() {
    return '<div class="welcome-hero">' +
      '<div class="welcome-art"><img class="logo-hero" src="icon-512.png" alt="OurSpace logo"></div>' +
      '<div class="brand"><span class="big">OurSpace</span></div>' +
      '<div class="sub mt6">两个人专属的小宇宙 · 异地也能一起看片、留照片、看同一片天空</div>' +
      '</div>' +
      '<div class="card"><div class="sec">✨ 我们能做的事</div>' +
      '<div class="row wrap" style="gap:6px">' +
      '<span class="chip">💗 想你一下</span><span class="chip sec">📸 照片墙</span><span class="chip acc">🎬 一起看片</span>' +
      '<span class="chip ok">📍 位置共享</span><span class="chip gray">🎂 纪念日</span><span class="chip gray">💬 留言</span></div>' +
      '<div class="small mt10">不用注册、不用服务器：内容先是端到端加密（AES-256-GCM），再经公共节点中转，只有你们俩能解开。网页版与 Android App 用同一套协议，数据实时互通。</div></div>' +
      '<div class="mt14"><button class="btn" data-act="goto-create">💞 创建我们的空间</button></div>' +
      '<div class="mt10"><button class="btn ghost" data-act="goto-join">🔑 我有邀请码，加入 TA 的空间</button></div>' +
      '<div class="mt10"><button class="btn ghost" data-act="goto-login">🪪 我有 OS- 账号，登录找回我的世界</button></div>' +
      '<div class="small mt14" style="text-align:center">一个人创建 → 把邀请码发给 TA → TA 输入邀请码绑定 → 就能一起用啦 💗</div>';
  }
  function loginHtml() {
    var mode = S.acctLoginMode || 'pwd';
    return '<div class="topbar"><button class="round-btn" data-act="back-welcome">←</button>' +
      '<div class="grow"><div class="title">登录账号</div><div class="sub">用 OS- 账号找回你的世界</div></div></div>' +
      '<div class="row wrap" style="gap:6px">' +
      '<button class="btn sm' + (mode === 'pwd' ? '' : ' ghost') + '" data-act="acct-mode" data-arg="pwd">密码登录</button>' +
      '<button class="btn sm' + (mode === 'rc' ? '' : ' ghost') + '" data-act="acct-mode" data-arg="rc">用恢复码</button></div>' +
      '<div class="card mt10">' +
      '<label class="fld">账号（OS-123456）</label><input id="acct-acc" maxlength="12" placeholder="OS-123456" value="' + esc(S.acctDraftAccount || '') + '">' +
      (mode === 'pwd'
        ? '<label class="fld">密码</label><input id="acct-pw" type="password" maxlength="64" placeholder="你的密码">' +
          '<div class="mt10"><button class="btn" data-act="acct-login">登录</button></div>' +
          '<div class="small mt6">忘记密码？点上面「用恢复码」，用账号 + 恢复码重设密码。</div>'
        : '<label class="fld">恢复码（XXXX-XXXX-XXXX）</label><input id="acct-rc" maxlength="20" placeholder="XXXX-XXXX-XXXX">' +
          '<label class="fld">设置新密码（至少 8 位）</label><input id="acct-newpw" type="password" maxlength="64" placeholder="新密码">' +
          '<div class="mt10"><button class="btn" data-act="acct-reset">重设密码并登录</button></div>') +
      '<div class="small mt6" id="acct-msg"></div></div>';
  }
  function createHtml() {
    var av = (S.createDraft && S.createDraft.avatar) || 'bunny';
    return '<div class="topbar"><button class="round-btn" data-act="back-welcome">←</button>' +
      '<div class="grow"><div class="title">创建我们的空间</div><div class="sub">填好资料，马上生成邀请码</div></div></div>' +
      '<div class="card">' +
      '<label class="fld">选一个你的可爱头像</label><div class="avatar-pick">' +
      Object.keys(C.AVATAR_EMOJI).map(function (k) {
        return '<div class="a' + (av === k ? ' sel' : '') + '" data-act="pick-avatar" data-arg="' + k + '">' + C.AVATAR_EMOJI[k] + '</div>';
      }).join('') + '</div>' +
      '<label class="fld">你的昵称</label><input id="c-nick" maxlength="16" placeholder="比如：小星" value="' + esc(S.id.nickname || '') + '">' +
      '<label class="fld">个性签名（可选）</label><input id="c-sig" maxlength="40" placeholder="一句话介绍自己" value="' + esc(S.id.signature || '') + '">' +
      '</div>' +
      '<div class="card">' +
      '<label class="fld">给这个小空间起个名字</label><input id="c-space" maxlength="20" placeholder="我们的星河小屋" value="' + esc('我们的星河小屋') + '">' +
      '<label class="fld">你们在一起的日子（可选）</label><input id="c-since" type="date">' +
      '<div class="small mt6">这些信息只保存在你们两台设备上，全部端到端加密。</div>' +
      '</div>' +
      '<div class="mt14"><button class="btn" data-act="do-create">✨ 创建并生成邀请码</button></div>';
  }
  function inviteHtml() {
    var code = S.space.inviteCode || '';
    var reqs = S.inviteRequests || [];
    var h = '<div class="topbar"><div class="logo-mark">💌</div><div class="grow"><div class="title">等 TA 进来</div><div class="sub">' + esc(connText()) + '</div></div>' +
      '<button class="round-btn" data-act="hard-refresh" title="刷新页面">🔄</button></div>';
    h += '<div class="ticket"><div class="small" style="opacity:.92">把这串邀请码 / 链接发给 TA</div>' +
      '<div class="invite-code">' + esc(code) + '</div>' +
      '<div class="small mt6" id="invCountdown"></div>' +
      '<div class="row wrap mt10" style="justify-content:center">' +
      '<button class="btn sm ghost" data-act="copy-code">复制邀请码</button>' +
      '<button class="btn sm ghost" data-act="copy-invite-link">复制邀请链接</button>' +
      '<button class="btn sm" data-act="share-code">分享</button>' +
      '</div></div>';
    h += '<div class="card"><div class="sec">📮 绑定申请</div>' +
      (reqs.length ? reqs.map(function (r) {
        return '<div class="row top" style="padding:6px 0">' + avatarHtml(r.avatar || 'bunny') +
          '<div class="grow"><div style="font-weight:800;font-size:14px">' + esc(r.nickname || 'TA') + '</div>' +
          '<div class="small">' + esc(r.signature || '想加入你的小空间') + '</div></div>' +
          '<button class="btn sm" data-act="approve" data-arg="' + esc(r.userId) + '">同意</button>' +
          '<button class="btn sm plain" data-act="reject" data-arg="' + esc(r.userId) + '">拒绝</button></div>';
      }).join('') : '<div class="muted">还没有人申请。TA 在另一台设备的 OurSpace（网页或 App）里输入邀请码后，这里会立刻弹出申请，点「同意」就绑定啦。</div>') +
      '</div>';
    h += '<div class="card"><div class="sec">💡 小提示</div><div class="small">· 邀请码 24 小时有效，可随时「换一个」<br>· 一次只能绑定一个人，绑定后邀请码自动失效<br>· 不用同时在线：TA 的申请会在你打开页面时自动收到</div>' +
      '<div class="row wrap mt10"><button class="btn sm plain" data-act="regen-invite">换一个邀请码</button><button class="btn sm plain" data-act="revoke-invite">撤销邀请</button></div></div>';
    h += '<div class="mt14"><button class="btn" data-act="enter-space">先进入我的空间看看 →</button></div>';
    return h;
  }
  function joinHtml() {
    return '<div class="topbar"><button class="round-btn" data-act="back-welcome">←</button>' +
      '<div class="grow"><div class="title">输入邀请码</div><div class="sub">向 TA 要那串 8 位邀请码</div></div></div>' +
      '<div class="card">' +
      (S.joinMsg ? '<div class="chip" style="margin-bottom:8px">' + esc(S.joinMsg) + '</div>' : '') +
      '<label class="fld">邀请码（例如 ABCD-EFGH）</label>' +
      '<input id="joinCodeInput" placeholder="ABCD-EFGH" maxlength="12" autocapitalize="characters" value="' + esc(S.joinCodeDraft || '') + '" style="text-align:center;font-size:20px;letter-spacing:3px;font-weight:800">' +
      '<label class="fld">你的昵称（TA 会看到）</label><input id="j-nick" maxlength="16" placeholder="比如：小星" value="' + esc(S.id.nickname || '') + '">' +
      '<div class="mt14"><button class="btn" data-act="do-join">🔑 发送绑定申请</button></div>' +
      '<div class="small mt10">TA 那边会弹出「绑定申请」，点「同意」后你们就绑定了；绑定后数据实时互通 💗</div>' +
      '</div>';
  }
  function joinWaitHtml() {
    return '<div class="welcome-hero"><div class="welcome-art"><span class="spin">💌</span></div>' +
      '<div class="big" style="font-size:22px">已发送绑定申请</div>' +
      '<div class="sub mt6">' + (S.conn ? '等待对方点「同意」…' : '正在连接网络…') + '</div></div>' +
      '<div class="card"><div class="small">· 邀请码：<b>' + esc((S.join && S.join.code) || '') + '</b><br>' +
      '· ' + (S.conn ? '已连上网络，每 5 秒自动重发一次申请' : '连上网络后会自动重发申请') + '<br>' +
      '· 请让 TA 在自己的 OurSpace（网页或 App）里保持邀请码页面打开并点「同意」<br>' +
      '· 长时间没反应？让 TA「换一个」邀请码，再回来重新输入</div>' +
      '<div class="mt14"><button class="btn ghost" data-act="cancel-join">取消</button></div></div>';
  }
  function boundHtml() {
    var pp = partnerOf();
    return '<div class="welcome-hero"><div class="welcome-art">🎉💞</div>' +
      '<div class="big" style="font-size:24px">绑定成功啦！</div>' +
      '<div class="sub mt6">你和 ' + esc(pp ? (pp.nickname || 'TA') : 'TA') + ' 的小宇宙已经联通 💗</div></div>' +
      '<div class="card" style="text-align:center"><div class="row" style="justify-content:center;gap:18px">' +
      avatarHtml(S.id.avatar, 'lg') + '<span style="font-size:22px">💞</span>' + avatarHtml(pp && pp.avatar, 'lg') + '</div>' +
      '<div class="small mt10">接下来能做的事：照片墙 · 一起看片 · 位置共享 · 纪念日 · 留言</div></div>' +
      '<div class="mt14"><button class="btn" data-act="enter-main">进入我们的空间 →</button></div>';
  }

  var TAB_META = [['🏠', '首页'], ['📍', '足迹'], ['🎬', '影院'], ['📸', '回忆'], ['💞', '我们']];
  function navHtml() {
    return '<div class="nav">' + TAB_META.map(function (t, i) {
      return '<div class="it' + (S.tab === i ? ' on' : '') + '" data-act="tab" data-arg="' + i + '"><span class="e">' + t[0] + '</span><span class="l">' + t[1] + '</span></div>';
    }).join('') + '</div>';
  }
  function topbarHtml() {
    var meta = S.state.meta || {};
    var title = S.tab === 0 ? (meta.spaceName || '我们的星河小屋') : TAB_META[S.tab][1];
    return '<div class="topbar">' +
      '<div class="logo-mark">' + TAB_META[S.tab][0] + '</div>' +
      '<div class="grow"><div class="title">' + esc(title) + '</div><div class="sub">' + esc(connText()) + '</div></div>' +
      '<button class="round-btn" data-act="open-chat">💬</button>' +
      '<button class="round-btn" data-act="hard-refresh" title="刷新页面">🔄</button>' +
      '</div>';
  }
  function mainHtml() {
    var r = S.state.filmRoom;
    if (S.cinemaFull && S.tab === 2 && r && r.active) {
      return cinemaFullHtml() + (S.modal ? modalHtml() : '');
    }
    if (S.chatOpen) return chatHtml() + (S.modal ? modalHtml() : '');
    var body;
    if (S.tab === 0) body = homeTabHtml();
    else if (S.tab === 1) body = footprintTabHtml();
    else if (S.tab === 2) body = cinemaTabHtml();
    else if (S.tab === 3) body = memoriesTabHtml();
    else body = usTabHtml();
    var banner = '';
    if (r && r.active && S.tab !== 2) banner = '<div class="banner" data-act="film-enter">🎬 《' + esc(r.title || '一起看') + '》正在播放，点我去影院</div>';
    else if (S.pendingInvite && !S.space.partnerId) banner = '<div class="banner" data-act="use-pending-invite">🎟️ 收到 TA 的邀请码 ' + esc(S.pendingInvite) + '，点我去加入</div>';
    else if (S.tab !== 4 && !S.space.partnerId) banner = '<div class="banner" data-act="tab" data-arg="4">💌 还没绑定另一半，点我把邀请码发给 TA</div>';
    return topbarHtml() + body + banner + navHtml() + (S.modal ? modalHtml() : '');
  }

  function homeTabHtml() {
    var st = S.state, meta = st.meta || {};
    var days = C.daysSince(meta.togetherSince);
    var nextMeet = C.daysUntil(meta.nextMeet);
    var ann = nextAnnivInfo();
    var pid = S.space.partnerId;
    var pp = partnerOf();
    var prs = S.partnerPresence || {};
    var pOnline = S.partnerOnline;
    var pName = pp ? (pp.nickname || 'TA') : '还没有绑定另一半';
    var ptz = (pOnline && prs.tz) || (pp && pp.tz) || '';
    var myTz = C.tzId();
    var me = profileOf(S.id.userId) || myProfile();
    var myStat = C.statusOf(me.status || 'online', me.statusText || '');
    var pStat = C.statusOf(pOnline ? (prs.status || (pp && pp.status) || 'online') : ((pp && pp.status) || 'online'),
      pOnline ? (prs.statusText || (pp && pp.statusText) || '') : ((pp && pp.statusText) || ''));
    var today = C.todayStr();
    var cks = (st.checkins || []).filter(function (c) { return c.date === today; });
    var iChecked = cks.some(function (c) { return c.userId === S.id.userId; });
    var pChecked = cks.some(function (c) { return c.userId === pid; });
    var msgs = (st.messages || []).filter(function (m) { return m && m.type !== 'film'; }).slice(-3);
    var myHour = C.hourInZone(myTz), pHour = ptz ? C.hourInZone(ptz) : 12;
    var myNight = myHour < 6 || myHour >= 22, pNight = pHour < 6 || pHour >= 22;
    var h = '';
    h += '<div class="hero">' +
      '<div class="small" style="color:#fff;opacity:.92">' + (meta.togetherSince ? '我们已经在一起' : '在一起的日子') + '</div>' +
      '<div class="days">' + (days != null && days >= 0 ? days : '♡') + '<span style="font-size:18px"> 天</span></div>' +
      '<div class="row mt10">' +
      '<div class="pill" data-act="' + (ann ? 'tab' : 'open-modal') + '" data-arg="' + (ann ? '3' : 'meta') + '">' + (ann ? ('🎂 ' + esc(ann.title) + ' · ' + (ann.n.days === 0 ? '今天' : ann.n.days + ' 天后')) : '🎂 添加纪念日') + '</div>' +
      '<div class="pill" data-act="open-modal" data-arg="meta">' + (nextMeet != null ? (nextMeet >= 0 ? '✈️ 还有 ' + nextMeet + ' 天见' : '✈️ 见面日已过') : '✈️ 设置见面日') + '</div>' +
      '</div></div>';
    h += '<div class="clocks mt10">' +
      '<div class="clock' + (myNight ? ' night' : '') + '"><div class="row">' + avatarHtml(S.id.avatar, 'sm') +
      '<div class="grow"><div class="small">我' + (S.city ? ' · ' + esc(S.city) : '') + '</div></div></div>' +
      '<div class="t" id="myClock">--:--:--</div><div class="small" id="myDate"></div></div>' +
      '<div class="clock' + (pNight ? ' night' : '') + '"><div class="row">' + avatarHtml(pp && pp.avatar, 'sm') +
      '<div class="grow"><div class="small">' + esc(pName) + (pp && pp.city ? ' · ' + esc(pp.city) : '') + '</div></div></div>' +
      '<div class="t" id="partnerClock">--:--:--</div><div class="small" id="partnerDate"></div></div>' +
      '</div>';
    h += '<div class="card click" data-act="open-modal" data-arg="status"><div class="row">' + avatarHtml(pp && pp.avatar) +
      '<div class="grow"><div style="font-weight:800;font-size:15px">' + esc(pName) + '</div>' +
      '<div class="small">' + (pp ? (pOnline ? '在线 · ' + pStat.emoji + ' ' + esc(pStat.label) : '不在线 · 上次状态 ' + pStat.emoji + ' ' + esc(pStat.label)) : '把邀请码发给 TA，绑定后就能看到对方的状态') + '</div></div>' +
      '<span class="chip tap">' + myStat.emoji + ' 我的状态</span></div>' +
      (pp && pp.signature ? '<div class="muted mt6">「' + esc(pp.signature) + '」</div>' : '') + '</div>';
    var quick = [
      ['💗', '想你', '点一下告诉 TA', 'poke', ''],
      ['✅', iChecked ? '已签到' : '签到', pChecked ? 'TA 也签了' : '今天也想你', 'checkin', ''],
      ['💬', '留言', (st.messages || []).length + ' 条', 'open-chat', ''],
      ['🎬', '一起看片', (st.filmRoom && st.filmRoom.active) ? '观影中' : '马上开播', 'tab', '2'],
      ['📸', '照片墙', (st.photos || []).length + ' 张', 'tab', '3'],
      ['📍', '足迹', S.city || '共享位置', 'tab', '1']
    ];
    h += '<div class="quick mt10">' + quick.map(function (q) {
      return '<div class="q" data-act="' + q[3] + '"' + (q[4] ? ' data-arg="' + q[4] + '"' : '') + '>' +
        '<div class="ic">' + q[0] + '</div><div class="nm">' + q[1] + '</div><div class="ds">' + esc(q[2]) + '</div></div>';
    }).join('') + '</div>';
    h += '<div class="row wrap mt6" style="justify-content:center">' +
      '<button class="chip tap" data-act="send-touch" data-arg="headpat">摸摸头</button>' +
      '<button class="chip tap" data-act="send-touch" data-arg="hug">抱抱</button>' +
      '<button class="chip tap" data-act="send-touch" data-arg="heart">爱心</button>' +
      '</div>';
    if (msgs.length) {
      h += '<div class="card click" data-act="open-chat"><div class="sec">💬 最近的话 <span class="grow"></span><span class="small">查看全部 ›</span></div>' +
        msgs.map(function (m) {
          return '<div class="row" style="padding:3px 0"><span class="chip' + (m.from === S.id.userId ? '' : ' sec') + '">' + esc(nickOf(m.from)) + '</span>' +
            '<div class="small grow" style="color:var(--text)">' + esc(msgPreview(m)) + '</div>' +
            '<div class="small">' + esc(C.relTime(m.ts)) + '</div></div>';
        }).join('') + '</div>';
    }
    return h;
  }

  /* ---------- 足迹地图：高德瓦片 + WGS84→GCJ02 纠偏（纯前端拼 3×3 张瓦片） ---------- */
  function _tLat(x, y) {
    var r = -100 + 2 * x + 3 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
    r += (20 * Math.sin(6 * x * Math.PI) + 20 * Math.sin(2 * x * Math.PI)) * 2 / 3;
    r += (20 * Math.sin(y * Math.PI) + 40 * Math.sin(y / 3 * Math.PI)) * 2 / 3;
    r += (160 * Math.sin(y / 12 * Math.PI) + 320 * Math.sin(y * Math.PI / 30)) * 2 / 3;
    return r;
  }
  function _tLon(x, y) {
    var r = 300 + x + 2 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
    r += (20 * Math.sin(6 * x * Math.PI) + 20 * Math.sin(2 * x * Math.PI)) * 2 / 3;
    r += (20 * Math.sin(x * Math.PI) + 40 * Math.sin(x / 3 * Math.PI)) * 2 / 3;
    r += (150 * Math.sin(x / 12 * Math.PI) + 300 * Math.sin(x / 30 * Math.PI)) * 2 / 3;
    return r;
  }
  function wgsToGcj(lat, lon) {
    if (lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271) return { lat: lat, lon: lon };
    var a = 6378245.0, ee = 0.006693421622965943;
    var dLat = _tLat(lon - 105.0, lat - 35.0), dLon = _tLon(lon - 105.0, lat - 35.0);
    var radLat = lat / 180.0 * Math.PI, magic = Math.sin(radLat);
    magic = 1 - ee * magic * magic;
    var sqrtMagic = Math.sqrt(magic);
    dLat = (dLat * 180.0) / ((a * (1 - ee)) / (magic * sqrtMagic) * Math.PI);
    dLon = (dLon * 180.0) / (a / sqrtMagic * Math.cos(radLat) * Math.PI);
    return { lat: lat + dLat, lon: lon + dLon };
  }
  function mapPoints() {
    var pts = [];
    var mine = activeLocation(S.id.userId);
    var theirs = S.space.partnerId ? activeLocation(S.space.partnerId) : null;
    if (mine) pts.push({ lat: mine.point.lat, lon: mine.point.lon, who: 'me' });
    if (theirs) pts.push({ lat: theirs.point.lat, lon: theirs.point.lon, who: 'ta' });
    return pts;
  }
  function defaultMapZoom() {
    var pts = mapPoints();
    if (pts.length < 2) return 12;
    var d = C.haversineKm(pts[0].lat, pts[0].lon, pts[1].lat, pts[1].lon);
    if (d < 2) return 14;
    if (d < 15) return 12;
    if (d < 80) return 10;
    if (d < 400) return 8;
    if (d < 2000) return 6;
    return 4;
  }
  function mapHtml() {
    var pts = mapPoints();
    if (!pts.length) return '';
    var z = Math.max(3, Math.min(17, S.mapZoom || defaultMapZoom()));
    var cLat = 0, cLon = 0;
    pts.forEach(function (p) { cLat += p.lat; cLon += p.lon; });
    cLat /= pts.length; cLon /= pts.length;
    var c = wgsToGcj(cLat, cLon);
    var n = Math.pow(2, z);
    var gx = (c.lon + 180) / 360 * n;
    var latRad = c.lat * Math.PI / 180;
    var gy = (1 - Math.log(Math.tan(latRad) + 1 / Math.cos(latRad)) / Math.PI) / 2 * n;
    var fx = Math.floor(gx), fy = Math.floor(gy);
    var tiles = '';
    for (var dx = -1; dx <= 1; dx++) {
      for (var dy = -1; dy <= 1; dy++) {
        var tx = fx + dx, ty = fy + dy;
        if (tx < 0 || tx >= n || ty < 0 || ty >= n) continue;
        var srv = 1 + ((tx + ty + 400) % 4);
        var url = 'https://webrd0' + srv + '.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=' + tx + '&y=' + ty + '&z=' + z;
        tiles += '<img class="mtile" loading="lazy" src="' + url + '" style="left:' + ((dx + 1) * 256) + 'px;top:' + ((dy + 1) * 256) + 'px" alt="">';
      }
    }
    var cxPx = 256 + (gx - fx) * 256, cyPx = 256 + (gy - fy) * 256;
    var marks = pts.map(function (p) {
      var g = wgsToGcj(p.lat, p.lon);
      var px = ((g.lon + 180) / 360 * n - fx + 1) * 256;
      var rr = g.lat * Math.PI / 180;
      var py = ((1 - Math.log(Math.tan(rr) + 1 / Math.cos(rr)) / Math.PI) / 2 * n - fy + 1) * 256;
      var uid = p.who === 'me' ? S.id.userId : S.space.partnerId;
      var pr = profileOf(uid) || {};
      var emo = (pr.avatar && C.AVATAR_EMOJI[pr.avatar]) || (p.who === 'me' ? '🐰' : '🐱');
      return '<div class="mpin ' + p.who + '" style="left:' + px.toFixed(1) + 'px;top:' + py.toFixed(1) + 'px"><span>' + emo + '</span><i></i></div>';
    }).join('');
    return '<div class="map-box">' +
      '<div class="map-canvas" style="--cx:' + cxPx.toFixed(1) + 'px;--cy:' + cyPx.toFixed(1) + 'px">' + tiles + marks + '</div>' +
      '<div class="map-ctl">' +
      '<button class="map-btn" data-act="map-in" aria-label="放大">＋</button>' +
      '<button class="map-btn" data-act="map-out" aria-label="缩小">－</button>' +
      '</div>' +
      '<div class="map-credit">高德地图 · ' + z + ' 级</div>' +
      '</div>';
  }

  function footprintTabHtml() {
    var st = S.state, pid = S.space.partnerId;
    var pp = partnerOf();
    var pName = pp ? (pp.nickname || 'TA') : 'TA';
    var mine = activeLocation(S.id.userId);
    var theirs = pid ? activeLocation(pid) : null;
    var h = '';
    h += '<div class="card"><div class="sec">📍 我的位置</div>';
    if (mine) {
      h += '<div class="row"><div class="grow"><div style="font-weight:800">' + esc(mine.point.city || S.city || '已共享') + '</div>' +
        '<div class="small">' + esc(mine.point.lat.toFixed(4) + ', ' + mine.point.lon.toFixed(4)) + ' · 更新于 ' + esc(C.relTime(mine.updatedAt)) + '</div></div>' +
        weatherLine(mine.point.lat, mine.point.lon) + '</div>' +
        '<div class="row wrap mt10"><button class="btn sm ghost" data-act="share-loc">🔄 更新位置</button>' +
        '<button class="btn sm plain" data-act="stop-loc">停止共享</button>' +
        '<button class="btn sm plain" data-act="add-place">⭐ 收藏此地点</button></div>';
    } else {
      h += '<div class="muted">还没有共享位置。点下面按钮并允许浏览器定位，就会把位置告诉 TA（一次共享 24 小时有效，可随时停止）。</div>' +
        '<div class="mt10"><button class="btn" data-act="share-loc">📍 分享我的位置</button></div>';
    }
    h += '</div>';
    h += '<div class="card"><div class="sec">💗 ' + esc(pName) + ' 的位置</div>';
    if (!pid) {
      h += '<div class="muted">还没有绑定另一半，绑定后才能看到 TA 的位置。</div>';
    } else if (theirs) {
      var dist = mine ? C.haversineKm(mine.point.lat, mine.point.lon, theirs.point.lat, theirs.point.lon) : null;
      h += '<div class="row"><div class="grow"><div style="font-weight:800">' + esc(theirs.point.city || (pp && pp.city) || 'TA 的位置') + '</div>' +
        '<div class="small">' + esc(theirs.point.lat.toFixed(4) + ', ' + theirs.point.lon.toFixed(4)) + ' · 更新于 ' + esc(C.relTime(theirs.updatedAt)) + '</div></div>' +
        weatherLine(theirs.point.lat, theirs.point.lon) + '</div>';
      if (dist != null) {
        h += '<div class="hero mt10" style="padding:14px"><div class="small" style="opacity:.9">我们现在的距离</div>' +
          '<div class="days" style="font-size:34px">' + (dist < 1 ? Math.round(dist * 1000) + ' 米' : dist.toFixed(1) + ' 公里') + '</div>' +
          '<div class="small" style="opacity:.9">' + (dist < 1 ? '就在身边呀 🥰' : '每一公里都在想你呢') + '</div></div>';
      }
      h += '<div class="small mt6">位置由对方主动共享，只有你们两个人能看到并解密。</div>';
    } else {
      h += '<div class="muted">TA 还没有共享位置（或已过期）。让对方在「足迹」里点一下「分享我的位置」就能看到啦。</div>';
    }
    h += '</div>';
    if (mapPoints().length) {
      h += '<div class="card"><div class="sec">🗺️ 我们的地图 <span class="grow"></span><button class="chip tap" data-act="share-loc">📍 更新位置</button></div>' +
        mapHtml() +
        '<div class="small mt6">用右下角 ＋ / － 缩放；瓦片来自高德地图（WGS-84 已做 GCJ-02 纠偏），只有你们两个人能看到这些位置。</div></div>';
    }
    var places = (st.places || []).slice().sort(function (a, b) { return (b.ts || 0) - (a.ts || 0); });
    h += '<div class="card"><div class="sec">⭐ 我们的地点 <span class="grow"></span><button class="chip tap" data-act="add-place">＋ 收藏</button></div>';
    h += places.length ? places.map(function (p) {
      return '<div class="row" style="padding:6px 0"><div class="grow">' +
        '<div style="font-weight:700;font-size:13px">' + esc(p.name) + '</div>' +
        '<div class="small">' + esc(p.category || '') + (p.date ? ' · ' + esc(p.date) : '') + (p.note ? ' · ' + esc(p.note) : '') + '</div></div>' +
        '<span class="chip gray" data-act="del-place" data-arg="' + esc(p.id) + '">删除</span></div>';
    }).join('') : '<div class="muted">还没有收藏地点。去过的地方点「＋ 收藏」记下来吧～</div>';
    h += '</div>';
    return h;
  }

  function currentSec() {
    var v = $('filmVideo');
    if (v && isFinite(v.currentTime)) return v.currentTime;
    var r = S.state.filmRoom;
    return Math.max(0, filmPosMs(r, Date.now())) / 1000;
  }
  function filmStatusText() {
    var r = S.state.filmRoom;
    if (!r || !r.active) return '';
    var who = r.actor === S.id.userId ? '我' : nickOf(r.actor);
    var s = (r.playing ? '▶︎ ' + who + ' 正在播放' : '⏸︎ 已暂停') + ' · ' + (r.speed || 1) + 'x';
    if ((r.endedBy || []).some(function (u) { return u !== S.id.userId; }) && (r.endedBy || []).indexOf(S.id.userId) < 0) s = '✅ TA 已看完，等你 · ' + s;
    if (!S.partnerOnline) s += ' · TA 不在线';
    return s;
  }
  function cinemaLandingHtml() {
    var hist = (S.state.filmHistory || []).slice().reverse().slice(0, 8);
    var h = '<div class="card"><div class="sec">🎬 一起看（网页版）</div>' +
      '<label class="fld">视频直链（mp4 / webm / m3u8）</label>' +
      '<input id="filmUrl" placeholder="https://example.com/movie.mp4">' +
      '<div class="mt10"><button class="btn" data-act="film-start-url">▶️ 开始一起看</button></div>' +
      '<div class="small mt6">点开始后 TA 会收到「电影开始啦」提醒；进度 / 暂停 / 倍速双方同步，谁都能控制。需要是能直接播放的视频直链。</div></div>' +
      '<div class="card"><div class="sec">💻 本地视频（边播边传）</div>' +
      '<input type="file" id="localVideo" accept="video/*" class="hidden">' +
      '<button class="btn ghost" data-act="pick-local-video">🎞️ 选择手机里的视频，一起看</button>' +
      '<div class="small mt6">选好的视频立刻就能看，同时按 96KB 分片加密实时传给 TA；对方收完会自动接到同一进度，暂停 / 拖动 / 倍速双方同步。建议 300MB 以内（免费节点带宽有限）。</div></div>' +
      '<div class="card"><div class="sec">📺 B 站视频</div>' +
      '<input id="filmBili" placeholder="粘贴 B 站视频链接或 BV 号，例如 BV1JJ4m1J74S">' +
      '<div class="mt10"><button class="btn ghost" data-act="film-start-bili">🅱️ 嵌入 B 站播放</button></div>' +
      '<div class="small mt6">网页版只能嵌入播放（读不到 B 站播放器进度，所以不能同步控制）；b23.tv 短链请用 App 解析，App 支持同步播放 B 站视频 🎬</div></div>';
    if (hist.length) {
      h += '<div class="card"><div class="sec">🕰️ 一起看过的</div>' + hist.map(function (f) {
        return '<div class="list-row"><span class="ic">🎞️</span><div class="grow">' +
          '<div style="font-weight:700;font-size:13px">' + esc(f.title || '视频') + '</div>' +
          '<div class="small">' + esc(f.date || '') + ' · ' + esc(nickOf(f.from)) + '</div></div>' +
          '<button class="chip tap" data-act="film-card" data-arg="' + esc(f.id || '') + '">🎴 纪念卡</button></div>';
      }).join('') + '</div>';
    }
    return h;
  }
  function cinemaTabHtml() {
    var r = S.state.filmRoom;
    if (r && r.active) return cinemaRoomHtml();
    return cinemaLandingHtml();
  }
  function cinemaRoomHtml() {
    var r = S.state.filmRoom;
    var name = nickOf(S.space.partnerId);
    return '<div class="topbar">' +
      '<button class="round-btn" data-act="film-leave">🔙</button>' +
      '<div class="grow"><div class="title" style="font-size:15px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis">' + esc(r.title || '一起看') + '</div>' +
      '<div class="sub" id="filmStatus">' + esc(filmStatusText()) + '</div></div>' +
      '<button class="round-btn" data-act="hard-refresh" title="刷新页面">🔄</button>' +
      '<button class="round-btn" data-act="film-full">⛶</button></div>' +
      '<div class="video-box"><div id="videoSlot" style="position:absolute;inset:0"></div>' +
      '<div class="danmaku" id="danmakuLayer"></div>' +
      (S.filmErr ? '<div class="video-overlay">' + esc(S.filmErr) + '</div>' : '') +
      '<div class="video-overlay hidden" id="bufOverlay" style="background:rgba(26,20,40,.5)">⏳ ' + esc(name) + ' 正在缓冲…</div>' +
      (r.kind === 'local' && r.videoOwner !== S.id.userId && !S.vidUrls[r.videoId] ? '<div class="video-overlay" id="vidStatus">📡 正在实时接收本地视频 ' + Math.round((S.blobProgress[r.videoId] || 0) * 100) + '%…<br>收完会自动接到同一进度播放</div>' : '') +
      filmEndHtml(false) +
      '</div>' +
      '<div class="dm-bar mt10"><input id="filmChatInput" placeholder="写句话，飘成弹幕上屏…" value="' + esc(S.filmDraft || '') + '" maxlength="40">' +
      '<button class="btn sm" data-act="send-danmaku">发弹幕</button></div>' +
      '<div class="row wrap mt6" style="justify-content:center">' +
      ['哈哈哈哈', '太好看了', '注意这里', '泪目了', '好甜💗', '磕到了'].map(function (q) {
        return '<span class="chip tap" data-act="quick-danmaku" data-arg="' + esc(q) + '">' + esc(q) + '</span>';
      }).join('') + '</div>' +
      '<div class="card tight mt10"><div class="row">' +
      '<button class="round-btn" data-act="film-play" id="filmPlayBtn">' + (r.playing ? '⏸️' : '▶️') + '</button>' +
      '<button class="round-btn" data-act="film-back">⏪</button>' +
      '<button class="round-btn" data-act="film-fwd">⏩</button>' +
      '<div class="grow"><input type="range" id="filmRange" min="0" max="' + Math.max(1, Math.round(S.durSec || 1)) + '" value="0" step="1">' +
      '<div class="small" id="filmTime">0:00 / ' + fmtTime(S.durSec || 0) + '</div></div>' +
      '<button class="chip sec tap" data-act="film-speed" id="filmSpeedBtn">' + (r.speed || 1) + 'x</button>' +
      '</div>' +
      (r.kind === 'bili' ? '<div class="small mt10">💡 网页里的 B 站播放器只能你手动点播放；想要「一点开始、对方实时同步」，请用 Android App 🎬</div>' : '') +
      (r.kind === 'local' ? '<div class="small mt10" id="vidSendStatus">' + (r.videoOwner === S.id.userId ? '📤 正在边播边加密传给 TA…' : (S.vidUrls[r.videoId] ? '✅ 本地视频已接收，进度与 TA 同步中' : '📡 正在实时接收 TA 的本地视频…')) + '</div>' : '') +
      '</div>' +
      '<div class="card"><div class="sec">💬 一起吐槽（弹幕）<span class="grow"></span><button class="chip tap" data-act="refresh">🔄 同步一下</button></div>' +
      '<div class="chat-wrap" id="danChat" style="max-height:180px;overflow-y:auto">' + danChatHtml() + '</div></div>' +
      '<div class="row wrap mt10" style="justify-content:center">' +
      '<button class="btn sm ghost" data-act="poke">💗 想你</button>' +
      '<button class="btn sm ghost" data-act="hard-refresh">🔄 刷新页面</button>' +
      '<button class="btn sm ghost" data-act="film-leave">结束观影</button></div>' +
      '<div class="row wrap mt6" style="justify-content:center">' +
      '<button class="btn sm ghost" data-act="call-cam">📷 摄像头</button>' +
      '<button class="btn sm ghost" data-act="call-mic">🎙 麦克风</button>' +
      (CALL.active ? '<button class="btn sm" data-act="call-hangup">⛔ 挂断通话</button>' : '') +
      '</div>';
  }
  function cinemaFullHtml() {
    var r = S.state.filmRoom;
    var hide = S.ctrlVisible ? '' : ' hide';
    return '<div class="film-full" id="filmFull">' +
      '<div id="videoSlot" style="position:absolute;inset:0"></div>' +
      '<div class="danmaku" id="danmakuLayer"></div>' +
      (S.filmErr ? '<div class="video-overlay" style="position:absolute;inset:0">' + esc(S.filmErr) + '</div>' : '') +
      filmEndHtml(true) +
      '<div class="film-top' + hide + '" id="filmTop">' +
      '<button class="round-btn" data-act="film-exit-full">↙</button>' +
      '<div class="grow" style="color:#fff;font-size:13px;font-weight:800;text-shadow:0 1px 4px rgba(0,0,0,.6);white-space:nowrap;overflow:hidden;text-overflow:ellipsis">' + esc(r.title || '一起看') + '</div>' +
      '<button class="round-btn" data-act="film-leave">✖</button></div>' +
      '<div class="film-ctrl' + hide + '" id="filmCtrl"><div class="bar">' +
      '<input type="range" id="filmRange" min="0" max="' + Math.max(1, Math.round(S.durSec || 1)) + '" value="0" step="1">' +
      '<div class="row" style="color:#fff;margin-top:8px">' +
      '<button class="round-btn" data-act="film-play" id="filmPlayBtn">' + (r.playing ? '⏸️' : '▶️') + '</button>' +
      '<button class="round-btn" data-act="film-back">⏪</button>' +
      '<button class="round-btn" data-act="film-fwd">⏩</button>' +
      '<div class="small grow" id="filmTime" style="color:#fff">0:00 / ' + fmtTime(S.durSec || 0) + '</div>' +
      '<button class="chip acc tap" data-act="film-speed" id="filmSpeedBtn">' + (r.speed || 1) + 'x</button>' +
      '</div>' +
      '<div class="dm-bar mt10"><input id="filmChatInputFs" placeholder="写句话，飘成弹幕上屏…" value="' + esc(S.filmDraft || '') + '" maxlength="40">' +
      '<button class="btn sm" data-act="send-danmaku">发弹幕</button></div>' +
      '<div class="row wrap mt6" style="justify-content:center">' +
      '<button class="btn sm ghost" data-act="call-cam">📷 摄像头</button>' +
      '<button class="btn sm ghost" data-act="call-mic">🎙 麦克风</button>' +
      (CALL.active ? '<button class="btn sm" data-act="call-hangup">⛔ 挂断</button>' : '') +
      '</div>' +
      '</div></div>' +
      '<div class="small" id="filmStatus" style="display:none"></div>' +
      '<div class="small" id="bufOverlay" style="display:none"></div>' +
      '</div>';
  }

  /* ---------- 照片树：参考圣诞树网站的悬挂摆放算法（六层手绘树 + 挂饰自动找空位、互不遮挡） ---------- */
  var TREE_W = 640, TREE_H = 800, GOLDEN = 0.6180339887498949;
  var TREE_TIERS = [
    { top: 121.6, bottom: 160.2, left: 286.9, right: 368.3 },
    { top: 186.4, bottom: 232.0, left: 233.1, right: 411.1 },
    { top: 258.2, bottom: 303.7, left: 193.0, right: 445.6 },
    { top: 332.7, bottom: 387.9, left: 150.3, right: 484.2 },
    { top: 429.3, bottom: 492.8, left: 97.8, right: 538.0 },
    { top: 527.3, bottom: 605.9, left: 52.3, right: 579.4 }
  ];
  var TIER_SLOT_COUNTS = [1, 2, 3, 5, 7, 9];
  function fractN(n) { return n - Math.floor(n); }
  var HAND_SLOTS = (function () {
    var slots = [];
    TREE_TIERS.forEach(function (tier, ti) {
      var count = TIER_SLOT_COUNTS[ti];
      for (var i = 0; i < count; i++) {
        var f;
        if (count === 1) f = 0.5;
        else if (count === 2) f = i === 0 ? 0.22 : 0.78;
        else if (count === 3) f = [0.16, 0.5, 0.84][i];
        else f = 0.06 + (0.88 * i) / (count - 1);
        var jx = (((i * 13 + ti * 7) % 5) - 2) * 0.9;
        var jy = (i * 11 + ti * 5) % 9;
        slots.push({ x: tier.left + (tier.right - tier.left) * f + jx, y: tier.bottom + jy - 2 });
      }
    });
    return slots;
  })();
  function extraSlot(i) {
    var extra = i - HAND_SLOTS.length;
    var ti = extra % TREE_TIERS.length;
    var wave = Math.floor(extra / TREE_TIERS.length);
    var tier = TREE_TIERS[ti];
    var fx = fractN(0.5 + (wave + 1) * GOLDEN + ti * 0.173);
    var margin = 0.045;
    var x = tier.left + (tier.right - tier.left) * (margin + (1 - margin * 2) * fx);
    var row = wave % 8;
    var sub = Math.floor(wave / 8);
    var jitter = ((i * 37) % 5) - 2;
    var y = tier.bottom + 9 + row * 5.6 + Math.min(sub, 12) * 1.8 + (jitter + 2) * 0.35;
    return { x: x, y: y };
  }
  function slotOf(index) { return index < HAND_SLOTS.length ? HAND_SLOTS[index] : extraSlot(index); }

  var TREE_MAX_BOTTOM = TREE_H * 0.88;
  var STRING_INSET = 0.12;
  var BOX_GAP = 3;
  // 盒子尺寸按「吊绳 + 相片卡」实际像素比例换算到 640 单位坐标（卡片只有图片，接近正方形）
  var ORN_BOX = { w: TREE_W * 0.135, h: TREE_W * 0.135 * 1.16 };
  var TREE_CANDIDATES = (function () {
    var list = [], seen = {};
    function push(x, y) {
      var key = Math.round(x * 2) + ':' + Math.round(y * 2);
      if (seen[key]) return;
      seen[key] = 1;
      list.push({ x: x, y: y });
    }
    HAND_SLOTS.forEach(function (s) { push(s.x, s.y); });
    for (var i = HAND_SLOTS.length; i < HAND_SLOTS.length + 110; i++) { var g = extraSlot(i); push(g.x, g.y); }
    var step = 14;
    TREE_TIERS.forEach(function (tier) {
      var left = tier.left + 22, right = tier.right - 22;
      var yLimit = Math.min(tier.bottom + 120, TREE_MAX_BOTTOM - ORN_BOX.h);
      for (var y = tier.top + 12; y <= yLimit; y += step) {
        for (var x = left; x <= right + 0.01; x += step) push(x, y);
      }
    });
    return list;
  })();
  var candOrderCache = {}, candOrderCount = 0;
  function candidateOrder(nx, ny) {
    var key = Math.round(nx * 2) + ':' + Math.round(ny * 2);
    if (candOrderCache[key]) return candOrderCache[key];
    var scored = TREE_CANDIDATES.map(function (c, idx) {
      return { i: idx, s: Math.abs(c.x - nx) + Math.abs(c.y - ny) * 1.3 };
    });
    scored.sort(function (a, b) { return a.s - b.s; });
    var order = scored.map(function (o) { return o.i; });
    if (candOrderCount > 240) { candOrderCache = {}; candOrderCount = 0; }
    candOrderCache[key] = order;
    candOrderCount++;
    return order;
  }
  function boxOverlap(a, b) { return !(a.x1 + BOX_GAP <= b.x0 || b.x1 + BOX_GAP <= a.x0 || a.y1 + BOX_GAP <= b.y0 || b.y1 + BOX_GAP <= a.y0); }
  function overlapRatio(a, b, area) {
    var w = Math.min(a.x1, b.x1) - Math.max(a.x0, b.x0);
    var h = Math.min(a.y1, b.y1) - Math.max(a.y0, b.y0);
    if (w <= 0 || h <= 0) return 0;
    return (w * h) / area;
  }
  function findTreeSpot(nominal, scale, tolerance, placed) {
    var w = ORN_BOX.w * scale, h = ORN_BOX.h * scale;
    var area = Math.max(1, w * h * (1 - STRING_INSET));
    var order = candidateOrder(nominal.x, nominal.y);
    var fallback = null;
    for (var k = 0; k < order.length; k++) {
      var c = TREE_CANDIDATES[order[k]];
      var box = { x0: c.x - w / 2, x1: c.x + w / 2, y0: c.y + h * STRING_INSET, y1: c.y + h };
      if (box.x0 < 2 || box.x1 > TREE_W - 2 || box.y1 > TREE_MAX_BOTTOM || box.y0 < 110) continue;
      var worst = 0, bad = false;
      for (var i = 0; i < placed.length; i++) {
        if (!boxOverlap(box, placed[i])) continue;
        if (tolerance <= 0) { bad = true; break; }
        worst = Math.max(worst, overlapRatio(box, placed[i], area));
        if (worst > tolerance) { bad = true; break; }
      }
      if (bad) continue;
      if (worst === 0) return { x: c.x, y: c.y, box: box };
      if (!fallback) fallback = { x: c.x, y: c.y, box: box };
    }
    return fallback;
  }
  var TREE_ATTEMPTS = (function () {
    var arr = [];
    for (var s = 1; s >= 0.4 - 1e-9; s -= 0.06) arr.push({ scale: Math.round(s * 100) / 100, tol: 0 });
    return arr.concat([{ scale: 0.5, tol: 0.08 }, { scale: 0.42, tol: 0.14 }, { scale: 0.36, tol: 0.2 }, { scale: 0.32, tol: 0.35 }]);
  })();
  function layoutTreeSlots(count) {
    if (!count) return { scale: 1, spots: [] };
    for (var a = 0; a < TREE_ATTEMPTS.length; a++) {
      var at = TREE_ATTEMPTS[a];
      var placed = [], spots = [], ok = true;
      for (var i = 0; i < count; i++) {
        var nom = slotOf(i);
        var spot = findTreeSpot(nom, at.scale, at.tol, placed);
        if (!spot) { ok = false; break; }
        placed.push(spot.box);
        spots.push({ x: spot.x / TREE_W * 100, y: spot.y / TREE_H * 100 });
      }
      if (ok) return { scale: at.scale, spots: spots };
    }
    var spots2 = [];
    for (var j = 0; j < count; j++) {
      var g = slotOf(j);
      spots2.push({ x: g.x / TREE_W * 100, y: g.y / TREE_H * 100 });
    }
    return { scale: 0.42, spots: spots2 };
  }
  var treeLayoutCache = { key: '', value: null };
  function photoTreeLayout(photos) {
    var key = photos.length + '|' + photos.map(function (p) { return p.id; }).join(',');
    if (treeLayoutCache.key === key) return treeLayoutCache.value;
    var r = layoutTreeSlots(photos.length);
    treeLayoutCache = { key: key, value: r };
    return r;
  }

  function memoriesTabHtml() {
    var st = S.state;
    var photos = (st.photos || []).slice().sort(function (a, b) { return (a.ts || 0) - (b.ts || 0); });
    var annivs = (st.anniversaries || []).slice().sort(function (a, b) { return String(a.date || '').localeCompare(String(b.date || '')); });
    var h = '<input type="file" id="photoInput" accept="image/*" multiple class="hidden">';
    h += '<div class="card"><div class="sec">🌲 我们的照片树 <span class="grow"></span><button class="chip tap" data-act="pick-photos">＋ 挂一张照片</button></div>';
    if (photos.length) {
      var shown = photos.slice(-40);
      var lay = photoTreeLayout(shown);
      var nodes = shown.map(function (p, i) {
        var spot = lay.spots[i] || { x: 50, y: 40 };
        var u = S.urlCache[p.id];
        var pr = S.blobProgress[p.id];
        var tip = u ? '' : (pr != null ? Math.round(pr * 100) + '%' : '…');
        var delay = ((i * 0.37) % 3.4).toFixed(2);
        return '<div class="orn-node" data-act="photo-open" data-arg="' + esc(p.id) + '" style="left:' +
          spot.x.toFixed(2) + '%;top:' + spot.y.toFixed(2) + '%;--s:' + lay.scale + '">' +
          '<div class="orn-scale"><div class="orn-swing" style="animation-delay:-' + delay + 's">' +
          '<div class="orn-string"></div>' +
          '<div class="orn-card">' +
          '<div class="orn-ph">' + (u ? '<img src="' + u + '" alt="">' : '<span>' + esc(tip) + '</span>') + '</div>' +
          '</div></div></div></div>';
      }).join('');
      h += '<div class="tree-wrap"><img class="tree-art" src="hand-tree.webp" alt="照片树" draggable="false">' +
        '<div class="orn-layer">' + nodes + '</div></div>' +
        '<div class="small mt6" style="text-align:center">🌲 已挂 ' + photos.length + ' 张' +
        (photos.length > shown.length ? '（树上是最近的 ' + shown.length + ' 张，更早的在下面时间轴里）' : '') +
        ' · 摆放算法会自动找空位，互不遮挡（点照片看大图）</div>';
    } else {
      h += '<div class="tree-wrap"><img class="tree-art" src="hand-tree.webp" alt="照片树" draggable="false"></div>' +
        '<div class="muted" style="text-align:center">照片树还光秃秃的～ 点右上角「＋ 挂一张照片」，照片会压缩后加密传给 TA，两个人的树同步长满 💞</div>';
    }
    h += '</div>';
    h += '<div class="card"><div class="sec">🎂 纪念日 <span class="grow"></span><button class="chip tap" data-act="open-modal" data-arg="anniv">＋ 添加</button></div>';
    h += annivs.length ? annivs.map(function (a) {
      var info = '';
      if (a.yearly === false) {
        var dd = C.daysUntil(a.date);
        info = dd == null ? '' : (dd >= 0 ? '还有 ' + dd + ' 天' : '已过 ' + (-dd) + ' 天');
      } else {
        var x = C.nextAnniversary(a.date);
        info = x ? (x.days === 0 ? '就是今天 🎉' : x.days + ' 天后 · 第 ' + x.nth + ' 次') : '';
      }
      return '<div class="row" style="padding:6px 0"><span class="ic">🎊</span><div class="grow">' +
        '<div style="font-weight:700;font-size:13px">' + esc(a.title) + '</div>' +
        '<div class="small">' + esc(a.date) + (info ? ' · ' + esc(info) : '') + '</div></div>' +
        '<span class="chip gray" data-act="del-anniv" data-arg="' + esc(a.id) + '">删除</span></div>';
    }).join('') : '<div class="muted">添加属于你们的纪念日，首页会显示最近的倒计时。</div>';
    h += '</div>';
    h += '<div class="card"><div class="sec">🕰️ 我们的时间轴</div>' + timelineHtml() + '</div>';
    return h;
  }
  function timelineHtml() {
    var st = S.state;
    var items = [];
    if (st.meta && st.meta.togetherSince && C.parseDate(st.meta.togetherSince)) {
      items.push({ ts: C.parseDate(st.meta.togetherSince).getTime(), icon: '💞', title: '我们在一起啦', sub: st.meta.togetherSince });
    }
    (st.events || []).forEach(function (e) { items.push({ ts: e.ts || 0, icon: '✨', title: e.title || '小事件', sub: e.note || '' }); });
    (st.photos || []).forEach(function (p) { items.push({ ts: p.ts || 0, icon: '📸', title: p.title || '一张照片', sub: p.takenDate || '' }); });
    (st.filmHistory || []).forEach(function (f) { items.push({ ts: f.ts || 0, icon: '🎬', title: '一起看了《' + (f.title || '视频') + '》', sub: f.date || '' }); });
    (st.checkins || []).slice(-14).forEach(function (c) { items.push({ ts: c.ts || 0, icon: '✅', title: nickOf(c.userId) + ' 签到', sub: c.date || '' }); });
    items.sort(function (a, b) { return (b.ts || 0) - (a.ts || 0); });
    items = items.slice(0, 20);
    if (!items.length) return '<div class="muted">还没有记录。</div>';
    return items.map(function (it) {
      return '<div class="tl-item"><div class="tl-dot">' + it.icon + '</div><div class="tl-card">' +
        '<div style="font-weight:700;font-size:13px">' + esc(it.title) + '</div>' +
        '<div class="small">' + esc(it.sub || (it.ts ? C.fmtDateTime(it.ts) : '')) + '</div></div></div>';
    }).join('');
  }

  /** 「我们」页里的账号卡片：升级 / 显示账号 / 改密码 */
  function accountCardHtml() {
    var a = S.acct || {};
    var h = '<div class="card"><div class="sec">🪪 我的账号</div>';
    if (!a.account) {
      if (!S.acctUpgrading) {
        h += '<div class="muted">还没有专属账号。升级后换手机 / 清缓存 / 在电脑上登录，都能用「OS- 账号 + 密码」找回整个世界（照片、留言、观影记录都在）。</div>' +
          '<div class="row wrap mt10"><button class="btn sm" data-act="acct-upgrade-open">升级我的账号（只设一次密码）</button></div>';
      } else {
        var acc = S.acctGen || C.genAccount();
        S.acctGen = acc;
        h += '<div class="small">你的账号</div>' +
          '<div class="acct-no" id="acct-no">' + esc(acc) + '</div>' +
          '<div class="row wrap mt6"><button class="btn sm ghost" data-act="copy-acct">复制账号</button></div>' +
          '<label class="fld">设置密码（至少 8 位）</label><input id="acct-pw" type="password" maxlength="64" placeholder="密码">' +
          '<label class="fld">再输一次密码</label><input id="acct-pw2" type="password" maxlength="64" placeholder="再输一次">' +
          '<div class="small mt6" id="acct-hint">' + esc(C.passwordHint(S.acctDraftPw || '')) + '</div>' +
          '<div class="row wrap mt10"><button class="btn sm" data-act="acct-upgrade">完成升级</button>' +
          '<button class="btn sm plain" data-act="acct-upgrade-cancel">先不升级</button></div>';
      }
      h += '<div class="small mt6" id="acct-rcbox"></div>';
    } else {
      h += '<div class="row"><div class="grow"><div class="acct-no">' + esc(a.account) + '</div>' +
        '<div class="small mt6">换手机 / 清缓存 / 电脑登录：用这个账号 + 密码就能回到现在的世界。</div></div>' +
        '<button class="btn sm ghost" data-act="copy-acct">复制</button></div>';
      if (S.acctNewRecovery) {
        h += '<div class="card tight mt10" style="background:rgba(123,216,255,.08)">' +
          '<div class="small">🗝 恢复码（只显示这一次）</div>' +
          '<div class="acct-no" style="color:#FFD27A">' + esc(S.acctNewRecovery) + '</div>' +
          '<div class="small mt6">忘记密码时用「账号 + 恢复码」重设；用过一次就换新的，请现在抄下来保存。</div>' +
          '<div class="row wrap mt6"><button class="btn sm ghost" data-act="copy-rc">复制恢复码</button>' +
          '<button class="btn sm plain" data-act="acct-rc-dismiss">我已抄好</button></div></div>';
      }
      if (!S.acctChg) {
        h += '<div class="row wrap mt10"><button class="btn sm ghost" data-act="acct-chg-open">修改密码</button></div>';
      } else {
        h += '<label class="fld">旧密码</label><input id="acct-old" type="password" maxlength="64" placeholder="旧密码">' +
          '<label class="fld">新密码（至少 8 位）</label><input id="acct-newpw" type="password" maxlength="64" placeholder="新密码">' +
          '<div class="row wrap mt10"><button class="btn sm" data-act="acct-chg-save">保存新密码</button>' +
          '<button class="btn sm plain" data-act="acct-chg-cancel">取消</button></div>';
      }
      h += '<div class="small mt6" id="acct-mainmsg"></div>';
    }
    return h + '</div>';
  }

  function usTabHtml() {
    var st = S.state, pid = S.space.partnerId;
    var me = profileOf(S.id.userId) || myProfile();
    var pp = partnerOf();
    var meta = st.meta || {};
    var pName = pp ? (pp.nickname || 'TA') : '尚未绑定';
    var st1 = C.statusOf(me.status || 'online', me.statusText || '');
    var h = '';
    h += '<div class="card"><div class="sec">💗 我们俩</div>' +
      '<div class="row">' + avatarHtml(me.avatar, 'lg') +
      '<div class="grow"><div style="font-weight:900;font-size:16px">' + esc(me.nickname || S.id.nickname || '我') + '</div>' +
      '<div class="small">' + esc(st1.emoji + ' ' + st1.label) + (me.city ? ' · ' + esc(me.city) : '') + '</div></div>' +
      '<button class="chip tap" data-act="open-modal" data-arg="profile">✏️ 编辑</button></div>' +
      (me.signature ? '<div class="muted mt6">「' + esc(me.signature) + '」</div>' : '') +
      '<div class="row mt10" style="justify-content:center;font-size:20px">💞</div>' +
      '<div class="row">' + avatarHtml(pp && pp.avatar, 'lg') +
      '<div class="grow"><div style="font-weight:900;font-size:16px">' + esc(pName) + '</div>' +
      '<div class="small">' + (pp ? ((S.partnerOnline ? '在线' : '不在线') + (pp.city ? ' · ' + esc(pp.city) : '')) : '把邀请码发给 TA 就能在一起啦') + '</div></div>' +
      (pp ? '<span class="chip ok">已绑定</span>' : '') + '</div>' +
      (pp && pp.signature ? '<div class="muted mt6">「' + esc(pp.signature) + '」</div>' : '') + '</div>';
    if (!pid && S.space.inviteActive && S.space.inviteCode) {
      h += '<div class="card"><div class="sec">💌 邀请 TA 进来</div>' +
        '<div class="ticket" style="margin-top:0"><div class="small" style="opacity:.92">把这串邀请码发给 TA</div>' +
        '<div class="invite-code">' + esc(S.space.inviteCode) + '</div>' +
        '<div class="small mt6" id="invCountdown"></div></div>' +
        '<div class="row wrap mt10"><button class="btn sm ghost" data-act="copy-code">复制邀请码</button>' +
        '<button class="btn sm ghost" data-act="copy-invite-link">复制邀请链接</button>' +
        '<button class="btn sm" data-act="share-code">分享给 TA</button></div>' +
        '<div class="row wrap mt10"><button class="btn sm plain" data-act="regen-invite">换一个</button>' +
        '<button class="btn sm plain" data-act="revoke-invite">撤销邀请</button></div></div>';
    }
    if (!pid && S.inviteRequests && S.inviteRequests.length) {
      h += '<div class="card"><div class="sec">📮 绑定申请</div>' + S.inviteRequests.map(function (r) {
        return '<div class="row top" style="padding:6px 0">' + avatarHtml(r.avatar || 'bunny') +
          '<div class="grow"><div style="font-weight:800;font-size:14px">' + esc(r.nickname || 'TA') + '</div>' +
          '<div class="small">' + esc(r.signature || '想加入你的小空间') + '</div></div>' +
          '<button class="btn sm" data-act="approve" data-arg="' + esc(r.userId) + '">同意</button>' +
          '<button class="btn sm plain" data-act="reject" data-arg="' + esc(r.userId) + '">拒绝</button></div>';
      }).join('') + '</div>';
    }
    if (!pid) {
      h += '<div class="card"><div class="sec">💌 情侣绑定 · 还没和 TA 连上</div>' +
        '<div class="muted">现在这个空间只有你自己。两种方式连上 TA：<br>① 把上面的邀请码发给 TA，让 TA 加入你；<br>② 或者你用 TA 的邀请码加入 TA 的空间（会退出当前空间）。</div>' +
        '<div class="row wrap mt10"><button class="btn sm ghost" data-act="join-other">🔑 用 TA 的邀请码加入</button>' +
        '<button class="btn sm plain" data-act="open-modal" data-arg="leave">🚪 退出当前空间</button></div></div>';
    }
    h += '<div class="card"><div class="sec">🏠 我们的空间 <span class="grow"></span><button class="chip tap" data-act="open-modal" data-arg="meta">✏️ 编辑</button></div>' +
      '<div class="muted">' + esc(meta.spaceName || '我们的星河小屋') +
      '<br>在一起：' + esc(meta.togetherSince || '未设置') +
      '<br>' + (meta.nextMeet ? ('下次见面：' + esc(meta.nextMeet)) : '尚未设置见面日') +
      '<br>空间编号：<b style="letter-spacing:.5px">' + esc(S.spaceNo || '计算中…') + '</b>' +
      '<br>空间 ID：' + esc((S.space.spaceId || '').slice(0, 10)) + '…</div></div>';
    h += '<div class="card"><div class="sec">🛠 后台管理登记</div>' +
      '<div class="muted">设置一个「管理口令」后，这个空间会带着编号登记到管理后台（空间密钥用管理口令加密，只有知道口令的人才能看到里面的内容）。想换回端到端只有你们俩知道，清空口令即可。</div>' +
      '<div class="row mt10" style="gap:6px"><input id="adminPwdInput" type="password" placeholder="管理口令（自己和后台都知道的一串字）" value="' + esc(S.adminPwd || '') + '">' +
      '<button class="btn sm" data-act="save-admin-pwd">保存</button></div>' +
      '<div class="small mt6">' + (S.adminPwd
        ? ('✅ 管理口令已设置 · 空间编号 <b>' + esc(S.spaceNo || '…') + '</b> · ' + (S.adminRegAt ? ('已登记（' + esc(C.fmtDateTime(S.adminRegAt)) + '）') : '正在登记…'))
        : '⚠️ 还没设置管理口令：管理后台看不到这个空间的内容') + '</div>' +
      '<div class="small mt6">后台地址：<a href="admin.html" target="_blank" rel="noopener">admin.html</a>（用同一个管理口令进入）</div></div>';
    h += accountCardHtml();
    h += '<div class="card"><div class="sec">🧰 更多</div>' +
      '<div class="list-row" data-act="open-modal" data-arg="status"><span class="ic">💭</span><div class="grow">' +
      '<div style="font-weight:700;font-size:13px">我的状态</div><div class="small">让 TA 知道你正在做什么</div></div><span class="small">›</span></div>' +
      '<div class="list-row" data-act="refresh"><span class="ic">🔄</span><div class="grow">' +
      '<div style="font-weight:700;font-size:13px">同步一下</div><div class="small">重连并立刻重新同步一次（不等自动刷新）</div></div><span class="small">›</span></div>' +
      '<div class="list-row" data-act="hard-refresh"><span class="ic">🆕</span><div class="grow">' +
      '<div style="font-weight:700;font-size:13px">刷新页面（拉最新版本）</div><div class="small">重新加载网页，清掉旧缓存、拿到最新功能和数据</div></div><span class="small">›</span></div>' +
      '<div class="list-row" data-act="export-data"><span class="ic">📦</span><div class="grow">' +
      '<div style="font-weight:700;font-size:13px">导出数据</div><div class="small">把空间内容存成 JSON 文件备份</div></div><span class="small">›</span></div>' +
      (pid ? '<div class="list-row" data-act="open-modal" data-arg="unbind"><span class="ic">💔</span><div class="grow">' +
        '<div style="font-weight:700;font-size:13px">解除绑定</div><div class="small">清空本机数据并离开这个空间（想换到 TA 的空间：先解除绑定再用 TA 的邀请码加入）</div></div><span class="small">›</span></div>' : '') +
      '</div>';
    h += '<div class="card"><div class="sec">📱 关于网页版</div><div class="small">' +
      'OurSpace 网页版 <b>v' + APP_VER + '</b>（PWA）· 与 Android App 数据互通<br>' +
      '· 全部内容在本地端到端加密，服务器只中转密文<br>' +
      '· 网页版支持：直链视频同步播放 · 本地视频边播边传一起看 · 足迹高德地图 · 照片墙 · 位置/天气 · 纪念日<br>' +
      '· 网页版暂不支持：B 站视频同步控制（可嵌入播放，App 支持同步）<br>' +
      '· 想当 App 用？浏览器菜单里选「添加到主屏幕」<br>' +
      '· 两边都装 App 体验更完整，网页版随时可以打开查看 💗</div>' +
      '<div class="row wrap mt10"><button class="btn sm ghost" data-act="show-last-err">🐞 看最近错误</button></div>' +
      '<div class="small mt6" id="lastErrBox"></div></div>';
    return h;
  }

  function chatHtml() {
    var name = nickOf(S.space.partnerId);
    var msgs = (S.state.messages || []).filter(function (m) { return m && m.type !== 'film'; });
    return '<div class="topbar">' +
      '<button class="round-btn" data-act="close-chat">←</button>' +
      '<div class="grow"><div class="title" style="font-size:17px">' + esc(name) + '</div>' +
      '<div class="sub">' + (S.partnerOnline ? '在线 💗' : '不在线，留言稍后送达') + '</div></div>' +
      '<button class="round-btn" data-act="poke">💗</button></div>' +
      '<div class="card" id="chatScroll" style="height:calc(100vh - 250px);overflow-y:auto">' +
      '<div class="chat-wrap">' + (msgs.length ? msgs.map(function (m) {
        if (m.type === 'system') return '<div class="sysmsg">' + esc(m.text) + '</div>';
        var me = m.from === S.id.userId;
        return '<div class="bub ' + (me ? 'me' : 'ta') + '">' + esc(msgPreview(m)) + '<div class="tm">' + esc(C.fmtDateTime(m.ts)) + '</div></div>';
      }).join('') : '<div class="sysmsg">还没有留言，说句想说的话吧 💗</div>') + '</div></div>' +
      '<div class="row mt10" style="gap:6px"><input id="chatInput" placeholder="说点什么…" value="' + esc(S.chatDraft || '') + '">' +
      '<button class="btn sm" data-act="send-msg">发送</button></div>' +
      '<div class="row wrap mt10">' + ['我想你了💗', '在干嘛呀', '吃饭了吗', '晚安好梦', '注意身体', '抱抱你'].map(function (q) {
        return '<span class="chip tap" data-act="quick-chat" data-arg="' + esc(q) + '">' + esc(q) + '</span>';
      }).join('') + '</div>';
  }

  function modalHtml() {
    var m = S.modal;
    if (!m) return '';
    var inner = '';
    if (m.type === 'status') {
      var me = profileOf(S.id.userId) || myProfile();
      inner = '<h3>💭 我的状态（点一下即生效）</h3><div class="row wrap">' +
        Object.keys(C.STATUS).map(function (k) {
          var s = C.STATUS[k];
          return '<span class="chip tap' + ((me.status || 'online') === k ? ' sel' : '') + '" data-act="set-status" data-arg="' + k + '">' + s[0] + ' ' + esc(s[1]) + '</span>';
        }).join('') + '</div>' +
        '<label class="fld">自定义状态文字（可留空）</label><input id="st-text" placeholder="比如：在想你" value="' + esc(me.statusText || '') + '">' +
        '<div class="mt10"><button class="btn ghost" data-act="close-modal">关闭</button></div>';
    } else if (m.type === 'profile') {
      var me2 = profileOf(S.id.userId) || myProfile();
      var cur = S.profileAvatarPick || S.id.avatar || 'bunny';
      inner = '<h3>✏️ 编辑我的资料</h3>' +
        '<label class="fld">选一个可爱头像</label><div class="avatar-pick">' +
        Object.keys(C.AVATAR_EMOJI).map(function (k) {
          return '<div class="a' + (cur === k ? ' sel' : '') + '" data-act="pick-profile-avatar" data-arg="' + k + '">' + C.AVATAR_EMOJI[k] + '</div>';
        }).join('') + '</div>' +
        '<button class="btn ghost sm mt10" data-act="pick-avatar-photo" style="width:100%">📷 用照片当头像</button>' +
        '<label class="fld">昵称</label><input id="p-nick" maxlength="16" value="' + esc(S.id.nickname || me2.nickname || '') + '">' +
        '<label class="fld">个性签名</label><input id="p-sig" maxlength="40" placeholder="一句话介绍自己" value="' + esc(S.id.signature || me2.signature || '') + '">' +
        '<label class="fld">生日（可选）</label><input id="p-bday" type="date" value="' + esc(me2.birthday || '') + '">' +
        '<label class="fld">城市（可选）</label><input id="p-city" value="' + esc(me2.city || S.city || '') + '">' +
        '<div class="row mt14"><button class="btn ghost" data-act="close-modal">取消</button><button class="btn" data-act="save-profile">保存</button></div>';
    } else if (m.type === 'meta') {
      var meta = S.state.meta || {};
      inner = '<h3>🏠 我们的空间</h3>' +
        '<label class="fld">空间名字</label><input id="m-name" maxlength="20" placeholder="我们的星河小屋" value="' + esc(meta.spaceName || '') + '">' +
        '<label class="fld">在一起的日子</label><input id="m-since" type="date" value="' + esc(meta.togetherSince || '') + '">' +
        '<label class="fld">初次相遇的日子（可选）</label><input id="m-met" type="date" value="' + esc(meta.metSince || '') + '">' +
        '<label class="fld">下次见面的日子（可选）</label><input id="m-next" type="date" value="' + esc(meta.nextMeet || '') + '">' +
        '<div class="row mt14"><button class="btn ghost" data-act="close-modal">取消</button><button class="btn" data-act="save-meta">保存</button></div>';
    } else if (m.type === 'anniv') {
      inner = '<h3>🎂 添加纪念日</h3>' +
        '<label class="fld">名字</label><input id="an-title" maxlength="20" placeholder="比如：我们第一次见面">' +
        '<label class="fld">日期</label><input id="an-date" type="date" value="' + esc(C.todayStr()) + '">' +
        '<label class="fld">是否每年重复</label><select id="an-yearly"><option value="1">每年都过 🎊</option><option value="0">只记这一次 📌</option></select>' +
        '<div class="row mt14"><button class="btn ghost" data-act="close-modal">取消</button><button class="btn" data-act="save-anniv">添加</button></div>';
    } else if (m.type === 'place') {
      inner = '<h3>📍 收藏一个地点</h3>' +
        '<div class="small">坐标：' + (S.placeDraft && S.placeDraft.lat ? esc(S.placeDraft.lat.toFixed(5) + ', ' + S.placeDraft.lon.toFixed(5)) : '未获取到坐标（仅保存文字）') + '</div>' +
        '<label class="fld">地点名字</label><input id="pl-name" maxlength="24" placeholder="比如：我们常去的那家奶茶店">' +
        '<label class="fld">分类</label><select id="pl-cat"><option>约会</option><option>旅行</option><option>美食</option><option>家</option><option>学校</option><option selected>其他</option></select>' +
        '<label class="fld">日期</label><input id="pl-date" type="date" value="' + esc(C.todayStr()) + '">' +
        '<label class="fld">备注</label><input id="pl-note" maxlength="60" placeholder="想记住的一点小事">' +
        '<div class="row mt14"><button class="btn ghost" data-act="close-modal">取消</button><button class="btn" data-act="save-place">收藏</button></div>';
    } else if (m.type === 'photo') {
      var p = (S.state.photos || []).filter(function (x) { return x.id === m.arg; })[0];
      if (!p) { S.modal = null; return ''; }
      var u = S.urlCache[p.id] || '';
      inner = '<h3>📸 ' + esc(p.title || '我们的瞬间') + '</h3>' +
        (u ? '<img src="' + u + '" style="width:100%;border-radius:16px;display:block" alt="">' : '<div class="muted">图片还没同步过来…</div>') +
        '<div class="small mt6">' + esc(nickOf(p.from)) + ' · ' + esc(C.fmtDateTime(p.ts || 0)) + (p.takenDate ? ' · ' + esc(p.takenDate) : '') + '</div>' +
        '<label class="fld">给这张照片写个标题</label><input id="ph-title" maxlength="24" placeholder="比如：第一次一起看海" value="' + esc(p.title || '') + '">' +
        '<div class="row mt14"><button class="btn ghost" data-act="close-modal">关闭</button><button class="btn" data-act="photo-save">保存标题</button></div>' +
        '<div class="row mt10"><button class="btn plain" data-act="photo-cover">设为空间封面</button>' +
        '<button class="btn plain" data-act="photo-del" data-arg="' + esc(p.id) + '">删除照片</button></div>';
    } else if (m.type === 'unbind') {
      inner = '<h3>💔 解除绑定</h3>' +
        '<div class="muted">解除后这个空间会从本机清除，对方也会收到通知，照片与记录会一起消失（可先「导出数据」备份）。确定吗？</div>' +
        '<div class="row mt14"><button class="btn ghost" data-act="close-modal">再想想</button>' +
        '<button class="btn" data-act="unbind-confirm" style="background:linear-gradient(90deg,#FF6B8A,#C74B6B)">确定解绑</button></div>';
    } else if (m.type === 'filmcard') {
    inner = '<h3>🎴 观影纪念卡 · 预览</h3>' +
      '<div class="fc-prev"><img src="' + esc(S.filmCardUrl || '') + '" alt="观影纪念卡"></div>' +
      (m.noFrame ? '<div class="small mt6">这次没抓到视频画面，先用 🎬 占位；看电影时页面会自动留一帧。</div>' : '') +
      '<div class="row mt10" style="justify-content:center;gap:8px">' +
      '<button class="btn sm" data-act="film-card-save">⬇️ 保存图片</button>' +
      '<button class="btn sm ghost" data-act="close-modal">关闭</button></div>';
  } else if (m.type === 'leave') {
      var toJoin = m.next === 'join';
      inner = '<h3>🚪 退出当前空间</h3>' +
        '<div class="muted">这个空间只有你自己，退出后本机的照片、留言、纪念日等会清除（可先「导出数据」备份）。</div>' +
        '<div class="muted mt6">' + (toJoin
          ? (m.code ? ('退出后会直接带着邀请码 <b>' + esc(m.code) + '</b> 打开「加入 TA 的空间」页面。') : '退出后会打开「加入 TA 的空间」页面，输入 TA 的邀请码就行。')
          : '退出后回到欢迎页，可以重新建一个空间或加入 TA 的空间。') + '</div>' +
        '<div class="row mt14"><button class="btn ghost" data-act="close-modal">再想想</button>' +
        '<button class="btn" data-act="leave-confirm" style="background:linear-gradient(90deg,#4DC0FF,#8B7BFF)">' + (toJoin ? '退出并去加入 TA' : '退出当前空间') + '</button></div>';
    }
    return '<div class="modal-mask" data-act="close-modal"><div class="modal">' + inner + '</div></div>';
  }

  /* ============================================================
   *  交互事件
   * ============================================================ */
  function filmStartBiliFromInput() {
    var raw = val('filmBili').trim();
    if (!raw) { toast('先粘贴 B 站视频链接或 BV 号'); return; }
    var bv = parseBili(raw);
    if (!bv) { toast('没识别到 BV 号：请粘贴完整视频链接（含 BVxxxx）或 BV 号本身；b23.tv 短链请用 App', 3600); return; }
    filmStartBili(bv, raw);
  }
  function shareInvite() {
    var code = S.space && S.space.inviteCode ? S.space.inviteCode : '';
    var text = '我在 OurSpace 给你建了一个只有我们两个人的小空间 💗\n打开 ' + inviteLink() + '\n输入邀请码 ' + code + ' 就能进来（网页 / App 都能用）';
    if (navigator.share) {
      navigator.share({ title: 'OurSpace 邀请', text: text }).catch(function () { copyText(text, '邀请内容已复制，粘贴给 TA 吧'); });
    } else copyText(text, '邀请内容已复制，粘贴给 TA 吧');
  }
  function handleAct(act, arg) {
    switch (act) {
      case 'goto-create': S.view = 'create'; render(); break;
      case 'goto-join': S.view = 'join'; S.joinMsg = ''; render(); break;
      case 'back-welcome': S.view = 'welcome'; render(); break;
      case 'pick-avatar': S.createDraft.avatar = arg; render(); break;
      case 'do-create': doCreate(); break;
      case 'copy-code': copyText(S.space && S.space.inviteCode ? S.space.inviteCode : '', '邀请码已复制，发给 TA 吧'); break;
      case 'copy-invite-link': copyText(inviteLink(), '邀请链接已复制，发给 TA 打开就能加入'); break;
      case 'share-code': shareInvite(); break;
      case 'regen-invite': regenInvite(); break;
      case 'save-admin-pwd': { var el = $('adminPwdInput'); setAdminPwd(el ? el.value : ''); break; }
      case 'revoke-invite': revokeInvite(); break;
      case 'approve': {
        var reqs = S.inviteRequests || [];
        for (var i = 0; i < reqs.length; i++) if (reqs[i].userId === arg) { approveJoin(reqs[i]); break; }
        break;
      }
      case 'reject': rejectJoin(arg); break;
      case 'enter-space': S.view = 'main'; S.tab = 0; render(); break;
      case 'do-join': startJoin(); break;
      case 'cancel-join': cancelJoin(); break;
      case 'enter-main': S.view = 'main'; S.tab = 0; render(); break;
      case 'tab': S.tab = +arg || 0; S.chatOpen = false; S.modal = null; render(); break;
      case 'film-enter': S.tab = 2; S.chatOpen = false; S.modal = null; render(); break;
      case 'open-chat': S.chatOpen = true; S.modal = null; S.focusId = 'chatInput'; render(); break;
      case 'close-chat': S.chatOpen = false; render(); break;
      case 'send-msg': sendChat(); S.focusId = 'chatInput'; break;
      case 'quick-chat': { var el = $('chatInput'); if (el) el.value = arg; S.chatDraft = arg; sendChat(); break; }
      case 'poke': doPoke(); break;
      case 'checkin': doCheckin(); break;
      case 'open-modal': S.modal = { type: arg, arg: '' }; S.profileAvatarPick = null; render(); break;
      case 'close-modal': S.modal = null; render(); break;
      case 'set-status': setStatus(arg, val('st-text')); break;
      case 'pick-profile-avatar': S.profileAvatarPick = arg; render(); break;
      case 'pick-avatar-photo': { var ai = $('avatarInput'); if (ai) ai.click(); break; }
      case 'save-profile': saveProfile(); break;
      case 'save-meta': saveMeta(); break;
      case 'save-anniv': saveAnniv(); break;
      case 'del-anniv': delAnniv(arg); break;
      case 'pick-photos': { var pi = $('photoInput'); if (pi) pi.click(); break; }
      case 'photo-open': S.modal = { type: 'photo', arg: arg }; render(); break;
      case 'photo-del': deletePhoto(arg); break;
      case 'photo-save': setPhotoTitle((S.modal && S.modal.arg) || '', val('ph-title').trim()); break;
      case 'photo-cover': setCoverPhoto((S.modal && S.modal.arg) || ''); break;
      case 'share-loc': shareLocation(); break;
      case 'stop-loc': stopLocation(); break;
      case 'add-place': addPlaceKind(); break;
      case 'save-place': savePlace(); break;
      case 'del-place': delPlace(arg); break;
      case 'refresh':
        // 手动同步一下：重连 + 立刻重发状态 + 追回缺失的照片/头像/视频分片
        reconnect(); S.focusId = '';
        setTimeout(function () { publishState(); publishPresence(true); requestMissingBlobs(); kickBlobs(); if (S.state) scheduleRender(); }, 900);
        toast('🔄 正在重新同步…', 1800);
        break;
      case 'hard-refresh': toast('🔄 正在刷新页面…', 800); setTimeout(function () { location.reload(); }, 200); break;
    case 'goto-login': S.view = 'login'; S.acctLoginMode = S.acctLoginMode || 'pwd'; render(); break;
    case 'acct-mode': S.acctLoginMode = arg || 'pwd'; render(); break;
    case 'acct-login': doAcctLogin(); break;
    case 'acct-reset': doAcctReset(); break;
    case 'acct-upgrade-open': S.acctUpgrading = true; S.acctGen = S.acct.account || C.genAccount(); render(); break;
    case 'acct-upgrade-cancel': S.acctUpgrading = false; render(); break;
    case 'acct-upgrade': doAcctUpgrade(); break;
    case 'acct-chg-open': S.acctChg = true; render(); break;
    case 'acct-chg-cancel': S.acctChg = false; render(); break;
    case 'acct-chg-save': doAcctChangePassword(); break;
    case 'acct-rc-dismiss': S.acctNewRecovery = ''; render(); break;
    case 'copy-rc': {
      if (S.acctNewRecovery && navigator.clipboard && navigator.clipboard.writeText) {
        try { navigator.clipboard.writeText(S.acctNewRecovery); toast('恢复码已复制', 2400); } catch (e) { }
      } else toast('恢复码：' + (S.acctNewRecovery || ''), 3200);
      break;
    }
    case 'copy-acct': {
      var accTxt = (S.acct && S.acct.account) || S.acctGen || '';
      if (accTxt && navigator.clipboard && navigator.clipboard.writeText) { try { navigator.clipboard.writeText(accTxt); toast('账号已复制：' + accTxt, 2600); } catch (e) { } }
      else toast('账号：' + accTxt, 3200);
      break;
    }
    case 'show-last-err': {
      var box = [];
      try { box = JSON.parse(localStorage.getItem('os.lastErr') || '[]'); } catch (e) { box = []; }
      var txt = !box.length ? '最近没有错误记录 🎉' : box.map(function (x) {
        return new Date(x.t).toLocaleString() + ' · ' + x.m + (x.s ? ' @ ' + x.s : '');
      }).join('\n');
      if (box.length && navigator.clipboard && navigator.clipboard.writeText) {
        try { navigator.clipboard.writeText(txt); } catch (e) { }
      }
      var el = $('lastErrBox');
      if (el) el.innerHTML = '<pre style="white-space:pre-wrap;word-break:break-all">' + esc(txt) + '</pre>';
      toast(box.length ? '🐞 最近错误（已尝试复制）' : '最近没有错误记录 🎉', 3200);
      break;
    }
      case 'quick-danmaku': {
        var q = String(arg || '').trim();
        if (!q) break;
        S.filmDraft = '';
        sendDanmakuText(q);
        break;
      }
      case 'film-start-url': filmStartUrl(); break;
      case 'pick-local-video': { var lv = $('localVideo'); if (lv) lv.click(); break; }
      case 'map-in': S.mapZoom = Math.min(17, (S.mapZoom || defaultMapZoom()) + 1); render(); break;
      case 'map-out': S.mapZoom = Math.max(3, (S.mapZoom || defaultMapZoom()) - 1); render(); break;
      case 'film-start-bili': filmStartBiliFromInput(); break;
      case 'film-leave': filmLeave(); break;
    case 'film-replay': filmReplay(); break;
    case 'call-cam': callSetCam(!CALL.cam); break;
    case 'call-mic': callSetMic(!CALL.mic); break;
    case 'call-switch': callSwitchCamera(); break;
    case 'call-min': CALL.minimized = !CALL.minimized; callRenderUi(); break;
    case 'call-hangup': callHangUp(true); break;
    case 'send-touch': sendTouch(arg); break;
      case 'film-card': openFilmCard(arg); break;
      case 'film-card-save': {
        if (!S.filmCardUrl) break;
        try {
          var a = document.createElement('a');
          a.href = S.filmCardUrl;
          a.download = S.filmCardName || 'ourspace-film-card.png';
          document.body.appendChild(a); a.click();
          setTimeout(function () { if (a.parentNode) a.parentNode.removeChild(a); }, 500);
          toast('🎴 纪念卡已保存到下载文件夹');
        } catch (e) { toast('保存失败：' + (e.message || e)); }
        break;
      }
      case 'film-play': togglePlay(); break;
      case 'film-back': seekTo(Math.max(0, currentSec() * 1000 - 10000)); break;
      case 'film-fwd': seekTo(currentSec() * 1000 + 10000); break;
      case 'film-speed': cycleSpeed(); break;
      case 'film-full': S.cinemaFull = true; S.ctrlVisible = true; S.lastTouch = Date.now(); render(); break;
      case 'film-exit-full': S.cinemaFull = false; S.ctrlVisible = true; render(); break;
      case 'toggle-ctrl': toggleCtrl(); break;
      case 'send-danmaku': sendDanmaku(); S.focusId = 'filmChatInput'; break;
      case 'export-data': exportData(); break;
      case 'unbind-confirm': doUnbind(); break;
      case 'leave-confirm': {
        var mnext = (S.modal && S.modal.next) || 'welcome';
        var mcode = (S.modal && S.modal.code) || '';
        S.modal = null;
        S.pendingInvite = '';
        leaveSpace(mnext, mcode);
        break;
      }
      case 'join-other': S.modal = { type: 'leave', next: 'join' }; render(); break;
      case 'use-pending-invite': S.modal = { type: 'leave', next: 'join', code: S.pendingInvite }; render(); break;
    }
  }
  document.addEventListener('click', function (e) {
    var t = e.target && e.target.closest ? e.target.closest('[data-act]') : null;
    var inModal = e.target && e.target.closest ? e.target.closest('.modal') : null;
    if (inModal && (!t || t.classList.contains('modal-mask'))) return;
    if (S.view === 'main' && S.cinemaFull && S.state && S.state.filmRoom && S.state.filmRoom.active) {
      S.lastTouch = Date.now();
      if (!t) { S.ctrlVisible = !S.ctrlVisible; applyCtrl(); return; }
      if (!S.ctrlVisible) { S.ctrlVisible = true; applyCtrl(); }
    }
    if (!t) return;
    handleAct(t.dataset.act, t.dataset.arg || '');
  });
  document.addEventListener('input', function (e) {
    var id = e.target && e.target.id;
    if (id === 'chatInput') S.chatDraft = e.target.value;
    else if (id === 'acct-pw') { var hb = $('acct-hint'); if (hb) hb.textContent = C.passwordHint(e.target.value); }
    else if (id === 'acct-acc') S.acctDraftAccount = e.target.value;
    else if (id === 'filmChatInput' || id === 'filmChatInputFs') S.filmDraft = e.target.value;
    else if (id === 'joinCodeInput') S.joinCodeDraft = e.target.value;
    else if (id === 'filmRange') {
      S.seekPreview = +e.target.value;
      var t = $('filmTime');
      if (t) t.textContent = fmtTime(S.seekPreview) + ' / ' + fmtTime(S.durSec || 0);
    }
  });
  document.addEventListener('change', function (e) {
    var id = e.target && e.target.id;
    if (id === 'filmRange') { var sec = +e.target.value; S.seekPreview = null; seekTo(sec * 1000); }
    else if (id === 'photoInput') {
      // 先拷成数组再清空 input，否则 FileList 被清空会导致多选只处理第一张
      var fl = Array.prototype.slice.call(e.target.files || []);
      e.target.value = '';
      handlePhotoFiles(fl);
    }
    else if (id === 'avatarInput') { var af = e.target.files && e.target.files[0]; handleAvatarFile(af); e.target.value = ''; }
    else if (id === 'localVideo') { var lf = e.target.files && e.target.files[0]; handleLocalVideoFile(lf); e.target.value = ''; }
    else if (id === 'joinCodeInput') { S.joinCodeDraft = C.formatCode(e.target.value); e.target.value = S.joinCodeDraft; }
  });
  document.addEventListener('keydown', function (e) {
    if (e.key !== 'Enter') return;
    var id = e.target && e.target.id;
    if (id === 'chatInput') { e.preventDefault(); sendChat(); S.focusId = 'chatInput'; }
    else if (id === 'filmChatInput' || id === 'filmChatInputFs') { e.preventDefault(); sendDanmaku(); }
    else if (id === 'joinCodeInput') { e.preventDefault(); startJoin(); }
  });

  /* ============================================================
   *  时钟 / 同步循环
   * ============================================================ */
  function updateClocks() {
    var now = new Date();
    var myTz = C.tzId();
    var pp = partnerOf();
    var ptz = (S.partnerOnline && S.partnerPresence && S.partnerPresence.tz) || (pp && pp.tz) || '';
    var e = $('myClock');
    if (e) e.textContent = C.timeInZone(myTz, true, now);
    e = $('myDate');
    if (e) e.textContent = C.dateInZone(myTz, now) + ' · ' + C.offsetLabel(myTz, now);
    e = $('partnerClock');
    if (e) e.textContent = ptz ? C.timeInZone(ptz, true, now) : '--:--:--';
    e = $('partnerDate');
    if (e) e.textContent = ptz ? (C.dateInZone(ptz, now) + ' · ' + C.offsetLabel(ptz, now)) : '等待对方上线';
    e = $('invCountdown');
    if (e && S.space) {
      var left = (S.space.inviteExpiresAt || 0) - Date.now();
      if (!S.space.inviteActive) e.textContent = '邀请已撤销';
      else if (left <= 0) e.textContent = '邀请已过期，点「换一个」重新生成';
      else {
        var hh = Math.floor(left / 3600000), mm = Math.floor((left % 3600000) / 60000);
        e.textContent = '邀请有效期还剩 ' + hh + ' 小时 ' + mm + ' 分钟';
      }
    }
  }
  function updateCinemaUi() {
    var r = S.state && S.state.filmRoom;
    if (!r || !r.active) return;
    captureFilmFrame(r, $('filmVideo'));
    var v = $('filmVideo');
    if (v && isFinite(v.duration) && v.duration > 0 && Math.abs(v.duration - (S.durSec || 0)) > 0.5) S.durSec = v.duration;
    var curSec = (v && isFinite(v.currentTime) && v.currentTime > 0) ? v.currentTime : Math.max(0, filmPosMs(r, Date.now())) / 1000;
    var range = $('filmRange');
    if (range) {
      var mx = Math.max(1, Math.round(S.durSec || Math.max(curSec + 60, 60)));
      if (range.max !== String(mx)) range.max = mx;
      if (S.seekPreview == null) range.value = Math.min(mx, Math.round(curSec));
    }
    var tEl = $('filmTime');
    if (tEl && S.seekPreview == null) tEl.textContent = fmtTime(curSec) + ' / ' + fmtTime(S.durSec || 0);
    var pb = $('filmPlayBtn');
    if (pb) pb.textContent = r.playing ? '⏸️' : '▶️';
    var sp = $('filmSpeedBtn');
    if (sp) sp.textContent = (r.speed || 1) + 'x';
    var st = $('filmStatus');
    if (st) st.textContent = filmStatusText();
    var buf = $('bufOverlay');
    if (buf && buf.className.indexOf('video-overlay') === 0) {
      buf.className = (Date.now() - (S.partnerBufferingAt || 0) < 7000) ? 'video-overlay' : 'video-overlay hidden';
    }
    if (r.playing && (r.kind === 'url' || r.kind === 'local') && v && isFinite(v.currentTime)) {
      // 三层纠偏：对齐不动 / 轻微偏差本地微调倍速 / 落后太多（连续两次 + 5 秒冷却）才 seek
      var target = Math.max(0, filmPosMs(r, Date.now())) / 1000;
      var d = target - v.currentTime;
      var baseRate = Math.min(3, Math.max(0.25, r.speed || 1));
      var nowT = Date.now();
      if (v.readyState < 3 || S.partnerBufferingAt && nowT - S.partnerBufferingAt < 8000) {
        // 自己在缓冲 / 对方在缓冲：什么都别做，别互相拖累
      } else if (Math.abs(d) < 0.4) {
        S.filmDriftBad = 0;
        if (Math.abs((v.playbackRate || 1) - baseRate) > 0.01) { try { v.playbackRate = baseRate; } catch (e) { } }
      } else if (Math.abs(d) < 2.5) {
        var k = Math.max(-0.08, Math.min(0.08, d / 2));
        try { v.playbackRate = Math.max(0.25, Math.min(3, baseRate * (1 + k))); } catch (e) { }
      } else {
        S.filmDriftBad = (S.filmDriftBad || 0) + 1;
        if (S.filmDriftBad >= 2 && nowT - (S.filmLastSeekAt || 0) > 5000) {
          S.filmDriftBad = 0;
          S.filmLastSeekAt = nowT;
          try { v.currentTime = target; } catch (e) { }
        }
      }
      if (v.paused) { var pr = v.play(); if (pr && pr.catch) pr.catch(function () { }); }
    }
    if (r.kind === 'local') {
      var ss = $('vidSendStatus');
      if (ss && r.videoOwner === S.id.userId) {
        var vp = S.blobProgress[r.videoId];
        ss.textContent = (vp != null && vp < 1) ? ('📤 正在实时传给 TA：' + Math.round(vp * 100) + '%') : '✅ 已全部传给 TA（对方进入影院即可观看）';
      }
      var vs = $('vidStatus');
      if (vs && r.videoOwner !== S.id.userId && !S.vidUrls[r.videoId]) {
        vs.innerHTML = '📡 正在实时接收本地视频 ' + Math.round((S.blobProgress[r.videoId] || 0) * 100) + '%…<br>收完会自动接到同一进度播放';
      }
    }
    if (S.cinemaFull && S.ctrlVisible && Date.now() - (S.lastTouch || 0) > 3500) {
      S.ctrlVisible = false;
      applyCtrl();
    }
  }
  function tick() {
    updateClocks();
    if (S.space && S.space.spaceId) {
      recomputeOnline();
      if (S.state) { checkRoomChange(); updateCinemaUi(); }
      if (S.view === 'invite' || S.view === 'main') {
        // 邀请过期时提醒一次
        if (S.space.inviteActive && S.space.inviteExpiresAt && Date.now() > S.space.inviteExpiresAt) {
          S.space.inviteActive = false; saveSpace();
          if (S.view === 'invite') scheduleRender();
        }
      }
    }
    if (S.danmaku.length && Date.now() - (S.danmaku[S.danmaku.length - 1].ts || 0) > 25000) S.danmaku = [];
    if (S.view === 'main' && S.tab === 2 && S.state && S.state.filmRoom && S.state.filmRoom.active) renderDmLayer();
  }

  /* ============================================================
   *  启动
   * ============================================================ */
  function init() {
    if (!C) { $app.innerHTML = '<div class="card"><div class="sec">😢 脚本加载失败</div><div class="muted">请刷新页面重试。</div></div>'; return; }
    if (!globalThis.crypto || !globalThis.crypto.subtle) {
      $app.innerHTML = '<div class="card"><div class="sec">🔒 需要 https:// 打开</div>' +
        '<div class="muted">浏览器只在 https:// 或 localhost 下才允许端到端加密（WebCrypto）。请用 GitHub Pages 的 https 地址打开本站，不要直接用本地文件打开。</div></div>';
      return;
    }
    render();
    if (S.space && S.space.spaceId) {
      ensureBlobUrls();
      connectSpace();
    }
    setInterval(tick, 500);
    setInterval(function () {
      if (!S.space || !S.space.spaceId) return;
      publishPresence(true);
      publishState();
      kickBlobs();
      requestMissingBlobs();
      ensureBlobUrls();
      registerAdmin(false);
    }, 4000);
    setInterval(function () {
      if (!S.space || !S.space.spaceId) return;
      publishPresence(true);
    }, 12000);
    window.addEventListener('online', function () { if (S.space) reconnect(); });
    // 切回这个页面时立刻追一下还没收到的图片/头像（后台标签页的定时器会被浏览器降频）
    document.addEventListener('visibilitychange', function () {
      if (document.visibilityState !== 'visible') return;
      if (!S.space || !S.space.spaceId) return;
      ensureBlobUrls();
      requestMissingBlobs();
      kickBlobs();
      if (S.state) scheduleRender();
    });
    window.addEventListener('focus', function () {
      if (!S.space || !S.space.spaceId) return;
      requestMissingBlobs();
      kickBlobs();
    });
    window.addEventListener('beforeunload', function () {
      try { if (S.mqtt && S.mqtt.connected && globalThis.fetch) { /* 遗嘱消息会由 broker 发布 */ } } catch (e) { }
    });
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();
})();
