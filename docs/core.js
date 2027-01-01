/*
 * OurSpace Web 核心协议层（与 Android App 完全互通）
 *  - AES-256-GCM（格式 ver(1)=1 | nonce(12) | ciphertext+tag(16)）
 *  - ECDH P-256（SPKI x509 公钥 / 32 字节共享密钥）与 HKDF-SHA256
 *  - MQTT 3.1.1 over WebSocket（QoS0 + 保留消息 + 遗嘱消息）
 *  - SharedState CRDT 合并（LWW + 墓碑 + 消息并集）
 */
(function () {
  'use strict';
  const enc = new TextEncoder(), dec = new TextDecoder();
  const subtle = globalThis.crypto.subtle;

  // ---------------- 字节工具 ----------------
  function rand(n) { const b = new Uint8Array(n); globalThis.crypto.getRandomValues(b); return b; }
  function bytesToB64u(bytes) {
    const u = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
    let s = '';
    for (let i = 0; i < u.length; i += 0x8000) s += String.fromCharCode.apply(null, u.subarray(i, i + 0x8000));
    return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  }
  function b64uToBytes(str) {
    let s = str.replace(/-/g, '+').replace(/_/g, '/');
    while (s.length % 4) s += '=';
    const bin = atob(s), out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  }
  const bytesToHex = b => Array.from(b).map(x => x.toString(16).padStart(2, '0')).join('');
  function concat() { let len = 0; for (let i = 0; i < arguments.length; i++) len += arguments[i].length; const out = new Uint8Array(len); let p = 0; for (let i = 0; i < arguments.length; i++) { out.set(arguments[i], p); p += arguments[i].length; } return out; }
  const u16 = n => new Uint8Array([(n >> 8) & 255, n & 255]);
  const readU16 = (b, p) => ((b[p] & 255) << 8) | (b[p + 1] & 255);
  const u32 = n => new Uint8Array([(n >>> 24) & 255, (n >>> 16) & 255, (n >>> 8) & 255, n & 255]);
  async function sha256(bytes) { return new Uint8Array(await subtle.digest('SHA-256', bytes)); }
  const sha256Hex = async s => bytesToHex(await sha256(enc.encode(s)));
  const utf8 = s => enc.encode(s);
  const fromUtf8 = b => dec.decode(b);

  // ---------------- 加密 ----------------
  async function importAes(raw, usage) { return subtle.importKey('raw', raw, { name: 'AES-GCM' }, false, [usage]); }
  async function aesEnc(keyBytes, plainBytes, aad) {
    const nonce = rand(12);
    const ct = new Uint8Array(await subtle.encrypt({ name: 'AES-GCM', iv: nonce, additionalData: utf8(aad), tagLength: 128 }, await importAes(keyBytes, 'encrypt'), plainBytes));
    return concat(new Uint8Array([1]), nonce, ct);
  }
  async function aesDec(keyBytes, blob, aad) {
    try {
      if (!blob || blob.length < 29 || blob[0] !== 1) return null;
      const iv = blob.slice(1, 13), ct = blob.slice(13);
      return new Uint8Array(await subtle.decrypt({ name: 'AES-GCM', iv, additionalData: utf8(aad), tagLength: 128 }, await importAes(keyBytes, 'decrypt'), ct));
    } catch (e) { return null; }
  }
  async function genEcKey() {
    const kp = await subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
    const spki = new Uint8Array(await subtle.exportKey('spki', kp.publicKey));
    return { priv: kp.privateKey, pub: spki, pubB64: bytesToB64u(spki) };
  }
  async function ecdh(myPriv, peerPubSpkiB64) {
    const peer = await subtle.importKey('spki', b64uToBytes(peerPubSpkiB64), { name: 'ECDH', namedCurve: 'P-256' }, false, []);
    return new Uint8Array(await subtle.deriveBits({ name: 'ECDH', public: peer }, myPriv, 256));
  }
  async function hkdf(ikm, salt, info, len) {
    len = len || 32;
    const key = await subtle.importKey('raw', ikm, 'HKDF', false, ['deriveBits']);
    return new Uint8Array(await subtle.deriveBits({ name: 'HKDF', hash: 'SHA-256', salt, info: utf8(info) }, key, len * 8));
  }
  const INV_ALPH = '23456789ABCDEFGHJKMNPQRSTUVWXYZ';
  function genInviteCode() { let s = ''; const r = rand(8); for (let i = 0; i < 8; i++) s += INV_ALPH[r[i] % INV_ALPH.length]; return s.slice(0, 4) + '-' + s.slice(4); }
  const normalizeCode = raw => (raw || '').toUpperCase().split('').filter(ch => INV_ALPH.includes(ch)).join('');
  /** 从各种粘贴内容里提取 8 位邀请码（纯码 / 邀请链接 ?invite= / ?code= / 分享文案） */
  function extractCode(raw) {
    const s = String(raw == null ? '' : raw).trim();
    if (!s) return '';
    const low = s.toLowerCase();
    let marked = null;
    const i = low.indexOf('invite=');
    const j = low.indexOf('code=');
    if (i >= 0) marked = s.slice(i + 7);
    else if (j >= 0) marked = s.slice(j + 5);
    if (marked != null) marked = marked.split('&')[0].split('#')[0];
    const m = /([2-9A-HJ-NP-Z]{4})[\s-]?([2-9A-HJ-NP-Z]{4})/.exec((marked != null ? marked : s).toUpperCase());
    if (m) return m[1] + m[2];
    return normalizeCode(marked != null ? marked : s);
  }
  const formatCode = raw => { const n = normalizeCode(raw); return n.length > 4 ? n.slice(0, 4) + '-' + n.slice(4, 8) : n; };
  const inviteTopic = async code => 'os/v1/i/' + (await sha256Hex('os-invite-v1|' + normalizeCode(code))).slice(0, 28);
  const inviteRespTopic = (inv, toUser) => inv + '/r/' + toUser;
  const genUserId = () => bytesToHex(rand(8));
  const genSpaceId = () => bytesToHex(rand(16));
  const genSpaceKey = () => rand(32);
  const genId = () => bytesToHex(rand(8));

  /**
   * 空间编号：由 spaceId 派生的 8 位数字（两边算出来完全一致，不需要同步），
   * 显示成 4+4，例如「4821 7390」。算法必须与 App 端 SpaceAdmin.spaceNo 一致。
   */
  async function spaceNo(spaceId) {
    var h = await sha256(utf8(String(spaceId == null ? '' : spaceId)));
    var n = ((h[0] << 24) | (h[1] << 16) | (h[2] << 8) | h[3]) >>> 0;
    var s = String(n % 100000000);
    while (s.length < 8) s = '0' + s;
    return s.slice(0, 4) + ' ' + s.slice(4);
  }
  /** 管理口令 -> 管理密钥（后台登记表用；没有口令谁也解不开登记表） */
  async function adminKey(pwd) {
    return sha256(utf8('os-admin-v1|' + String(pwd == null ? '' : pwd)));
  }
  const adminRegTopic = spaceId => 'os/v1/admin/reg/' + spaceId;
  const ADMIN_REG_AAD = 'admin-reg';

  /* ---------------- 账号体系：与 App core/Account.kt 逐字节一致 ---------------- */
  const ACCT_PREFIX = 'OS-';
  const ACCT_ITER = 210000;
  const ACCT_AAD = 'acct-vault';
  const ACCT_RC_AAD = 'acct-rc';
  const RC_ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
  const RC_LEN = 12;
  function hexToBytes(s) {
    const out = new Uint8Array((s || '').length / 2);
    for (let i = 0; i < out.length; i++) out[i] = parseInt(s.substr(i * 2, 2), 16);
    return out;
  }
  function genAccount() {
    const r = rand(6);
    let s = ACCT_PREFIX;
    for (let i = 0; i < 6; i++) s += String(r[i] % 10);
    return s;
  }
  function normalizeAccount(raw) {
    let t = String(raw == null ? '' : raw).trim().toUpperCase().replace(/ /g, '').replace(/－/g, '-');
    if (t.startsWith(ACCT_PREFIX)) return t;
    if (t.startsWith('OS')) return ACCT_PREFIX + t.slice(2).replace(/^-+/, '');
    return /^\d{6}$/.test(t) ? ACCT_PREFIX + t : t;
  }
  const isAccount = s => /^OS-\d{6}$/.test(normalizeAccount(s));
  const accountTopic = async account => 'os/v1/acct/' + (await sha256Hex('os-acct-v1|' + normalizeAccount(account))).slice(0, 28);
  const accountRcTopic = async account => (await accountTopic(account)) + '/rc';
  const genSalt = () => bytesToHex(rand(16));
  async function pbkdf2(password, saltHex, iter) {
    const k = await subtle.importKey('raw', enc.encode(String(password)), 'PBKDF2', false, ['deriveBits']);
    const bits = await subtle.deriveBits({ name: 'PBKDF2', salt: hexToBytes(saltHex), iterations: iter || ACCT_ITER, hash: 'SHA-256' }, k, 256);
    return new Uint8Array(bits);
  }
  const pwKey = (password, saltHex) => pbkdf2(password, saltHex);
  const pwCheck = async key => sha256Hex('os-pw-v1|' + bytesToHex(key));
  function passwordProblem(pw) {
    pw = String(pw == null ? '' : pw);
    if (pw.length < 8) return '密码至少 8 位';
    if (pw.length > 64) return '密码太长了（64 位以内）';
    return null;
  }
  function passwordHint(pw) {
    pw = String(pw == null ? '' : pw);
    const mix = /\d/.test(pw) && /[^\d]/.test(pw);
    if (pw.length >= 12 && mix) return '强度：强 👍';
    if (pw.length >= 8 && mix) return '强度：还可以';
    if (pw.length >= 8) return '强度：一般（建议加数字/字母混合）';
    return '至少 8 位';
  }
  function genRecoveryCode() {
    const r = rand(RC_LEN);
    let s = '';
    for (let i = 0; i < RC_LEN; i++) s += RC_ALPHABET[r[i] % RC_ALPHABET.length];
    return s.slice(0, 4) + '-' + s.slice(4, 8) + '-' + s.slice(8, 12);
  }
  const normalizeRecoveryCode = raw => String(raw == null ? '' : raw).trim().toUpperCase().split('').filter(c => RC_ALPHABET.indexOf(c) >= 0).join('');
  const rcKey = (code, saltHex) => pbkdf2(normalizeRecoveryCode(code), saltHex);
  async function sealVault(key, vault, saltHex, aad) {
    const ct = await aesEnc(key, utf8(JSON.stringify(vault)), aad || ACCT_AAD);
    return JSON.stringify({ v: 1, salt: saltHex, ct: bytesToB64u(ct) });
  }
  async function openVault(key, envelopeJson, aad) {
    try {
      const env = JSON.parse(envelopeJson);
      if (!env || !env.ct) return null;
      const pt = await aesDec(key, b64uToBytes(env.ct), aad || ACCT_AAD);
      return pt ? JSON.parse(fromUtf8(pt)) : null;
    } catch (e) { return null; }
  }
  async function sealRecovery(code, vault, rcSaltHex) {
    const key = await rcKey(code, rcSaltHex);
    return sealVault(key, vault, rcSaltHex, ACCT_RC_AAD);
  }
  async function openRecovery(code, envelopeJson) {
    try {
      const env = JSON.parse(envelopeJson);
      if (!env || !env.ct) return null;
      const key = await rcKey(code, env.salt);
      return await openVault(key, envelopeJson, ACCT_RC_AAD);
    } catch (e) { return null; }
  }
  const topics = {
    state: id => `os/v1/s/${id}/state`,
    presence: (id, uid) => `os/v1/s/${id}/p/${uid}`,
    presenceAll: id => `os/v1/s/${id}/p/+`,
    blob: (id, pid, idx) => `os/v1/s/${id}/b/${pid}/${idx}`,
    blobWild: id => `os/v1/s/${id}/b/#`,
    room: id => `os/v1/s/${id}/room`,
    ack: id => `os/v1/s/${id}/ack`
  };

  // ---------------- MQTT 3.1.1 over WebSocket ----------------
  class Mqtt {
    constructor(url, clientId, opts) {
      opts = opts || {};
      this.url = url; this.clientId = clientId;
      this.willTopic = opts.willTopic || null; this.willPayload = opts.willPayload || null; this.willRetain = !!opts.willRetain;
      this.keepAlive = opts.keepAlive || 45;
      this.topics = new Set(); this.ws = null; this.connected = false; this.stopped = true;
      this.onConnected = opts.onConnected || (() => {});
      this.onMessage = opts.onMessage || (() => {});
      this.onDisconnected = opts.onDisconnected || (() => {});
      this._buf = new Uint8Array(0); this._attempt = 0; this._pingTimer = null; this._reconnectTimer = null; this._lastPingResp = 0;
    }
    start() { if (!this.stopped) return; this.stopped = false; this._attempt = 0; this._open(); }
    stop() {
      this.stopped = true; clearTimeout(this._reconnectTimer); clearInterval(this._pingTimer); this.connected = false;
      try { if (this.ws) { this.ws.send(this._pkt(0xE0, new Uint8Array(0))); this.ws.close(); } } catch (e) { }
      this.ws = null;
    }
    subscribe(list) {
      list.forEach(t => this.topics.add(t));
      if (this.connected) this._sendSubscribe(list);
    }
    unsubscribe(list) {
      list.forEach(t => this.topics.delete(t));
      if (this.connected) this._sendUnsubscribe(list);
    }
    publish(topic, payload, retain) {
      if (!this.connected || !this.ws) return false;
      try { this.ws.send(this._encodePublish(topic, payload, !!retain)); return true; } catch (e) { return false; }
    }
    _open() {
      let ws;
      try { ws = new WebSocket(this.url, 'mqtt'); } catch (e) { this._scheduleReconnect(); return; }
      ws.binaryType = 'arraybuffer';
      this.ws = ws;
      ws.onopen = () => { if (this.ws === ws) { try { ws.send(this._encodeConnect()); } catch (e) { } } };
      ws.onmessage = ev => { if (this.ws !== ws) return; this._buf = concat(this._buf, new Uint8Array(ev.data)); this._parse(); };
      ws.onclose = () => { if (this.ws === ws) this._drop('closed'); };
      ws.onerror = () => { if (this.ws === ws) this._drop('error'); };
    }
    _scheduleReconnect() {
      if (this.stopped || this._reconnectTimer) return;
      this._attempt++;
      const delay = Math.min(15000, 1000 * Math.pow(2, Math.min(this._attempt - 1, 4)));
      this._reconnectTimer = setTimeout(() => { this._reconnectTimer = null; if (!this.stopped) this._open(); }, delay);
    }
    _drop(reason) {
      const was = this.connected || this.ws != null;
      this.connected = false; clearInterval(this._pingTimer);
      const old = this.ws; this.ws = null;
      try { if (old) old.close(); } catch (e) { }
      if (was) this.onDisconnected(reason);
      this._scheduleReconnect();
    }
    _pkt(first, body) {
      let len = body.length; const lb = [];
      do { let b = len & 0x7f; len >>>= 7; if (len > 0) b |= 0x80; lb.push(b); } while (len > 0);
      const out = new Uint8Array(1 + lb.length + body.length);
      out[0] = first; out.set(lb, 1); out.set(body, 1 + lb.length); return out;
    }
    _str(s) { const b = utf8(s); return concat(u16(b.length), b); }
    _encodeConnect() {
      let flags = 0x02;
      if (this.willTopic && this.willPayload) { flags |= 0x04; if (this.willRetain) flags |= 0x20; }
      const parts = [this._str('MQTT'), new Uint8Array([4, flags]), u16(this.keepAlive), this._str(this.clientId)];
      if (this.willTopic && this.willPayload) parts.push(this._str(this.willTopic), u16(this.willPayload.length), this.willPayload);
      return this._pkt(0x10, concat.apply(null, parts));
    }
    _encodePublish(topic, payload, retain) { return this._pkt(0x30 | (retain ? 1 : 0), concat(this._str(topic), payload)); }
    _sendSubscribe(list) {
      if (!list.length || !this.ws) return;
      const parts = [u16(1)];
      list.forEach(t => parts.push(concat(this._str(t), new Uint8Array([0]))));
      try { this.ws.send(this._pkt(0x82, concat.apply(null, parts))); } catch (e) { }
    }
    _sendUnsubscribe(list) {
      if (!list.length || !this.ws) return;
      const parts = [u16(2)];
      list.forEach(t => parts.push(this._str(t)));
      try { this.ws.send(this._pkt(0xA2, concat.apply(null, parts))); } catch (e) { }
    }
    _parse() {
      while (true) {
        const buf = this._buf; if (buf.length < 2) return;
        const type = buf[0] >> 4, flags = buf[0] & 15;
        let mult = 1, rem = 0, p = 1, complete = false;
        while (p < buf.length && p <= 5) { const b = buf[p]; rem += (b & 0x7f) * mult; mult *= 128; p++; if ((b & 0x80) === 0) { complete = true; break; } }
        if (!complete) return;
        const total = p + rem; if (buf.length < total) return;
        const body = buf.slice(p, total); this._buf = buf.slice(total);
        this._handle(type, flags, body);
      }
    }
    _handle(type, flags, body) {
      if (type === 2) {
        if (body[1] === 0) {
          this.connected = true; this._attempt = 0; this._lastPingResp = Date.now();
          const all = Array.from(this.topics); if (all.length) this._sendSubscribe(all);
          clearInterval(this._pingTimer);
          this._pingTimer = setInterval(() => {
            if (!this.connected) return;
            if (Date.now() - this._lastPingResp > this.keepAlive * 2200) { this._drop('ping-timeout'); return; }
            try { this.ws.send(this._pkt(0xC0, new Uint8Array(0))); } catch (e) { }
          }, this.keepAlive * 500);
          this.onConnected();
        } else this._drop('connack-' + body[1]);
      } else if (type === 3) {
        if (body.length < 2) return;
        const tlen = readU16(body, 0);
        const topic = fromUtf8(body.slice(2, 2 + tlen));
        let pos = 2 + tlen;
        const qos = (flags >> 1) & 3; if (qos > 0) pos += 2;
        this.onMessage(topic, body.slice(pos), (flags & 1) === 1);
      } else if (type === 13) { this._lastPingResp = Date.now(); }
    }
  }

  // ---------------- SharedState / CRDT（与 App 的 Merge.kt 一致） ----------------
  function defaultRoom() {
    return { active: false, title: '', url: '', kind: 'url', fileSig: '', videoId: '', videoHash: '', videoSize: 0, videoOwner: '', playing: false, posMs: 0, anchorTs: 0, speed: 1, version: 0, actor: '', waiting: false, waitingUser: '', ended: false, endedBy: [], updatedAt: 0 };
  }
  function defaultState() {
    return {
      meta: { spaceName: '我们的星河小屋', togetherSince: '', metSince: '', nextMeet: '', coverPhotoId: '', updatedAt: 0 },
      profiles: {}, anniversaries: [], messages: [], photos: [], places: [], events: [], checkins: [], locations: {},
      filmRoom: defaultRoom(), filmHistory: [], quickPrefs: {}, tombstones: [], unbound: false, unboundAt: 0, leftUsers: []
    };
  }
  function mergeLww(a, b, prefix, tombs, takeN, sortKey) {
    const map = new Map();
    (a || []).forEach(x => map.set(x.id, x));
    (b || []).forEach(x => { const cur = map.get(x.id); if (!cur || (x.updatedAt || 0) > (cur.updatedAt || 0)) map.set(x.id, x); });
    let out = Array.from(map.values()).filter(x => !x.deleted && !(x.updatedAt || 0) <= (tombs[prefix + x.id] || 0));
    if (sortKey) out.sort((x, y) => (x[sortKey] || 0) - (y[sortKey] || 0));
    if (takeN) out = out.slice(-takeN);
    return out;
  }
  /** 观影记录：同一场片两边各自打的分 / 留的言按 userId 求并集，整条按 updatedAt 取新会互相覆盖 */
  function mergeFilms(a, b, tombs) {
    const map = new Map();
    (a || []).forEach(x => { if (x && x.id) map.set(x.id, x); });
    (b || []).forEach(x => {
      if (!x || !x.id) return;
      const cur = map.get(x.id);
      map.set(x.id, cur ? unionFilm(cur, x) : x);
    });
    const out = Array.from(map.values()).filter(x => !x.deleted && !((x.updatedAt || 0) <= (tombs['film:' + x.id] || 0)));
    out.sort((x, y) => (x.ts || 0) - (y.ts || 0));
    return out.slice(-90);
  }
  function unionFilm(x, y) {
    const base = (y.updatedAt || 0) > (x.updatedAt || 0) ? y : x;
    const other = base === y ? x : y;
    const out = Object.assign({}, base);
    const scores = Object.assign({}, other.scores || {});
    Object.keys(base.scores || {}).forEach(k => { const v = base.scores[k]; if (v || !(k in scores)) scores[k] = v; });
    out.scores = scores;
    const notes = Object.assign({}, other.notes || {});
    Object.keys(base.notes || {}).forEach(k => { const v = base.notes[k]; if ((v && String(v).trim()) || !(k in notes)) notes[k] = v; });
    out.notes = notes;
    out.watchedBoth = !!(x.watchedBoth || y.watchedBoth);
    out.watchedSec = Math.max(x.watchedSec || 0, y.watchedSec || 0);
    out.frame = base.frame || other.frame || '';
    out.updatedAt = Math.max(x.updatedAt || 0, y.updatedAt || 0);
    return out;
  }
  function merge(a, b) {
    if (!a) return JSON.parse(JSON.stringify(b));
    if (!b) return JSON.parse(JSON.stringify(a));
    const tombs = {};
    (a.tombstones || []).concat(b.tombstones || []).forEach(t => { if (!(t.key in tombs) || t.updatedAt > tombs[t.key]) tombs[t.key] = t.updatedAt; });
    const out = defaultState();
    out.meta = (b.meta && (b.meta.updatedAt || 0) > ((a.meta && a.meta.updatedAt) || 0)) ? b.meta : a.meta;
    out.profiles = Object.assign({}, a.profiles || {});
    Object.keys(b.profiles || {}).forEach(k => { const c = out.profiles[k]; if (!c || (b.profiles[k].updatedAt || 0) > (c.updatedAt || 0)) out.profiles[k] = b.profiles[k]; });
    out.anniversaries = mergeLww(a.anniversaries, b.anniversaries, 'anniv:', tombs);
    out.photos = mergeLww(a.photos, b.photos, 'photo:', tombs, 90, 'ts');
    out.places = mergeLww(a.places, b.places, 'place:', tombs);
    out.events = mergeLww(a.events, b.events, 'event:', tombs, 90, 'ts');
    const msgs = new Map(); (a.messages || []).concat(b.messages || []).forEach(m => msgs.set(m.id, m));
    out.messages = Array.from(msgs.values()).sort((x, y) => x.ts - y.ts).slice(-150);
    const chk = new Map(); (a.checkins || []).concat(b.checkins || []).forEach(c => chk.set(c.id, c));
    out.checkins = Array.from(chk.values()).sort((x, y) => x.ts - y.ts).slice(-200);
    out.locations = Object.assign({}, a.locations || {});
    Object.keys(b.locations || {}).forEach(k => { const c = out.locations[k]; if (!c || (b.locations[k].updatedAt || 0) > (c.updatedAt || 0)) out.locations[k] = b.locations[k]; });
    const ra = a.filmRoom || defaultRoom(), rb = b.filmRoom || defaultRoom();
    const roomWinner = (rb.version > ra.version || (rb.version === ra.version && (rb.updatedAt || 0) > (ra.updatedAt || 0))) ? rb : ra;
    const endedBy = Array.from(new Set([].concat(ra.endedBy || [], rb.endedBy || []))).sort();
    out.filmRoom = Object.assign({}, roomWinner, { endedBy });
    out.filmHistory = mergeFilms(a.filmHistory, b.filmHistory, tombs);
    out.quickPrefs = Object.assign({}, a.quickPrefs || {});
    Object.keys(b.quickPrefs || {}).forEach(k => { const c = out.quickPrefs[k]; if (!c || (b.quickPrefs[k].updatedAt || 0) > (c.updatedAt || 0)) out.quickPrefs[k] = b.quickPrefs[k]; });
    out.tombstones = Object.keys(tombs).map(k => ({ key: k, updatedAt: tombs[k] })).sort((x, y) => x.updatedAt - y.updatedAt).slice(-400);
    out.unbound = !!(a.unbound || b.unbound);
    out.unboundAt = Math.max(a.unboundAt || 0, b.unboundAt || 0);
    out.leftUsers = Array.from(new Set([].concat(a.leftUsers || [], b.leftUsers || []).filter(function (x) { return !!x; })));
    return out;
  }

  // ---------------- 小工具 ----------------
  const pad2 = n => String(n).padStart(2, '0');
  function todayStr(d) { d = d || new Date(); return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`; }
  function parseDate(s) { if (!s) return null; const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(s); return m ? new Date(+m[1], +m[2] - 1, +m[3]) : null; }
  function daysSince(s) { const d = parseDate(s); if (!d) return null; const t = new Date(); const a = new Date(d.getFullYear(), d.getMonth(), d.getDate()), b = new Date(t.getFullYear(), t.getMonth(), t.getDate()); return Math.round((b - a) / 86400000); }
  function daysUntil(s) { const d = parseDate(s); if (!d) return null; const t = new Date(); const a = new Date(d.getFullYear(), d.getMonth(), d.getDate()), b = new Date(t.getFullYear(), t.getMonth(), t.getDate()); return Math.round((a - b) / 86400000); }
  function nextAnniversary(s) {
    const d = parseDate(s); if (!d) return null;
    const t = new Date(); const today = new Date(t.getFullYear(), t.getMonth(), t.getDate());
    if (d > today) return { days: Math.round((d - today) / 86400000), nth: 1 };
    let y = t.getFullYear(); let next = new Date(y, d.getMonth(), d.getDate());
    if (next < today) { y++; next = new Date(y, d.getMonth(), d.getDate()); }
    return { days: Math.round((next - today) / 86400000), nth: y - d.getFullYear() };
  }
  function haversineKm(lat1, lon1, lat2, lon2) {
    const R = 6371.0088, toRad = x => x * Math.PI / 180;
    const dLat = toRad(lat2 - lat1), dLon = toRad(lon2 - lon1);
    const a = Math.sin(dLat / 2) ** 2 + Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLon / 2) ** 2;
    return 2 * R * Math.asin(Math.sqrt(Math.min(1, a)));
  }
  const tzId = () => { try { return Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Shanghai'; } catch (e) { return 'Asia/Shanghai'; } };
  function tzOffsetMin(tz, date) {
    try {
      const dtf = new Intl.DateTimeFormat('en-US', { timeZone: tz, hour12: false, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit' });
      const parts = {}; dtf.formatToParts(date || new Date()).forEach(p => parts[p.type] = p.value);
      const asUTC = Date.UTC(+parts.year, +parts.month - 1, +parts.day, +parts.hour % 24, +parts.minute, +parts.second);
      return Math.round((asUTC - (date || new Date()).getTime()) / 60000);
    } catch (e) { return -new Date().getTimezoneOffset(); }
  }
  function timeInZone(tz, withSec, date) {
    try {
      const opt = { timeZone: tz, hour12: false, hour: '2-digit', minute: '2-digit' }; if (withSec) opt.second = '2-digit';
      const parts = new Intl.DateTimeFormat('zh-CN', opt).formatToParts(date || new Date());
      const o = {}; parts.forEach(p => o[p.type] = p.value);
      return (o.hour === '24' ? '00' : o.hour) + ':' + o.minute + (withSec ? ':' + o.second : '');
    } catch (e) { return '--:--'; }
  }
  function dateInZone(tz, date) {
    try { return new Intl.DateTimeFormat('zh-CN', { timeZone: tz, month: 'numeric', day: 'numeric', weekday: 'short' }).format(date || new Date()); } catch (e) { return ''; }
  }
  function hourInZone(tz, date) {
    try { return +new Intl.DateTimeFormat('en-US', { timeZone: tz, hour12: false, hour: '2-digit' }).format(date || new Date()); } catch (e) { return new Date().getHours(); }
  }
  function offsetLabel(tz, date) {
    const m = tzOffsetMin(tz, date); const sign = m >= 0 ? '+' : '-'; const a = Math.abs(m);
    return 'UTC' + sign + Math.floor(a / 60) + (a % 60 ? ':' + pad2(a % 60) : '');
  }
  function fmtDateTime(ts) { const d = new Date(ts); return `${d.getMonth() + 1}月${d.getDate()}日 ${pad2(d.getHours())}:${pad2(d.getMinutes())}`; }
  function relTime(ts) {
    if (!ts) return '从未';
    const d = Date.now() - ts;
    if (d < 60000) return '刚刚';
    if (d < 3600000) return Math.floor(d / 60000) + ' 分钟前';
    if (d < 86400000) return Math.floor(d / 3600000) + ' 小时前';
    if (d < 7 * 86400000) return Math.floor(d / 86400000) + ' 天前';
    return fmtDateTime(ts);
  }
  const AVATAR_EMOJI = { bunny: '🐰', cat: '🐱', bear: '🐻', chick: '🐤', frog: '🐸', fox: '🦊' };
  const STATUS = {
    online: ['✨', '在线'], study: ['📖', '学习中'], class: ['📚', '上课中'], work: ['💻', '工作中'],
    eat: ['🍚', '吃饭中'], rest: ['🛋️', '休息中'], sleep: ['💤', '睡觉中'], out: ['🚶', '出门中'], miss: ['💗', '想你了']
  };
  function statusOf(k, text) { const s = STATUS[k] || ['💭', k || '在线']; return { emoji: s[0], label: (text && text.trim()) ? text.trim() : s[1] }; }

  globalThis.OSCore = {
    rand, bytesToB64u, b64uToBytes, bytesToHex, concat, u16, u32, readU16, sha256, sha256Hex, utf8, fromUtf8,
    aesEnc, aesDec, genEcKey, ecdh, hkdf, genInviteCode, normalizeCode, extractCode, formatCode, inviteTopic, inviteRespTopic,
    genUserId, genSpaceId, genSpaceKey, genId, spaceNo, adminKey, adminRegTopic, ADMIN_REG_AAD,
    ACCT_PREFIX, ACCT_ITER, ACCT_AAD, ACCT_RC_AAD, genAccount, normalizeAccount, isAccount,
    accountTopic, accountRcTopic, genSalt, pbkdf2, pwKey, pwCheck, passwordProblem, passwordHint,
    genRecoveryCode, normalizeRecoveryCode, rcKey, sealVault, openVault, sealRecovery, openRecovery,
    topics, Mqtt, defaultState, defaultRoom, merge,
    pad2, todayStr, parseDate, daysSince, daysUntil, nextAnniversary, haversineKm,
    tzId, tzOffsetMin, timeInZone, dateInZone, hourInZone, offsetLabel, fmtDateTime, relTime, AVATAR_EMOJI, STATUS, statusOf
  };
})();
