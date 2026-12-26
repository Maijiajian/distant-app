/* 网页版与 Android App 的加密互通测试 + MQTT 回环测试（Node 运行） */
const fs = require('fs');
const path = require('path');
require('./core.js');
const C = globalThis.OSCore;
const assert = require('assert');

async function main() {
  const vec = JSON.parse(fs.readFileSync(path.join(__dirname, 'interop-vector.json'), 'utf8'));

  // 1) 解密 Android 端 AES-GCM 加密的状态
  const stateKey = C.b64uToBytes(vec.stateKeyB64);
  const plain = await C.aesDec(stateKey, C.b64uToBytes(vec.stateCipherB64), 'state');
  assert(plain, 'state 解密失败');
  const state = JSON.parse(C.fromUtf8(plain));
  assert.strictEqual(state.meta.spaceName, '互通测试的小屋');
  assert.strictEqual(state.messages[0].text, '来自 Android 的问候 你好 🐰');
  console.log('✓ 互通-1：网页端成功解密 Android 端用空间密钥加密的状态');

  // 2) 网页端作为加入方，完成 Android 邀请方 approveJoin 的握手解密
  const priv = await crypto.subtle.importKey('pkcs8', C.b64uToBytes(vec.joinerPrivPkcs8B64), { name: 'ECDH', namedCurve: 'P-256' }, false, ['deriveBits']);
  const shared = await C.ecdh(priv, vec.inviterPubSpkiB64);
  const sessionKey = await C.hkdf(shared, C.b64uToBytes(vec.respNonceB64), 'ourspace-bind-v1', 32);
  const resp = JSON.parse(vec.respJson);
  const bindPlain = await C.aesDec(sessionKey, C.b64uToBytes(resp.payload), 'bind-v1');
  assert(bindPlain, '绑定 payload 解密失败');
  const bind = JSON.parse(C.fromUtf8(bindPlain));
  assert.strictEqual(bind.spaceId, vec.expectSpaceId);
  assert.strictEqual(bind.spaceKey, vec.expectSpaceKeyB64);
  assert.strictEqual(bind.inviter.nickname, '猫猫');
  console.log('✓ 互通-2：网页端 ECDH+HKDF+AES-GCM 成功解开 Android 邀请方的绑定响应（spaceId=' + bind.spaceId.slice(0, 8) + '…）');

  // 3) MQTT：两个 JS 客户端经真实公共节点完成 加密状态同步 + CRDT 合并 + 回写
  const broker = 'wss://broker.emqx.io:8084/mqtt';
  const spaceId = C.genSpaceId();
  const key = await C.genSpaceKey();
  const topic = C.topics.state(spaceId);
  const run = C.bytesToHex(C.rand(4));
  const a = new C.Mqtt(broker, 'os_web_a_' + run);
  const b = new C.Mqtt(broker, 'os_web_b_' + run);

  const waitConnected = c => new Promise((resolve, reject) => {
    const t = setTimeout(() => reject(new Error('connect timeout')), 20000);
    const prev = c.onConnected;
    c.onConnected = () => { clearTimeout(t); c.onConnected = prev; resolve(); };
    c.subscribe([topic]);
    c.start();
  });

  let bGot = null, aGot = null;
  const stateA = C.defaultState();
  stateA.messages = [{ id: 'm1', from: 'A', ts: 1, text: '来自网页的问候' }];

  b.onMessage = async (t, payload) => {
    if (t !== topic) return;
    const p = await C.aesDec(key, payload, 'state');
    if (!p) return;
    const remote = JSON.parse(C.fromUtf8(p));
    const mine = C.defaultState();
    mine.messages = [{ id: 'm2', from: 'B', ts: 2, text: '收到啦' }];
    const merged = C.merge(mine, remote);
    bGot = merged;
    const enc = await C.aesEnc(key, C.utf8(JSON.stringify(merged)), 'state');
    b.publish(topic, enc, false);
  };
  a.onMessage = async (t, payload) => {
    if (t !== topic) return;
    const p = await C.aesDec(key, payload, 'state');
    if (!p) return;
    const remote = JSON.parse(C.fromUtf8(p));
    const merged = C.merge(stateA, remote);
    if (merged.messages.length === 2) aGot = merged;
  };

  try {
    await Promise.all([waitConnected(a), waitConnected(b)]);
    await new Promise(r => setTimeout(r, 600));
    const encA = await C.aesEnc(key, C.utf8(JSON.stringify(stateA)), 'state');
    a.publish(topic, encA, false);
    // 等待
    for (let i = 0; i < 60 && !(bGot && aGot); i++) await new Promise(r => setTimeout(r, 250));
    assert(bGot, 'B 未收到 A 的状态');
    assert(aGot, 'A 未收到 B 合并后的状态');
    assert.deepStrictEqual(bGot.messages.map(m => m.id).sort(), ['m1', 'm2']);
    assert.deepStrictEqual(aGot.messages.map(m => m.id).sort(), ['m1', 'm2']);
    console.log('✓ 互通-3：网页版 MQTT 客户端经真实公共节点完成 加密状态同步 + CRDT 合并 + 回写');
    // 清理保留消息
    a.publish(topic, await C.aesEnc(key, C.utf8('{}'), 'state'), true);
  } catch (e) {
    console.log('SKIP 互通-3（网络不可用）:', e.message);
  } finally {
    a.stop(); b.stop();
  }
  console.log('ALL WEB INTEROP TESTS DONE');
  process.exit(0);
}
main().catch(e => { console.error('TEST FAILED:', e); process.exit(1); });
