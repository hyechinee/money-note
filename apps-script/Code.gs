/**
 * 머니 노트 서버 (Google Apps Script)
 *
 * 개인 구글 드라이브의 '머니 노트' 폴더에 데이터를 둡니다.
 *   data.json   가계부·포트폴리오 전체 (앱의 D)
 *   inbox.json  폰이 보낸 카드 문자·알림 원문 (앱이 가져가면 지움)
 *   백업/        매일 새벽 data.json 사본, 최근 60개만 남김
 *   머니 노트 현재가 (구글 시트)  GOOGLEFINANCE로 현재가·환율 계산
 *
 * 설치: 설치안내.md 참고. 처음 한 번 setup()을 실행하면 비밀키가 로그에 나옵니다.
 * 모든 요청은 POST(text/plain, JSON 본문)이고 본문의 key가 비밀키와 같아야 합니다.
 */

const FOLDER_NAME = '머니 노트';
const SHEET_NAME = '머니 노트 현재가';
const KEEP_BACKUPS = 60;
const INBOX_MAX = 3000;
const props = PropertiesService.getScriptProperties();

/* ---------- 처음 한 번 실행 ---------- */
function setup() {
  if (!props.getProperty('SECRET')) props.setProperty('SECRET', Utilities.getUuid().replace(/-/g, '') + Utilities.getUuid().slice(0, 8));
  folder_(); file_('data.json', 'null'); file_('inbox.json', '[]'); backupFolder_(); sheet_();
  ScriptApp.getProjectTriggers().filter(t => t.getHandlerFunction() === 'dailyBackup').forEach(t => ScriptApp.deleteTrigger(t));
  ScriptApp.newTrigger('dailyBackup').timeBased().everyDays(1).atHour(4).create();
  Logger.log('✅ 준비 완료. 앱의 데이터·설정 > 구글 드라이브 동기화에 아래 비밀키를 넣으세요.');
  Logger.log('비밀키: ' + props.getProperty('SECRET'));
}

/* 비밀키가 새어 나갔을 때 실행하면 새 키로 바뀝니다 (모든 기기에서 다시 넣어야 함) */
function resetSecret() {
  props.deleteProperty('SECRET');
  setup();
}

/* ---------- 웹 앱 입구 ---------- */
function doGet() {
  return ContentService.createTextOutput('머니 노트 서버가 동작 중이에요. 앱에서 이 주소와 비밀키를 넣어 연결하세요.');
}

function doPost(e) {
  let body;
  try { body = JSON.parse(e.postData.contents); } catch (err) { return out_({ ok: false, error: 'bad_json' }); }
  const secret = props.getProperty('SECRET');
  if (!secret || body.key !== secret) return out_({ ok: false, error: 'bad_key' });
  const lock = LockService.getScriptLock();
  try {
    lock.waitLock(20000);
    switch (body.action) {
      case 'ping': return out_({ ok: true, rev: rev_() });
      case 'pull': return out_(pull_());
      case 'push': return out_(push_(body));
      case 'add': return out_(add_(body));
      case 'prices': lock.releaseLock(); return out_(prices_(body));
      default: return out_({ ok: false, error: 'unknown_action' });
    }
  } catch (err) {
    return out_({ ok: false, error: String(err && err.message || err) });
  } finally {
    try { lock.releaseLock(); } catch (_) {}
  }
}

/* ---------- 데이터 ---------- */
function pull_() {
  return { ok: true, rev: rev_(), data: readJson_('data.json', null), inbox: readJson_('inbox.json', []) };
}

/* body: { data, base(마지막으로 받은 rev), force, ack: [inbox id] } */
function push_(body) {
  const cur = rev_();
  if (!body.force && Number(body.base) !== cur) {
    return { ok: false, conflict: true, rev: cur, data: readJson_('data.json', null), inbox: readJson_('inbox.json', []) };
  }
  if (!body.data || typeof body.data !== 'object') return { ok: false, error: 'no_data' };
  writeJson_('data.json', body.data);
  if (Array.isArray(body.ack) && body.ack.length) {
    const done = {}; body.ack.forEach(id => done[id] = true);
    writeJson_('inbox.json', readJson_('inbox.json', []).filter(x => !done[x.id]));
  }
  const next = cur + 1;
  props.setProperty('REV', String(next));
  return { ok: true, rev: next };
}

/* 폰 앱이 문자·알림 원문을 보냅니다. body.items: [{ id, text, at(ISO), app, src: 'sms'|'push' }] */
function add_(body) {
  const items = Array.isArray(body.items) ? body.items : [];
  const box = readJson_('inbox.json', []), seen = {};
  box.forEach(x => seen[x.id] = true);
  let added = 0;
  items.forEach(x => {
    if (!x || !x.text) return;
    const id = String(x.id || Utilities.getUuid());
    if (seen[id]) return;
    seen[id] = true; added++;
    box.push({ id: id, text: String(x.text).slice(0, 2000), at: x.at || new Date().toISOString(), app: String(x.app || ''), src: x.src === 'push' ? 'push' : 'sms' });
  });
  writeJson_('inbox.json', box.slice(-INBOX_MAX));
  return { ok: true, added: added, waiting: box.length };
}

/* ---------- 현재가 (GOOGLEFINANCE) ----------
 * body.symbols: ['KRX:005930', 'QQQM', ...]  →  { prices: { 'KRX:005930': 71200, ... }, usd: 1395.2 }
 */
function prices_(body) {
  const syms = (Array.isArray(body.symbols) ? body.symbols : []).map(String).filter(Boolean).slice(0, 300);
  const sh = sheet_().getSheets()[0];
  sh.clear();
  const rows = [['CURRENCY:USDKRW', '=GOOGLEFINANCE(A1)']].concat(syms.map((s, i) => [s, '=IFERROR(GOOGLEFINANCE(A' + (i + 2) + ',"price"),"")']));
  sh.getRange(1, 1, rows.length, 1).setNumberFormat('@').setValues(rows.map(r => [r[0]]));
  sh.getRange(1, 2, rows.length, 1).setFormulas(rows.map(r => [r[1]]));
  let vals = [];
  for (let i = 0; i < 6; i++) {
    SpreadsheetApp.flush();
    vals = sh.getRange(1, 2, rows.length, 1).getValues().map(r => r[0]);
    if (!vals.some(v => String(v).indexOf('Loading') === 0)) break;
    Utilities.sleep(1500);
  }
  const prices = {};
  syms.forEach((s, i) => { const v = Number(vals[i + 1]); if (v > 0) prices[s] = v; });
  const usd = Number(vals[0]);
  return { ok: true, prices: prices, usd: usd > 0 ? usd : null, at: new Date().toISOString() };
}

/* ---------- 매일 백업 (setup이 트리거를 만듦) ---------- */
function dailyBackup() {
  const f = findFile_('data.json'); if (!f) return;
  const bf = backupFolder_();
  f.makeCopy('data-' + Utilities.formatDate(new Date(), 'Asia/Seoul', 'yyyy-MM-dd') + '.json', bf);
  const list = [], it = bf.getFiles();
  while (it.hasNext()) list.push(it.next());
  list.sort((a, b) => b.getDateCreated() - a.getDateCreated());
  list.slice(KEEP_BACKUPS).forEach(x => x.setTrashed(true));
}

/* ---------- 도우미 ---------- */
function out_(o) { return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON); }
function rev_() { return Number(props.getProperty('REV') || 0); }

function folder_() {
  const id = props.getProperty('FOLDER');
  if (id) { try { const f = DriveApp.getFolderById(id); if (!f.isTrashed()) return f; } catch (_) {} }
  const f = DriveApp.createFolder(FOLDER_NAME);
  props.setProperty('FOLDER', f.getId());
  return f;
}
function backupFolder_() {
  const p = folder_(), it = p.getFoldersByName('백업');
  return it.hasNext() ? it.next() : p.createFolder('백업');
}
function findFile_(name) {
  const it = folder_().getFilesByName(name);
  return it.hasNext() ? it.next() : null;
}
function file_(name, init) {
  return findFile_(name) || folder_().createFile(name, init, 'application/json');
}
function readJson_(name, def) {
  const f = findFile_(name); if (!f) return def;
  try { const v = JSON.parse(f.getBlob().getDataAsString('UTF-8')); return v == null ? def : v; } catch (_) { return def; }
}
function writeJson_(name, obj) {
  file_(name, 'null').setContent(JSON.stringify(obj));
}
function sheet_() {
  const id = props.getProperty('SHEET');
  if (id) { try { return SpreadsheetApp.openById(id); } catch (_) {} }
  const ss = SpreadsheetApp.create(SHEET_NAME);
  DriveApp.getFileById(ss.getId()).moveTo(folder_());
  props.setProperty('SHEET', ss.getId());
  return ss;
}
