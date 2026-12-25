// シミュレーターの動作確認用の、このパソコンの中だけのページ。アプリとの合図が本当に行き来するかを確かめる（外部へ通信しない）
import http from 'node:http'; import fs from 'node:fs'; import path from 'node:path';
const c = JSON.parse(fs.readFileSync(path.resolve(import.meta.dirname, '../../contract/bridge.json'), 'utf8')), out = process.argv[2];
const page = `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>確認</title>
<body style="font:18px -apple-system;padding:24px"><h1 style="font-size:24px">アプリの確認</h1><pre id="r" style="white-space:pre-wrap">確認中…</pre><script>
const wait={},send=(action,x)=>new Promise((ok,no)=>{const id=action+Math.random();wait[id]=ok;setTimeout(()=>no(Error(action+' の返事がない')),15000);webkit.messageHandlers[${JSON.stringify(c.ios_handler)}].postMessage({action,request_id:id,...x})});
addEventListener(${JSON.stringify(c.events.response)},e=>wait[e.detail.request_id]?.(e.detail));
(async()=>{const o={};try{webkit.messageHandlers[${JSON.stringify(c.ios_handler)}].postMessage({action:'runtime.ready'});
for(const [k,a,x] of [['device','device.getInfo'],['lock','lock.getState'],['push','push.getState'],['badge','badge.clear'],['pay','openExternal',{url:'https://checkout.stripe.com/c/pay/x'}],['unknown','no.such.action']])o[k]=await send(a,x)}catch(e){o.error=String(e.message||e)}
if(o.device?.result?.installation_id)o.device.result.installation_id='(あり)';document.querySelector('#r').textContent=JSON.stringify(o,null,1);await fetch('/result',{method:'POST',body:JSON.stringify(o)})})()</script>`;
let ua = '';
http.createServer((q, r) => {
  if (q.method === 'POST' && q.url === '/result') { let b = ''; q.on('data', d => b += d).on('end', () => { r.end(); const o = JSON.parse(b), t = [
    ['アプリの目印がある', ua.includes(c.user_agent_mark)], ['端末の情報が返る', o.device?.ok && o.device.result.platform === 'ios' && !!o.device.result.installation_id], ['ロックの状態が返る', o.lock?.ok === true], ['通知の状態が返る', o.push?.ok === true], ['バッジを消せる', o.badge?.ok === true],
    ['支払いのページを開かない', o.pay?.ok === false && o.pay.code === 'INVALID_URL'], ['知らない合図を断る', o.unknown?.ok === false && o.unknown.code === c.unknown_action_code]];
    fs.writeFileSync(out, JSON.stringify({ ok: t.every(x => x[1]), checks: Object.fromEntries(t.map(([n, v]) => [n, !!v])), error: o.error || null }, null, 1)); }); return; }
  if (q.url === '/') { ua = q.headers['user-agent'] || ''; r.setHeader('content-type', 'text/html; charset=utf-8'); return r.end(page); }
  r.statusCode = 404; r.end();
}).listen(8788, '127.0.0.1', () => console.log('ready'));
