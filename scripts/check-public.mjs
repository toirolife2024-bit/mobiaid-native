// 公開してよい内容だけかを確かめる。今のファイルに加えて、git の全履歴（消したファイル・コミットの文・作者）も見る。
// 使い方：node scripts/check-public.mjs [許可しない言葉の一覧ファイル（このリポジトリの外に置く）]
import fs from 'node:fs'; import path from 'node:path'; import { execFileSync } from 'node:child_process';
const root = path.resolve(import.meta.dirname, '..'), git = (...a) => execFileSync('git', a, { cwd: root, maxBuffer: 1e9 });
const ALLOW = [
  /^(README|SECURITY)\.md$/, /^\.gitignore$/, /^\.gitattributes$/, /^build-android\.sh$/, /^contract\/bridge\.json$/, /^scripts\/check-(contract|public)\.mjs$/, /^scripts\/hooks\/pre-push$/,
  /^\.github\/(workflows\/(ios|android|checks|testflight)\.yml|dependabot\.yml)$/,
  /^ios\/(project\.yml|ExportOptions\.plist|\.gitignore|ci\/smoke\.(mjs|sh))$/, /^ios\/(App|NotificationService|Tests|UITests)\/[A-Za-z0-9]+\.(swift|plist|entitlements|xcprivacy)$/,
  /^ios\/App\/Assets\.xcassets\/([A-Za-z]+\.appiconset\/)?(Contents\.json|icon-1024\.png)$/,
  /^android\/(\.gitignore|gradle\.properties|(build|settings|app\/build)\.gradle\.kts)$/,
  /^android\/app\/src\/(main|debug)\/AndroidManifest\.xml$/, /^android\/app\/src\/(main|test|androidTest)\/java\/jp\/mobiaid\/app\/[A-Za-z]+\.kt$/, /^android\/app\/src\/(main|debug)\/res\/[a-z0-9-]+\/[a-z_]+\.(xml|png)$/
];
const RULES = [
  ['秘密鍵', /-----BEGIN [A-Z ]*(PRIVATE KEY|CERTIFICATE)/], ['Google の鍵', /AIza[0-9A-Za-z_-]{30,}|"private_key(_id)?"\s*:|service_account|[0-9]+:android:[0-9a-f]{16,}/],
  ['Stripe の鍵', /\b(sk|rk|pk|whsec)_(live|test)?_?[0-9A-Za-z]{16,}/], ['GitHub の鍵', /\b(gh[pousr]_[0-9A-Za-z]{30,}|github_pat_[0-9A-Za-z_]{30,})/], ['AWS の鍵', /\bAKIA[0-9A-Z]{16}\b/],
  ['ログイン用の値', /\beyJ[0-9A-Za-z_-]{15,}\.[0-9A-Za-z_-]{15,}/], ['Supabase の宛先・鍵', /[a-z]{20}\.supabase\.(co|in)|\bsb_(secret|publishable)_|\bsbp_[0-9a-f]{20,}/],
  ['Cloudflare の検証用アドレス', /[a-z0-9.-]+\.workers\.dev/i], ['このPCの場所', /[A-Za-z]:[\\/]Users[\\/]|\/Users\/(?!runner)[a-z]+\/|\/home\/(?!runner)[a-z]+\//i],
  ['メールアドレス', /[A-Za-z0-9._%+-]+@(?!example\.|evil\.|users\.noreply\.github\.com|app\.mobiaid-app\.com)[A-Za-z0-9-]+\.[A-Za-z]{2,}/], ['電話番号', /\b0\d{1,3}-?\d{2,4}-?\d{4}\b/],
  ['社内の番号・場所', /(^|[^&\w])#\d{3,4}(?![0-9a-fA-F])|native-app\//], ['Apple の Team ID', /(DEVELOPMENT_TEAM|TEAM_ID)["']?\s*[:=]\s*["']?[A-Z0-9]{10}\b/], ['長い 16 進数', /\b[0-9a-f]{64}\b/]
];
const OK_HEX = new Set(['85a9fc411a8d0c1679093b9cd56f6cc4d6b360758eb8a0819cc730e10730f63b']); // XcodeGen の配布物の確認値
// 秘密ではない決まった形だけを除く：配布物の確認値、試験用のダミーの番号（-0000-4000-8000- の UUID）、Kotlin の this@クラス名
const clean = s => s.replace(/\b[0-9a-f]{64}\b/g, h => OK_HEX.has(h) ? '' : h).replace(/\b[0-9a-f]{8}-0000-4000-8000-0{11}[0-9a-f]\b/g, '').replace(/\bthis@[A-Z][A-Za-z]+\./g, '');
const deny = process.argv[2] ? fs.readFileSync(process.argv[2], 'utf8').split(/\r?\n/).map(s => s.trim()).filter(s => s && !s.startsWith('//')) : [];
const bad = [], add = (where, what) => bad.push(`${what}：${where}`);
const png = (where, b) => { const seen = new Set(); let i = 8; while (i + 8 <= b.length) { const n = b.readUInt32BE(i); seen.add(b.toString('latin1', i + 4, i + 8)); i += 12 + n; } for (const t of seen) if (!['IHDR', 'PLTE', 'tRNS', 'sRGB', 'gAMA', 'pHYs', 'IDAT', 'IEND'].includes(t)) add(where, `画像の付加情報 ${t}`); };
const text = (where, s, self = false) => {
  if (!self) for (const [n, re] of RULES) { const m = clean(s).match(re); if (m) add(where, n); }
  for (const d of deny) if (s.toLowerCase().includes(d.toLowerCase())) add(where, '許可しない言葉（値は表示しない）');
};
const one = (where, name, b) => { if (!ALLOW.some(r => r.test(name))) add(where, '一覧に無いファイル'); if (b.length > 1_000_000) add(where, '1MB を超えるファイル'); if (/\.png$/.test(name)) return png(where, b); if (b.includes(0)) return add(where, '中身を読めないファイル'); text(where, b.toString('utf8'), name === 'scripts/check-public.mjs'); };
const files = git('ls-files', '-co', '--exclude-standard', '-z').toString().split('\0').filter(Boolean);
for (const f of files) one(f, f, fs.readFileSync(path.join(root, f)));
let blobs = 0, commits = 0;
if (git('rev-list', '--all', '--max-count=1').length) {
  for (const l of git('rev-list', '--objects', '--all').toString().split('\n')) { const m = l.match(/^([0-9a-f]{40,64}) (.+)$/); if (!m || git('cat-file', '-t', m[1]).toString().trim() !== 'blob') continue; blobs++; one(`履歴 ${m[1].slice(0, 8)} ${m[2]}`, m[2], git('cat-file', 'blob', m[1])); }
  for (const r of git('log', '--all', '--format=%H%x1f%ae%x1f%ce%x1f%B%x1e').toString().split('\x1e')) { const [h, a, c, m] = r.trim().split('\x1f'); if (!h) continue; commits++; for (const e of [a, c]) if (!/@users\.noreply\.github\.com$|^noreply@github\.com$/.test(e)) add('コミット ' + h.slice(0, 8), '作者のメールアドレスが匿名でない'); text('コミット ' + h.slice(0, 8), m.replace(/^Co-Authored-By: .*<noreply@anthropic\.com>$/gm, '')); }
}
if (bad.length) { console.error('NG\n' + [...new Set(bad)].join('\n')); process.exit(1); }
console.log(`OK ファイル ${files.length}・履歴の中身 ${blobs}・コミット ${commits}・許可しない言葉 ${deny.length} 件で確認`);
