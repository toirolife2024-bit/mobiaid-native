// アプリ（iPhone・Android）が contract/bridge.json の約束どおりに作られているかを確かめる。使い方：node scripts/check-contract.mjs
import fs from 'node:fs'; import path from 'node:path';
const root = path.resolve(import.meta.dirname, '..'), read = f => fs.readFileSync(path.join(root, f), 'utf8');
const c = JSON.parse(read('contract/bridge.json')), K = 'android/app/src/main/java/jp/mobiaid/app/', bad = [];
const same = (name, got, want) => { const g = [...new Set(got)].sort().join(' '), w = [...want].sort().join(' '); if (g !== w) bad.push(`${name}\n  アプリ：${g}\n  約束　：${w}`); };
const has = (f, s) => { if (!read(f).includes(s)) bad.push(`${f} に「${s}」が無い`); };
const swift = read('ios/App/MobiaidWebViewController.swift'), kotlin = read(K + 'MainActivity.kt');
const body = (s, a, b) => { const i = s.indexOf(a), j = s.indexOf(b, i); if (i < 0 || j < 0) throw Error('合図の処理が見つからない：' + a); return s.slice(i, j); };
same('iPhone の合図', [...body(swift, 'switch action {', 'default:').matchAll(/^\s*case "([^"]+)":/gm)].map(m => m[1]), c.actions);
same('Android の合図', [...body(kotlin, 'when (action) {', 'else -> respond').matchAll(/^\s*"([^"]+)" ->/gm)].map(m => m[1]), c.actions);
has('ios/App/AppProfile.swift', `"${c.user_agent_mark}"`); has(K + 'AppProfile.kt', `"${c.user_agent_mark}"`);
has('ios/App/AppProfile.swift', `"${c.home_path}"`); has(K + 'AppProfile.kt', `"${c.home_path}"`);
has('ios/App/MobiaidWebViewController.swift', `name: "${c.ios_handler}"`); has(K + 'MainActivity.kt', `"${c.android_object}"`);
for (const e of Object.values(c.events)) { has('ios/App/MobiaidWebViewController.swift', e); has(K + 'MainActivity.kt', e); }
has('ios/App/MobiaidWebViewController.swift', c.unknown_action_code); has(K + 'MainActivity.kt', c.unknown_action_code); has(K + 'NativeRules.kt', 'window.' + c.android_back + '()===true');
has('ios/NotificationService/NotificationService.swift', c.notification.body); has(K + 'NotificationPresenter.kt', c.notification.body);
has('ios/NotificationService/NotificationService.swift', c.notification.path_key);
for (const f of ['ios/NotificationService/NotificationService.swift', K + 'NotificationPresenter.kt']) { has(f, `"${c.notification.text_version}"`); has(f, `"${c.notification.text_version_key}"`); }
const host = new URL(c.web_origin).host; has('ios/App/Mobiaid.entitlements', 'applinks:' + host); has('android/app/src/main/AndroidManifest.xml', `android:host="${host}"`);
same('Android のリンク', [...read('android/app/src/main/AndroidManifest.xml').matchAll(/android:path="([^"]+)"/g)].map(m => m[1]), c.link_paths);
if (bad.length) { console.error('NG\n' + bad.join('\n')); process.exit(1); }
console.log(`OK 約束 第${c.contract_version}版：合図 ${c.actions.length} 種類が iPhone・Android で一致`);
