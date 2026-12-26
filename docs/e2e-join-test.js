/*
 * E2E 互通测试（Node 端模拟「加入方」）：
 *   node e2e-join-test.js <邀请码>
 * 流程：发送 JoinRequest → 等待邀请方同意 → ECDH+HKDF 解密 BindPayload → 用空间密钥连接空间 → 发布 presence/state → 校验能读到对方加密状态
 */
const fs = require('fs');
const path = require('path');
eval(fs.readFileSync(path.join(__dirname, 'core.js'), 'utf8'));
const C = globalThis.OSCore;
const log = (...a) => console.log(new Date().toISOString().slice(11, 19), ...a);

const code = process.argv[2];
if (!code) { console.log('usage: node e2e-join-test.js <invite-code>'); process.exit(2); }

const BROKER = 'wss://broker.emqx.io:8084/mqtt';

(async () => {
  const ec = await C.genEcKey();
  const userId = C.genUserId();
  const inv = await C.inviteTopic(code);
  const respTopic = C.inviteRespTopic(inv, userId);
  const req = {
    v: 1, userId, nickname: '网页版TA', avatar: 'cat', signature: '来自 Node 的互通测试',
    ecdhPub: ec.pubB64, nonce: C.bytesToB64u(C.rand(16)), ts: Date.now()
  };
  log('joiner userId=' + userId, 'inviteTopic=' + inv);

  let done = false;
  const jm = new C.Mqtt(BROKER, 'os_node_join_' + userId, {
    keepAlive: 45,
    onConnected: () => { log('join client connected'); sendReq(); },
    onMessage: (t, p) => { if (t === respTopic) onResp(p); }
  });
  const sendReq = () => { req.ts = Date.now(); jm.publish(inv, C.utf8(JSON.stringify(req)), false); log('JoinRequest sent'); };
  jm.subscribe([respTopic]);
  jm.start();
  const iv = setInterval(() => { if (!done && jm.connected) sendReq(); }, 4000);

  async function onResp(payload) {
    if (done) return;
    let resp;
    try { resp = JSON.parse(C.fromUtf8(payload)); } catch (e) { return; }
    log('JoinResponse ok=' + resp.ok + ' reason=' + (resp.reason || ''));
    if (!resp.ok || !resp.ecdhPub || !resp.payload) return;
    const shared = await C.ecdh(ec.priv, resp.ecdhPub);
    const session = await C.hkdf(shared, C.b64uToBytes(resp.nonce), 'ourspace-bind-v1', 32);
    const plain = await C.aesDec(session, C.b64uToBytes(resp.payload), 'bind-v1');
    if (!plain) { log('BIND_DECRYPT_FAILED'); return; }
    const bind = JSON.parse(C.fromUtf8(plain));
    log('BIND_OK spaceId=' + bind.spaceId + ' inviter=' + bind.inviter.nickname + ' keyLen=' + C.b64uToBytes(bind.spaceKey).length);
    done = true;
    clearInterval(iv);
    jm.stop();
    await joinSpace(bind, userId);
  }

  async function joinSpace(bind, uid) {
    const sid = bind.spaceId;
    const key = C.b64uToBytes(bind.spaceKey);
    const sm = new C.Mqtt(BROKER, 'os_node_space_' + uid, {
      keepAlive: 45,
      onConnected: async () => {
        log('space client connected');
        const presence = { userId: uid, online: true, status: 'study', statusText: '在写代码', tz: 'Asia/Shanghai', city: '上海', ts: Date.now() };
        sm.publish(C.topics.presence(sid, uid), await C.aesEnc(key, C.utf8(JSON.stringify(presence)), 'presence'), true);
        const now = Date.now();
        const st = C.defaultState();
        st.profiles[uid] = { userId: uid, nickname: '网页版TA', avatar: 'cat', birthday: '', city: '上海', tz: 'Asia/Shanghai', signature: '来自 Node 的互通测试', status: 'study', statusText: '在写代码', favColor: '#FF9EBB', updatedAt: now };
        st.messages = [{ id: C.genId(), from: uid, ts: now, type: 'text', text: '来自另一端的加密留言 💌', extra: '' }];
        st.meta = Object.assign({}, bind.meta || {}, { updatedAt: now });
        sm.publish(C.topics.state(sid), await C.aesEnc(key, C.utf8(JSON.stringify(st)), 'state'), true);
        log('published presence + state (encrypted)');
        // 回读 retained state，验证能解密并包含邀请方资料
        setTimeout(async () => {
          const dec = await C.aesDec(key, stateRaw, 'state');
          if (!dec) { log('STATE_DECRYPT_FAILED'); return; }
          const remote = JSON.parse(C.fromUtf8(dec));
          const names = Object.keys(remote.profiles || {}).map(k => remote.profiles[k].nickname);
          const hasInviter = Object.keys(remote.profiles || {}).some(k => k === bind.inviter.userId);
          const hasMsg = (remote.messages || []).some(m => m.from === uid);
          log('STATE_DECRYPT_OK profiles=' + JSON.stringify(names) + ' hasInviter=' + hasInviter + ' hasMyMsg=' + hasMsg);
          if (hasInviter && hasMsg) { log('INTEROP_OK'); process.exit(0); }
          else log('INTEROP_INCOMPLETE');
        }, 2500);
      },
      onMessage: (t, p) => { if (t === C.topics.state(sid)) { stateRaw = p; log('state received (' + p.length + ' bytes)'); } }
    });
    let stateRaw = null;
    sm.subscribe([C.topics.state(sid), C.topics.presenceAll(sid)]);
    sm.start();
  }

  setTimeout(() => { log('TIMEOUT'); process.exit(1); }, 90000);
})();
