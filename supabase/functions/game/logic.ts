// Pure game rules for Zero Zone. No I/O here so it can be unit-tested.
// deno-lint-ignore-file no-explicit-any

export const GRACE_S = 60;          // weapons locked and zone damage off
export const OUTSIDE_KILL_S = 20;   // continuous time outside the circle before elimination
export const STALE_S = 15;          // no ping for this long counts as outside
export const MIN_ENGAGE_M = 8;
export const MAX_HIT_ANGLE_DEG = 15;
export const MAX_ACC_M = 20;
export const PICKUP_M = 6;

export const WEAPONS: Record<string, { dmg: number; rate: number; range: number; mag: number }> = {
  pistol: { dmg: 12, rate: 2, range: 25, mag: 0 }, // mag 0 = unlimited
  smg: { dmg: 8, rate: 6, range: 30, mag: 30 },
  rifle: { dmg: 20, rate: 2.5, range: 50, mag: 20 },
  sniper: { dmg: 55, rate: 0.6, range: 80, mag: 5 },
};

// [radius start, radius end, hold s, shrink s, damage per second outside] at a 300 m play area
const STAGE_SPEC = [
  [300, 200, 180, 90, 1],
  [200, 120, 150, 60, 2],
  [120, 60, 120, 45, 4],
  [60, 25, 90, 30, 6],
  [25, 5, 60, 30, 10],
];

const R_EARTH = 6371000;
const rad = (d: number) => (d * Math.PI) / 180;
const deg = (r: number) => (r * 180) / Math.PI;

export function haversine(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const dLat = rad(lat2 - lat1);
  const dLng = rad(lng2 - lng1);
  const a = Math.sin(dLat / 2) ** 2 + Math.cos(rad(lat1)) * Math.cos(rad(lat2)) * Math.sin(dLng / 2) ** 2;
  return 2 * R_EARTH * Math.asin(Math.min(1, Math.sqrt(a)));
}

export function bearing(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const y = Math.sin(rad(lng2 - lng1)) * Math.cos(rad(lat2));
  const x = Math.cos(rad(lat1)) * Math.sin(rad(lat2)) - Math.sin(rad(lat1)) * Math.cos(rad(lat2)) * Math.cos(rad(lng2 - lng1));
  return (deg(Math.atan2(y, x)) + 360) % 360;
}

export function angleDiff(a: number, b: number): number {
  const d = Math.abs(((a - b) % 360 + 540) % 360 - 180);
  return d;
}

export function offset(lat: number, lng: number, northM: number, eastM: number) {
  return {
    lat: lat + deg(northM / R_EARTH),
    lng: lng + deg(eastM / (R_EARTH * Math.cos(rad(lat)))),
  };
}

export type Stage = {
  cLat0: number; cLng0: number; r0: number;
  cLat1: number; cLng1: number; r1: number;
  hold: number; shrink: number; dps: number; t0: number;
};

export function buildZone(lat: number, lng: number, radius: number, rand: () => number = Math.random): Stage[] {
  const scale = radius / 300;
  const out: Stage[] = [];
  let cLat = lat, cLng = lng, t = 0, prevR = radius;
  for (const [, b, hold, shrink, dps] of STAGE_SPEC) {
    const r0 = prevR;
    const r1 = Math.min(Math.max(b * scale, 5), r0 - 1);
    const maxOff = Math.max(0, r0 - r1);
    const ang = rand() * 2 * Math.PI;
    const dist = Math.sqrt(rand()) * maxOff;
    const n = offset(cLat, cLng, Math.cos(ang) * dist, Math.sin(ang) * dist);
    out.push({ cLat0: cLat, cLng0: cLng, r0, cLat1: n.lat, cLng1: n.lng, r1, hold, shrink, dps, t0: t });
    cLat = n.lat; cLng = n.lng; prevR = r1; t += hold + shrink;
  }
  return out;
}

export type Circle = {
  lat: number; lng: number; r: number; dps: number; stage: number;
  phase: "hold" | "shrink" | "final"; left: number;
  next: { lat: number; lng: number; r: number } | null;
};

export function circleAt(zone: Stage[], tSec: number): Circle {
  const t = Math.max(0, tSec);
  for (let i = 0; i < zone.length; i++) {
    const s = zone[i];
    const holdEnd = s.t0 + s.hold;
    const end = holdEnd + s.shrink;
    if (t < end) {
      const next = { lat: s.cLat1, lng: s.cLng1, r: s.r1 };
      if (t < holdEnd) {
        return { lat: s.cLat0, lng: s.cLng0, r: s.r0, dps: s.dps, stage: i + 1, phase: "hold", left: holdEnd - t, next };
      }
      const f = (t - holdEnd) / s.shrink;
      return {
        lat: s.cLat0 + (s.cLat1 - s.cLat0) * f,
        lng: s.cLng0 + (s.cLng1 - s.cLng0) * f,
        r: s.r0 + (s.r1 - s.r0) * f,
        dps: s.dps, stage: i + 1, phase: "shrink", left: end - t, next,
      };
    }
  }
  const l = zone[zone.length - 1];
  return { lat: l.cLat1, lng: l.cLng1, r: l.r1, dps: l.dps, stage: zone.length, phase: "final", left: 0, next: null };
}

const LOOT_WEIGHTS: [string, number][] = [
  ["smg", 15], ["rifle", 8], ["sniper", 3],
  ["bandage", 25], ["medkit", 10], ["armor", 15], ["ammo", 24],
];
const SUPPLY_WEIGHTS: [string, number][] = [["rifle", 3], ["sniper", 2], ["medkit", 3], ["armor", 3]];

export function pickLootKind(supply: boolean, rand: () => number = Math.random): string {
  const table = supply ? SUPPLY_WEIGHTS : LOOT_WEIGHTS;
  const total = table.reduce((s, [, w]) => s + w, 0);
  let x = rand() * total;
  for (const [k, w] of table) { if ((x -= w) < 0) return k; }
  return table[0][0];
}

export function randomPoint(lat: number, lng: number, maxR: number, rand: () => number = Math.random) {
  const ang = rand() * 2 * Math.PI;
  const dist = Math.sqrt(rand()) * maxR;
  return offset(lat, lng, Math.cos(ang) * dist, Math.sin(ang) * dist);
}

export function spawnPoints(lat: number, lng: number, maxR: number, n: number, minGap: number, rand: () => number = Math.random) {
  const pts: { lat: number; lng: number }[] = [];
  for (let i = 0; i < n; i++) {
    let best = randomPoint(lat, lng, maxR, rand);
    for (let a = 0; a < 40; a++) {
      const p = randomPoint(lat, lng, maxR, rand);
      if (pts.every((q) => haversine(p.lat, p.lng, q.lat, q.lng) >= minGap)) { best = p; break; }
    }
    pts.push(best);
  }
  return pts;
}

// Which target (if any) does a shot hit? Nearest valid target within range and hit angle.
export function resolveShot(
  shooter: { lat: number; lng: number },
  heading: number,
  range: number,
  targets: { id: string; lat: number; lng: number; accuracy: number }[],
): { id: string; distance: number } | null {
  let best: { id: string; distance: number } | null = null;
  for (const t of targets) {
    const d = haversine(shooter.lat, shooter.lng, t.lat, t.lng);
    if (d < MIN_ENGAGE_M || d > range) continue;
    const tol = Math.min(deg(Math.atan((3 + t.accuracy) / d)), MAX_HIT_ANGLE_DEG);
    const diff = angleDiff(bearing(shooter.lat, shooter.lng, t.lat, t.lng), heading);
    if (diff <= tol && (!best || d < best.distance)) best = { id: t.id, distance: d };
  }
  return best;
}

export function applyDamage(p: { health: number; armor: number }, dmg: number) {
  const absorbed = Math.min(p.armor, dmg);
  p.armor -= absorbed;
  p.health -= dmg - absorbed;
  return p.health <= 0;
}
