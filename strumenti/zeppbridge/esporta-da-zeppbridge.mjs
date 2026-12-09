// Esporta dal database di ZeppBridge (https://github.com/lingcang728/ZeppBridge):
//  - un file .fit per ogni allenamento (con battito, percorso GPS, cadenza e dislivello se ci sono)
//  - riepilogo_allenamenti.csv (una riga per allenamento, separatore ;)
//  - passi_giornalieri.csv (una riga per giorno: data;passi;distanza_km;calorie_attive_kcal;obiettivo_passi)
// I file si importano in Samsung Health con l'app Sync-Health.
//
// Uso (serve Node.js 24 o successivo; provato con la 24.15):
//   node esporta-da-zeppbridge.mjs <cartella data di ZeppBridge> <cartella di uscita> [--fino AAAA-MM-GG]
//
// Il database di ZeppBridge non viene modificato: lo script ne legge una copia temporanea.

import { DatabaseSync } from 'node:sqlite';
import { copyFileSync, existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';

// ---------- argomenti ----------
const args = process.argv.slice(2);
const finoIdx = args.indexOf('--fino');
const LAST_DAY = finoIdx >= 0 ? args.splice(finoIdx, 2)[1] : null;
const [DATA_DIR, OUT] = args.map((a) => a && resolve(a));
if (!DATA_DIR || !OUT || (LAST_DAY && !/^\d{4}-\d{2}-\d{2}$/.test(LAST_DAY))) {
  console.error('Uso: node esporta-da-zeppbridge.mjs <cartella data di ZeppBridge> <cartella di uscita> [--fino AAAA-MM-GG]');
  process.exit(1);
}
const DB_FILE = join(DATA_DIR, 'zepp.db');
if (!existsSync(DB_FILE)) {
  console.error(`Non trovo ${DB_FILE}. Indica la cartella "data" di ZeppBridge (in ZeppBridge: Impostazioni → Apri la cartella dei dati).`);
  process.exit(1);
}

// Copia temporanea del database (con il registro -wal, dove ZeppBridge tiene le ultime scritture)
const COPY = mkdtempSync(join(tmpdir(), 'zeppbridge-'));
for (const f of ['zepp.db', 'zepp.db-wal', 'zepp.db-shm']) {
  if (existsSync(join(DATA_DIR, f))) copyFileSync(join(DATA_DIR, f), join(COPY, f));
}
const db = new DatabaseSync(join(COPY, 'zepp.db'), { readOnly: true });

// Fuso orario del PC: serve per i nomi dei file e per decidere il giorno di ogni allenamento
const TZ = Intl.DateTimeFormat().resolvedOptions().timeZone;

// ---------- scrittura FIT ----------
const CRC_TABLE = [0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401, 0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400];
function crc16(buf, crc = 0) {
  for (const b of buf) {
    let tmp = CRC_TABLE[crc & 0xF]; crc = (crc >> 4) & 0x0FFF; crc = crc ^ tmp ^ CRC_TABLE[b & 0xF];
    tmp = CRC_TABLE[crc & 0xF]; crc = (crc >> 4) & 0x0FFF; crc = crc ^ tmp ^ CRC_TABLE[(b >> 4) & 0xF];
  }
  return crc;
}
const T = { enum: [0x00, 1, 0xFF], u8: [0x02, 1, 0xFF], u16: [0x84, 2, 0xFFFF], s32: [0x85, 4, 0x7FFFFFFF], u32: [0x86, 4, 0xFFFFFFFF], u32z: [0x8C, 4, 0] };
const FIT_EPOCH = 631065600;
const fitTime = (iso) => Math.round(Date.parse(iso) / 1000) - FIT_EPOCH;

class FitWriter {
  constructor() { this.chunks = []; this.defs = new Map(); }
  // fields: [[numero, tipo, valore], ...]; valore null/undefined/NaN = assente
  msg(local, global, fields) {
    const key = global + ':' + fields.map((f) => f[0] + f[1]).join(',');
    if (this.defs.get(local) !== key) {
      const d = Buffer.alloc(6 + 3 * fields.length);
      d[0] = 0x40 | local; d[1] = 0; d[2] = 0; d.writeUInt16LE(global, 3); d[5] = fields.length;
      fields.forEach(([n, t], i) => { d[6 + 3 * i] = n; d[7 + 3 * i] = T[t][1]; d[8 + 3 * i] = T[t][0]; });
      this.chunks.push(d); this.defs.set(local, key);
    }
    const size = fields.reduce((s, [, t]) => s + T[t][1], 0);
    const b = Buffer.alloc(1 + size); b[0] = local; let o = 1;
    for (const [, t, v0] of fields) {
      const ok = v0 !== null && v0 !== undefined && Number.isFinite(v0);
      const v = ok ? Math.round(v0) : T[t][2];
      if (t === 'enum' || t === 'u8') b.writeUInt8(ok ? Math.min(Math.max(v, 0), 254) : v, o);
      else if (t === 'u16') b.writeUInt16LE(ok ? Math.min(Math.max(v, 0), 65534) : v, o);
      else if (t === 's32') b.writeInt32LE(v, o);
      else b.writeUInt32LE(ok ? Math.max(v, 0) >>> 0 : v, o);
      o += T[t][1];
    }
    this.chunks.push(b);
  }
  build() {
    const data = Buffer.concat(this.chunks);
    const h = Buffer.alloc(14);
    h[0] = 14; h[1] = 0x20; h.writeUInt16LE(2132, 2); h.writeUInt32LE(data.length, 4); h.write('.FIT', 8, 'ascii');
    h.writeUInt16LE(crc16(h.subarray(0, 12)), 12);
    const body = Buffer.concat([h, data]);
    const c = Buffer.alloc(2); c.writeUInt16LE(crc16(body));
    return Buffer.concat([body, c]);
  }
}

// ---------- sport ----------
// Tipo di allenamento di ZeppBridge → [sport FIT, sottotipo FIT, nome]
function sportOf(type) {
  const t = String(type ?? '').toLowerCase();
  const indoor = /indoor|treadmill/.test(t);
  if (t === 'free_training') return [10, 0, 'Allenamento libero'];
  if (t.includes('strength')) return [10, 20, 'Allenamento muscolare'];
  if (t.includes('yoga')) return [10, 43, 'Yoga'];
  if (t.includes('trail')) return [1, 3, 'Trail running'];
  if (t.includes('run')) return indoor ? [1, 1, 'Tapis roulant'] : [1, 0, "Corsa all'aperto"];
  if (t.includes('walk')) return [11, 0, 'Camminata'];
  if (t.includes('hik') || t.includes('climb')) return [17, 0, 'Escursionismo'];
  if (/cycl|bike|ride|spinning/.test(t)) return indoor ? [2, 6, 'Bici da interno'] : [2, 0, 'Bici'];
  if (t.includes('swim')) return t.includes('open') ? [5, 18, 'Nuoto in acque libere'] : [5, 17, 'Nuoto in piscina'];
  if (t.includes('ellip')) return [4, 15, 'Ellittica'];
  if (t.includes('row')) return indoor ? [4, 14, 'Vogatore'] : [15, 0, 'Canottaggio'];
  if (t.includes('ski')) return [13, 0, 'Sci'];
  if (t.includes('tennis')) return [8, 0, 'Tennis'];
  if (t.includes('soccer') || t.includes('football')) return [7, 0, 'Calcio'];
  if (t.includes('hiit')) return [62, 0, 'HIIT'];
  return [0, 0, t.replace(/_/g, ' ') || 'Allenamento'];
}

// ---------- date ----------
const localDate = (iso) => new Date(iso).toLocaleDateString('sv-SE', { timeZone: TZ });
const localTs = (iso) => new Date(iso).toLocaleString('sv-SE', { timeZone: TZ }).replace(' ', '_').replace(/:/g, '-').slice(0, 16);
const tzOffsetSec = (iso) => {
  const d = new Date(iso);
  const l = new Date(d.toLocaleString('en-US', { timeZone: TZ }));
  const u = new Date(d.toLocaleString('en-US', { timeZone: 'UTC' }));
  return Math.round((l - u) / 1000);
};
const SEMI = 2 ** 31 / 180;
const inRange = (day) => !LAST_DAY || day <= LAST_DAY;

mkdirSync(OUT, { recursive: true });

// ---------- allenamenti ----------
const workouts = db.prepare('select * from workouts order by start_time').all().filter((w) => inRange(localDate(w.start_time)));
const samplesQ = db.prepare('select * from workout_samples where workout_id = ? order by timestamp');
const routeQ = db.prepare('select * from route_points where workout_id = ? order by timestamp');
const zonesQ = db.prepare('select zone_index, upper_bound_bpm, seconds from workout_hr_zones where workout_id = ? order by zone_index');

const csv = [['data_ora_locale', 'tipo', 'distanza_km', 'durata_totale', 'tempo_in_movimento', 'passo_medio_min_km', 'calorie_kcal', 'fc_media', 'fc_max', 'fc_min', 'passi', 'cadenza_media_spm', 'falcata_cm', 'vo2max', 'carico_allenamento', 'effetto_aerobico', 'effetto_anaerobico', 'dislivello_positivo_m', 'gps', 'campioni_fc', 'secondi_zone_fc_1-5', 'file_fit']];
const hms = (s) => s == null ? '' : `${Math.floor(s / 3600)}:${String(Math.floor(s / 60) % 60).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
let gpsCount = 0, hrCount = 0;
const byType = {};

for (const w of workouts) {
  const type = w.workout_type_override ?? w.workout_type;
  const [sport, sub, label] = sportOf(type);
  byType[label] = (byType[label] ?? 0) + 1;
  const start = fitTime(w.start_time), end = fitTime(w.end_time);
  const elapsed = end - start;
  const timer = w.moving_seconds ?? elapsed;
  const isRun = sport === 1;
  const fw = new FitWriter();
  fw.msg(0, 0, [[0, 'enum', 4], [1, 'u16', 255], [2, 'u16', 0], [3, 'u32z', Number(w.workout_id) >>> 0], [4, 'u32', start]]); // file_id
  fw.msg(1, 21, [[253, 'u32', start], [0, 'enum', 0], [1, 'enum', 0]]); // timer avviato

  // Record al secondo: campioni (battito, velocità, cadenza…) e punti GPS uniti per istante
  const recs = new Map();
  const get = (iso) => { const t = fitTime(iso); if (!recs.has(t)) recs.set(t, { t }); return recs.get(t); };
  for (const s of samplesQ.all(w.workout_id)) {
    const r = get(s.timestamp);
    r.hr = s.heart_rate ?? r.hr; r.speed = s.speed ?? r.speed; r.alt = s.altitude ?? r.alt; r.dist = s.distance_m ?? r.dist;
    r.cad = s.cadence != null ? (isRun ? s.cadence / 2 : s.cadence) : r.cad;
  }
  const route = routeQ.all(w.workout_id);
  for (const p of route) { const r = get(p.timestamp); r.lat = p.latitude; r.lon = p.longitude; if (r.alt == null && p.altitude != null) r.alt = p.altitude; }
  const recList = [...recs.values()].sort((a, b) => a.t - b.t);
  for (const r of recList) {
    fw.msg(2, 20, [[253, 'u32', r.t], [0, 's32', r.lat != null ? r.lat * SEMI : null], [1, 's32', r.lon != null ? r.lon * SEMI : null],
      [2, 'u16', r.alt != null && r.alt > -200 ? (r.alt + 500) * 5 : null], [3, 'u8', r.hr], [4, 'u8', r.cad],
      [5, 'u32', r.dist != null ? r.dist * 100 : null], [6, 'u16', r.speed != null ? r.speed * 1000 : null]]);
  }
  if (route.length) gpsCount++;
  if (recList.some((r) => r.hr != null)) hrCount++;

  fw.msg(1, 21, [[253, 'u32', end], [0, 'enum', 0], [1, 'enum', 4]]); // timer fermato
  const avgSpeed = w.distance_meters && timer ? w.distance_meters / timer : null;
  const cadAvg = w.avg_cadence_spm != null ? (isRun ? w.avg_cadence_spm / 2 : w.avg_cadence_spm) : null;
  const cycles = w.total_steps != null ? (isRun ? w.total_steps / 2 : w.total_steps) : null;
  const common = [[2, 'u32', start], [7, 'u32', elapsed * 1000], [8, 'u32', timer * 1000], [9, 'u32', w.distance_meters != null ? w.distance_meters * 100 : null],
    [10, 'u32', cycles], [11, 'u16', w.calories]];
  fw.msg(3, 19, [[253, 'u32', end], [0, 'enum', 9], [1, 'enum', 1], ...common, [13, 'u16', avgSpeed != null ? avgSpeed * 1000 : null], // lap
    [15, 'u8', w.avg_hr], [16, 'u8', w.max_hr], [17, 'u8', cadAvg], [21, 'u16', w.elevation_gain_m], [22, 'u16', w.elevation_loss_m], [25, 'enum', sport], [39, 'enum', sub]]);
  fw.msg(4, 18, [[253, 'u32', end], [0, 'enum', 8], [1, 'enum', 1], ...common, [5, 'enum', sport], [6, 'enum', sub], // session
    [14, 'u16', avgSpeed != null ? avgSpeed * 1000 : null], [16, 'u8', w.avg_hr], [17, 'u8', w.max_hr], [18, 'u8', cadAvg],
    [22, 'u16', w.elevation_gain_m], [23, 'u16', w.elevation_loss_m], [24, 'u8', w.training_effect != null ? w.training_effect * 10 : null],
    [25, 'u16', 0], [26, 'u16', 1], [64, 'u8', w.min_hr], [137, 'u8', w.anaerobic_training_effect != null ? w.anaerobic_training_effect * 10 : null]]);
  fw.msg(5, 34, [[253, 'u32', end], [0, 'u32', timer * 1000], [1, 'u16', 1], [2, 'enum', 0], [3, 'enum', 26], [4, 'enum', 1], [5, 'u32', end + tzOffsetSec(w.end_time)]]); // activity

  const file = `${localTs(w.start_time)}_${label.normalize('NFD').replace(/[^A-Za-z]+/g, '-').replace(/^-|-$/g, '')}.fit`;
  writeFileSync(join(OUT, file), fw.build());

  const zones = zonesQ.all(w.workout_id).map((z) => z.seconds).join('/');
  const pace = w.distance_meters > 0 && timer ? timer / 60 / (w.distance_meters / 1000) : null;
  csv.push([new Date(w.start_time).toLocaleString('sv-SE', { timeZone: TZ }), label,
    w.distance_meters != null ? (w.distance_meters / 1000).toFixed(2).replace('.', ',') : '', hms(elapsed), hms(w.moving_seconds),
    pace ? `${Math.floor(pace)}:${String(Math.round((pace % 1) * 60)).padStart(2, '0')}` : '', w.calories ?? '', w.avg_hr ?? '', w.max_hr ?? '', w.min_hr ?? '',
    w.total_steps ?? '', w.avg_cadence_spm ?? '', w.avg_stride_cm ?? '', w.vo2max ?? '', w.training_load ?? '',
    w.training_effect != null ? String(w.training_effect).replace('.', ',') : '', w.anaerobic_training_effect != null ? String(w.anaerobic_training_effect).replace('.', ',') : '',
    w.elevation_gain_m ?? '', route.length ? 'sì' : 'no', recList.filter((r) => r.hr != null).length, zones, file]);
}
const csvText = (rows) => '﻿' + rows.map((r) => r.map((v) => /[;"\n]/.test(String(v)) ? `"${String(v).replace(/"/g, '""')}"` : v).join(';')).join('\r\n');
writeFileSync(join(OUT, 'riepilogo_allenamenti.csv'), csvText(csv));

// ---------- passi giornalieri ----------
// Per ogni giorno si preferisce il valore "user_fused" (unione dei dispositivi), poi il più alto
const rows = db.prepare(`select date, metric, value, source_scope from daily_metrics
  where metric in ('steps','distance','active_calories','step_goal') order by date`).all().filter((r) => inRange(r.date));
const days = new Map();
for (const r of rows) {
  const d = days.get(r.date) ?? {}; const cur = d[r.metric];
  const better = !cur || (r.source_scope === 'user_fused' && cur.s !== 'user_fused') || (r.source_scope === cur.s && r.value > cur.v);
  if (better) d[r.metric] = { v: r.value, s: r.source_scope };
  days.set(r.date, d);
}
const steps = [['data', 'passi', 'distanza_km', 'calorie_attive_kcal', 'obiettivo_passi']];
for (const [date, d] of [...days].sort()) {
  if (!d.steps) continue;
  steps.push([date, Math.round(d.steps.v), d.distance ? (d.distance.v / 1000).toFixed(2).replace('.', ',') : '',
    d.active_calories ? Math.round(d.active_calories.v) : '', d.step_goal ? Math.round(d.step_goal.v) : '']);
}
writeFileSync(join(OUT, 'passi_giornalieri.csv'), csvText(steps));

db.close();
rmSync(COPY, { recursive: true, force: true });

// ---------- riepilogo ----------
const firstWorkout = workouts.length ? localDate(workouts[0].start_time) : null;
const firstSteps = steps.length > 1 ? steps[1][0] : null;
const oldest = [firstWorkout, firstSteps].filter(Boolean).sort()[0];
console.log(`Cartella: ${OUT}`);
console.log(`Allenamenti: ${workouts.length} file .fit (${Object.entries(byType).map(([k, n]) => `${k} ${n}`).join(', ')})`);
console.log(`  con percorso GPS: ${gpsCount}, con battito: ${hrCount}, km totali: ${(workouts.reduce((s, w) => s + (w.distance_meters ?? 0), 0) / 1000).toFixed(1)}`);
if (firstWorkout) console.log(`  dal ${firstWorkout} al ${localDate(workouts.at(-1).start_time)}`);
console.log(`Passi: ${steps.length - 1} giorni${firstSteps ? `, dal ${firstSteps} al ${steps.at(-1)[0]}` : ''}`);
if (oldest) console.log(`\nData più vecchia dei tuoi dati: ${oldest}. Per il trucco della data in Samsung Health imposta il telefono a questa data (o prima).`);
