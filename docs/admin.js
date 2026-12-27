/* OurSpace 管理后台（网页版）
 * - 管理口令 -> 管理密钥（SHA-256("os-admin-v1|" + 口令)）
 * - 订阅 os/v1/admin/reg/+ 拉所有登记过的空间，解密出编号 / 名字 / 成员 / 空间密钥
 * - 选中某个空间后订阅它的 state 主题（保留消息）解密出留言、照片列表、位置、纪念日等
 * - 照片本体不在服务器上：向空间发 blobreq（或等对方发送）实时收分片再解密
 */
(function () {
  'use strict';
  const C = globalThis.OSCore;
  const $ = id => document.getElementById(id);
  const enc = new TextEncoder();
  const STATE_AAD = 'state';
  const ROOM_AAD = 'room';
  const REG_TOPIC_PREFIX = 'os/v1/admin/reg/';

  function lsGet(k, d) { try { const v = localStorage.getItem(k); return v == null ? d : JSON.parse(v); } catch (e) { return d; } }
  function lsSet(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) { } }

  const A = {
    pwd: lsGet('os.adminPwd', ''),
    key: null,
    mqtt: null,
    connected: false,
    spaces: {},       // spaceId -> reg info
    regFail: 0,
    selected: null,
    states: {},       // spaceId -> SharedState
    blobs: {},        // "spaceId|blobId" -> { url }
    asm: {},          // "spaceId|blobId" -> assembly
    reqAt: {},
    photo: null       // 正在看的大图
  };

  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  }
  function toast(msg, ms) {
    const box = $('toasts'); if (!box) return;
    const d = document.createElement('div');
    d.className = 'toast'; d.textContent = msg; box.appendChild(d);
    setTimeout(() => { d.remove(); }, ms || 2200);
  }
  function bytesToHex(b) { return C.bytesToHex(b); }
  function skey(info) { return C.b64uToBytes(info.key); }
  function photoKey(sid, blobId) { return sid + '|' + blobId; }
  function messagesOf(st) { return (st && st.messages) || []; }
  function nicksOf(info, st) {
    const map = {};
    (info.members || []).forEach(m => { map[m.id] = m.nick || 'TA'; });
    Object.keys((st && st.profiles) || {}).forEach(uid => {
      const p = st.profiles[uid]; if (p && p.nickname) map[uid] = p.nickname;
    });
    return map;
  }

  // ---------------- MQTT ----------------
  function connect() {
    const pwd = ($('admPwd').value || '').trim();
    if (!pwd) { toast('先填管理口令'); return; }
    A.pwd = pwd;
    lsSet('os.adminPwd', pwd);
    if (A.mqtt) { try { A.mqtt.stop(); } catch (e) { } A.mqtt = null; }
    A.spaces = {}; A.states = {}; A.selected = null; A.regFail = 0; A.blobs = {};
    $('admListBody').innerHTML = '正在连接节点…';
    $('admDetail').innerHTML = '';
    C.adminKey(pwd).then(key => {
      A.key = key;
      const m = new C.Mqtt('wss://broker.emqx.io:8084/mqtt', 'os_admin_' + bytesToHex(C.rand(4)), {
        keepAlive: 45,
        onConnected: () => {
          A.connected = true;
          toast('已连接，正在读取登记表…');
          renderList();
        },
        onDisconnected: () => { A.connected = false; },
        onMessage: (t, p) => onMessage(t, p)
      });
      m.subscribe([REG_TOPIC_PREFIX + '+']);
      A.mqtt = m;
      m.start();
    });
  }

  async function onMessage(topic, payload) {
    if (!A.key) return;
    try {
      if (topic.indexOf(REG_TOPIC_PREFIX) === 0) {
        const sid = topic.slice(REG_TOPIC_PREFIX.length);
        if (!sid || sid.indexOf('/') >= 0) return;
        const dec = await C.aesDec(A.key, payload, C.ADMIN_REG_AAD);
        if (!dec) { A.regFail++; renderList(); return; }
        let info;
        try { info = JSON.parse(C.fromUtf8(dec)); } catch (e) { return; }
        if (!info || !info.spaceId) return;
        A.spaces[info.spaceId] = info;
        A.regFail = 0;
        if (A.mqtt) A.mqtt.subscribe([C.topics.state(info.spaceId)]);
        renderList();
        if (A.selected === info.spaceId) renderDetail();
        return;
      }
      const sm = /^os\/v1\/s\/([^/]+)\/(state|b\/([^/]+)\/(\d+))$/.exec(topic);
      if (!sm) return;
      const sid = sm[1];
      const info = A.spaces[sid];
      if (!info) return;
      const key = skey(info);
      if (sm[2] === 'state') {
        const dec = await C.aesDec(key, payload, STATE_AAD);
        if (!dec) return;
        let st; try { st = JSON.parse(C.fromUtf8(dec)); } catch (e) { return; }
        A.states[sid] = st;
        if (A.selected === sid) renderDetail();
        return;
      }
      if (sm[3] != null) {
        const blobId = sm[3], idx = +sm[4];
        const pk = photoKey(sid, blobId);
        if (A.blobs[pk]) return;
        const dec = await C.aesDec(key, payload, 'blob|' + blobId + '|' + idx);
        if (!dec || dec.length < 3) return;
        const total = C.readU16(dec, 0);
        if (total <= 0 || total > 60000) return;
        const data = dec.slice(2);
        let asm = A.asm[pk];
        if (!asm || asm.total !== total) { asm = { total, parts: new Array(total), have: 0 }; A.asm[pk] = asm; }
        if (asm.parts[idx] === undefined) { asm.parts[idx] = data; asm.have++; }
        if (asm.have === asm.total) {
          delete A.asm[pk];
          let size = 0; asm.parts.forEach(p => { size += p.length; });
          const out = new Uint8Array(size); let o = 0;
          asm.parts.forEach(p => { out.set(p, o); o += p.length; });
          const url = URL.createObjectURL(new Blob([out], { type: 'image/jpeg' }));
          A.blobs[pk] = { url };
          if (A.selected === sid) renderDetail();
        }
      }
    } catch (e) { console.warn('admin onMessage', e); }
  }

  function requestPhoto(sid, blobId) {
    const pk = photoKey(sid, blobId);
    if (A.blobs[pk] || A.asm[pk]) return;
    const now = Date.now();
    if (now - (A.reqAt[pk] || 0) < 5000) return;
    A.reqAt[pk] = now;
    const info = A.spaces[sid]; if (!info) return;
    const msg = { type: 'blobreq', from: 'admin', ts: now, text: '', extra: blobId };
    C.aesEnc(skey(info), enc.encode(JSON.stringify(msg)), ROOM_AAD).then(payload => {
      if (A.mqtt) A.mqtt.publish(C.topics.room(sid), payload, false);
    });
  }

  // ---------------- 渲染 ----------------
  function renderList() {
    const ids = Object.keys(A.spaces);
    $('admCount').textContent = ids.length ? (ids.length + ' 个空间') : '';
    if (!ids.length) {
      $('admListBody').innerHTML = A.connected
        ? ('没找到能解开的登记表' + (A.regFail ? '（有 ' + A.regFail + ' 条解不开：口令不对？）' : '（还没有空间设置过这个管理口令）'))
        : '正在连接节点…';
      return;
    }
    ids.sort((a, b) => (A.spaces[b].regAt || 0) - (A.spaces[a].regAt || 0));
    let h = '<table class="adm-table"><tr><th>空间编号</th><th>空间名</th><th>成员</th><th>照片 / 留言</th><th>登记时间</th><th></th></tr>';
    ids.forEach(sid => {
      const s = A.spaces[sid];
      const st = A.states[sid];
      const members = (s.members || []).map(m => esc(m.nick || 'TA')).join('、') || '—';
      const photos = st ? (st.photos || []).filter(p => p && !p.deleted).length : ((s.stats && s.stats.photos) || 0);
      const msgs = st ? messagesOf(st).length : ((s.stats && s.stats.msgs) || 0);
      h += '<tr class="' + (A.selected === sid ? 'sel' : '') + '">' +
        '<td class="adm-no">' + esc(s.spaceNo || '—') + '</td>' +
        '<td>' + esc(s.name || '我们的星河小屋') + '</td>' +
        '<td>' + members + '</td>' +
        '<td>' + photos + ' / ' + msgs + '</td>' +
        '<td class="adm-mono">' + esc(C.fmtDateTime(s.regAt || 0)) + '</td>' +
        '<td><button class="btn sm" data-sel="' + esc(sid) + '">查看</button></td></tr>';
    });
    h += '</table>';
    $('admListBody').innerHTML = h;
    $('admListBody').querySelectorAll('[data-sel]').forEach(b => {
      b.onclick = () => selectSpace(b.getAttribute('data-sel'));
    });
  }

  function selectSpace(sid) {
    A.selected = sid;
    const info = A.spaces[sid];
    if (!info) return;
    if (A.mqtt) A.mqtt.subscribe([C.topics.state(sid), C.topics.blobWild(sid)]);
    renderList();
    renderDetail();
    requestMissingPhotos();
  }

  /** 选中的空间里有还没拿到的照片：向在线的设备要（4 秒重试一次，对方上线后会自动补齐） */
  function requestMissingPhotos() {
    const sid = A.selected;
    if (!sid || !A.spaces[sid]) return;
    const st = A.states[sid];
    if (!st) return;
    (st.photos || []).filter(p => p && !p.deleted).forEach(p => requestPhoto(sid, p.id));
  }

  function renderDetail() {
    const sid = A.selected;
    const info = sid && A.spaces[sid];
    if (!info) { $('admDetail').innerHTML = ''; return; }
    const st = A.states[sid];
    if (!st) {
      $('admDetail').innerHTML = '<div class="card"><div class="sec">⏳ 正在读取空间数据…</div>' +
        '<div class="muted">已经订阅了这个空间的状态主题（保留消息），如果一直读不到，说明这个空间还没发布过状态，或两端的 App/网页都没打开过。</div></div>';
      return;
    }
    const nick = nicksOf(info, st);
    const photos = (st.photos || []).filter(p => p && !p.deleted).sort((a, b) => (b.ts || 0) - (a.ts || 0));
    const msgs = messagesOf(st).slice().sort((a, b) => (a.ts || 0) - (b.ts || 0));
    let h = '';
    h += '<div class="card"><div class="sec">📦 ' + esc(info.name || (st.meta && st.meta.spaceName) || '我们的星河小屋') +
      ' <span class="grow"></span><span class="adm-no">' + esc(info.spaceNo || '') + '</span></div>' +
      '<div class="adm-note">空间 ID：<span class="adm-mono">' + esc(sid) + '</span><br>' +
      '成员：' + (info.members || []).map(m => esc(m.nick || 'TA') + (C.AVATAR_EMOJI[m.av] ? ' ' + C.AVATAR_EMOJI[m.av] : '')).join(' · ') + '<br>' +
      '在一起：' + esc((st.meta && st.meta.togetherSince) || '未设置') + ' · 封面照片：' + esc((st.meta && st.meta.coverPhotoId) || '无') + '<br>' +
      '照片 ' + photos.length + ' 张 · 留言 ' + msgs.length + ' 条 · 纪念日 ' + ((st.anniversaries || []).filter(a => a && !a.deleted).length) +
      ' 个 · 足迹 ' + ((st.places || []).filter(p => p && !p.deleted).length) + ' 个 · 时间轴 ' + ((st.events || []).filter(e => e && !e.deleted).length) + ' 条' +
      '</div></div>';

    // 位置
    const loc = st.locations || {};
    const locKeys = Object.keys(loc).filter(k => loc[k] && loc[k].point && loc[k].mode !== 'off');
    if (locKeys.length) {
      h += '<div class="card"><div class="sec">📍 位置</div>';
      locKeys.forEach(k => {
        const l = loc[k], p = l.point;
        h += '<div class="adm-note">' + esc(nick[k] || k.slice(0, 6)) + '：' + esc(p.city || '未知城市') +
          ' · <span class="adm-mono">' + (+p.lat).toFixed(5) + ', ' + (+p.lon).toFixed(5) + '</span>' +
          ' · ' + esc(C.fmtDateTime(p.ts || l.updatedAt || 0)) + '</div>';
      });
      h += '</div>';
    }

    // 留言
    h += '<div class="card"><div class="sec">💬 留言（' + msgs.length + '）</div>';
    if (msgs.length) {
      h += msgs.slice(-80).map(m => '<div class="adm-msg"><b>' + esc(nick[m.from] || 'TA') + '</b> ' +
        esc(m.type === 'photo' ? '[照片]' : (m.type === 'poke' ? '💗 想你一下' : (m.type === 'checkin' ? '✅ 签到' : (m.text || '')))) +
        ' <span class="adm-mono">' + esc(C.fmtDateTime(m.ts || 0)) + '</span></div>').join('');
    } else h += '<div class="muted">还没有留言</div>';
    h += '</div>';

    // 照片
    h += '<div class="card"><div class="sec">📸 照片（' + photos.length + '） <span class="grow"></span>' +
      '<button class="chip tap" id="admReqAll">重新拉取</button></div>';
    if (!photos.length) h += '<div class="muted">还没有照片</div>';
    else {
      h += '<div class="adm-photos">';
      photos.forEach(p => {
        const pk = photoKey(sid, p.id);
        const b = A.blobs[pk];
        if (b) h += '<img src="' + b.url + '" alt="" data-big="' + pk + '">';
        else h += '<div class="ph">' + (A.asm[pk] ? ('接收 ' + Math.round(A.asm[pk].have / A.asm[pk].total * 100) + '%') : '待拉取') + '</div>';
      });
      h += '</div><div class="adm-note mt10">照片本体不在中转节点上：需要空间里至少有一台设备（App 或网页）在线，后台向它要一份才能看到。</div>';
    }
    h += '</div>';

    // 纪念日 & 时间轴
    const annivs = (st.anniversaries || []).filter(a => a && !a.deleted);
    const events = (st.events || []).filter(e => e && !e.deleted);
    h += '<div class="card"><div class="sec">🎂 纪念日 / 🕰️ 时间轴</div>';
    if (annivs.length) h += annivs.map(a => '<div class="adm-msg">🎂 ' + esc(a.title || '') + ' · <span class="adm-mono">' + esc(a.date || '') + '</span>' + (a.yearly ? ' · 每年' : '') + '</div>').join('');
    if (events.length) h += events.slice().sort((a, b) => (a.ts || 0) - (b.ts || 0)).map(e => '<div class="adm-msg">🕰️ ' + esc(e.title || '') + ' · <span class="adm-mono">' + esc(C.fmtDateTime(e.ts || 0)) + '</span></div>').join('');
    if (!annivs.length && !events.length) h += '<div class="muted">还没有</div>';
    h += '</div>';

    if (st.filmRoom && st.filmRoom.active) {
      h += '<div class="card"><div class="sec">🎬 正在一起看</div><div class="adm-note">' + esc(st.filmRoom.title || '') +
        ' · ' + esc(st.filmRoom.kind || '') + ' · ' + (st.filmRoom.playing ? '播放中' : '暂停') + '</div></div>';
    }
    $('admDetail').innerHTML = h;
    const reqAll = $('admReqAll');
    if (reqAll) reqAll.onclick = () => { photos.forEach(p => { delete A.reqAt[photoKey(sid, p.id)]; requestPhoto(sid, p.id); }); };
    $('admDetail').querySelectorAll('img[data-big]').forEach(img => {
      img.onclick = () => { window.open(img.src, '_blank'); };
    });
  }

  // ---------------- 启动 ----------------
  function init() {
    if (!C) { document.body.innerHTML = '<div class="card" style="margin:20px"><div class="sec">😢 脚本加载失败</div></div>'; return; }
    if (!globalThis.crypto || !globalThis.crypto.subtle) {
      $('admListBody').textContent = '需要 https:// 打开（WebCrypto 只在 https / localhost 可用）';
      return;
    }
    $('admPwd').value = A.pwd;
    $('admGo').onclick = connect;
    $('admPwd').onkeydown = e => { if (e.key === 'Enter') connect(); };
    setInterval(() => { requestMissingPhotos(); }, 4000);
    if (A.pwd) connect();
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();
})();
