// シミュレーターの動作確認用の、このパソコンの中だけのページと操作の受け口（外部へ通信しない）
// 8788：アプリが開くページ。8789：操作のテストからの頼みごと（ページを止める・始める・シミュレーターへ通知を出す）
import http from 'node:http'; import fs from 'node:fs'; import path from 'node:path'; import { execFile } from 'node:child_process';
const c = JSON.parse(fs.readFileSync(path.resolve(import.meta.dirname, '../../contract/bridge.json'), 'utf8')), [, , out, device] = process.argv;
const page = `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>確認</title>
<body style="font:18px -apple-system;padding:24px"><h1 style="font-size:24px">アプリの確認</h1><p><button id="b" style="font-size:20px;min-height:56px">通知を使う</button> <button id="x" style="font-size:20px;min-height:56px">通知を止める</button></p><p id="p"></p><p id="d"></p><pre id="r" style="white-space:pre-wrap;font-size:13px">確認中…</pre><script>
const $=i=>document.getElementById(i),wait={},H=webkit.messageHandlers[${JSON.stringify(c.ios_handler)}],send=(action,x)=>new Promise((ok,no)=>{const id=action+Math.random();wait[id]=ok;setTimeout(()=>no(Error(action+' の返事がない')),30000);H.postMessage({action,request_id:id,...x})});
addEventListener(${JSON.stringify(c.events.response)},e=>wait[e.detail.request_id]?.(e.detail));
addEventListener(${JSON.stringify(c.events.deeplink)},e=>{$('d').textContent='行き先：'+e.detail.target});
$('b').onclick=async()=>{await send('push.enable').catch(()=>0);const s=await send('push.getState');$('p').textContent='通知の許可：'+s.result.permission};
$('x').onclick=async()=>{const r=await send('push.disable').catch(()=>({}));$('p').textContent='通知を止めた：'+(r.ok===true)};
(async()=>{const o={};try{H.postMessage({action:'runtime.ready'});
for(const [k,a,x] of [['device','device.getInfo'],['lock','lock.getState'],['push','push.getState'],['badge','badge.clear'],['pay','openExternal',{url:'https://checkout.stripe.com/c/pay/x'}],['unknown','no.such.action']])o[k]=await send(a,x)}catch(e){o.error=String(e.message||e)}
for(const k of ['device','push'])if(o[k]?.result?.installation_id)o[k].result.installation_id='(あり)';$('r').textContent=JSON.stringify(o,null,1);await fetch('/result',{method:'POST',body:JSON.stringify(o)})})()</script>`;
let ua = '', web = null;
const answer = (q, r) => {
  if (q.method === 'POST' && q.url === '/result') { let b = ''; q.on('data', d => b += d).on('end', () => { r.end(); const o = JSON.parse(b), t = [
    ['アプリの目印がある', ua.includes(c.user_agent_mark)], ['端末の情報が返る', o.device?.ok && o.device.result.platform === 'ios' && !!o.device.result.installation_id], ['ロックの状態が返る', o.lock?.ok === true], ['通知の状態が返る', o.push?.ok === true], ['バッジを消せる', o.badge?.ok === true],
    ['支払いのページを開かない', o.pay?.ok === false && o.pay.code === 'INVALID_URL'], ['知らない合図を断る', o.unknown?.ok === false && o.unknown.code === c.unknown_action_code]];
    if (!fs.existsSync(out)) fs.writeFileSync(out, JSON.stringify({ ok: t.every(x => x[1]), checks: Object.fromEntries(t.map(([n, v]) => [n, !!v])), error: o.error || null }, null, 1)); }); return; }
  if (q.url === '/') { ua = q.headers['user-agent'] || ''; r.setHeader('content-type', 'text/html; charset=utf-8'); return r.end(page); }
  r.statusCode = 404; r.end();
};
const start = () => new Promise((ok, no) => { if (web) return ok(); web = http.createServer(answer).once('error', no).listen(8788, '127.0.0.1', ok); });
const stop = () => new Promise(ok => { if (!web) return ok(); const w = web; web = null; w.close(ok); w.closeAllConnections(); });
// 文面はわざと詳しい物にする。端末の中で決まった文面に置き換わるかを、テストの記録で見る
const push = kind => new Promise((ok, no) => { const f = out + '.push.json'; fs.writeFileSync(f, JSON.stringify({ aps: { alert: { title: c.notification.title, body: '試験用の詳しい文面 ' + kind }, 'mutable-content': 1, badge: 1 }, [c.notification.path_key]: '/dispatch.html?case=' + kind }));
  const from = Date.now(); execFile('xcrun', ['simctl', 'push', device, 'jp.mobiaid.app', f], e => { console.log(`通知を渡した ${kind} ${Math.round((Date.now() - from) / 1000)}秒`); fs.rmSync(f, { force: true }); e ? no(e) : ok(); }); });
const jobs = { '/page/start': start, '/page/stop': stop, '/push/open': () => push('open'), '/push/back': () => push('back'), '/push/closed': () => push('closed'), '/push/stay': () => push('stay'), '/push/stopped': () => push('stopped') };
await start();
http.createServer(async (q, r) => { try { if (!jobs[q.url]) throw Error('知らない頼みごと'); await jobs[q.url](); r.end('ok'); } catch (e) { console.error(String(e)); r.statusCode = 500; r.end(); } }).listen(8789, '127.0.0.1', () => console.log('ready'));
