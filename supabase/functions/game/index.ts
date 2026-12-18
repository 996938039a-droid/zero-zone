// Zero Zone game server: one Supabase Edge Function, all rules enforced here.
// deno-lint-ignore-file no-explicit-any
import { createClient } from "npm:@supabase/supabase-js@2";
import {
  GRACE_S, OUTSIDE_KILL_S, STALE_S, MAX_ACC_M, PICKUP_M, WEAPONS,
  haversine, buildZone, circleAt, pickLootKind, spawnPoints, resolveShot, applyDamage,
} from "./logic.ts";

const sb = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, {
  auth: { persistSession: false },
});

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};
const MIN_PLAYERS = 2; // raise to 4 for real games
const MAX_PLAYERS = 16;

class HttpError extends Error {
  constructor(message: string, public status = 400) { super(message); }
}
const json = (b: unknown, s = 200) =>
  new Response(JSON.stringify(b), { status: s, headers: { ...CORS, "Content-Type": "application/json" } });
const isNum = (x: any) => typeof x === "number" && Number.isFinite(x);
const must = <T>(r: { data: T | null; error: any }, msg = "database error"): T => {
  if (r.error) throw new HttpError(`${msg}: ${r.error.message}`, 500);
  return r.data as T;
};

function cleanName(n: any): string {
  const s = String(n ?? "").replace(/[^\p{L}\p{N} _-]/gu, "").trim().slice(0, 16);
  if (!s) throw new HttpError("Enter a name");
  return s;
}

async function newCode(): Promise<string> {
  const letters = "ABCDEFGHJKLMNPQRSTUVWXYZ";
  for (let i = 0; i < 10; i++) {
    let c = "";
    for (let j = 0; j < 6; j++) c += letters[Math.floor(Math.random() * letters.length)];
    const { data } = await sb.from("matches").select("id").eq("code", c).maybeSingle();
    if (!data) return c;
  }
  throw new HttpError("Could not make a code, try again", 500);
}

async function auth(body: any) {
  if (!body.player_id || !body.token) throw new HttpError("Missing player", 401);
  const me = must(await sb.from("players").select("*").eq("id", body.player_id).maybeSingle());
  if (!me || me.token !== body.token) throw new HttpError("Unknown player", 401);
  return me;
}

async function loadAll(matchId: string) {
  const [m, ps, ls] = await Promise.all([
    sb.from("matches").select("*").eq("id", matchId).maybeSingle(),
    sb.from("players").select("*").eq("match_id", matchId).order("created_at"),
    sb.from("loot").select("*").eq("match_id", matchId).is("taken_by", null),
  ]);
  const match = must(m);
  if (!match) throw new HttpError("Match not found", 404);
  return { match, players: must(ps) as any[], loot: must(ls) as any[] };
}

const elapsedOf = (match: any, now: number) =>
  match.status === "running" && match.started_at ? (now - new Date(match.started_at).getTime()) / 1000 : 0;

// Zone damage for one player over the time since their last tick. Returns the DB patch.
function zonePatch(p: any, match: any, now: number): Record<string, any> {
  const patch: Record<string, any> = { last_tick: new Date(now).toISOString() };
  if (match.status !== "running" || !p.alive) return patch;
  const el = elapsedOf(match, now);
  if (el < GRACE_S) { patch.outside_since = null; return patch; }
  const circ = circleAt(match.zone, el);
  const lastTick = p.last_tick ? new Date(p.last_tick).getTime() : now;
  const dt = Math.min(Math.max((now - lastTick) / 1000, 0), 5);
  const stale = now - new Date(p.last_seen).getTime() > STALE_S * 1000;
  let out = stale;
  if (!stale && isNum(p.lat) && isNum(p.lng)) {
    const d = haversine(p.lat, p.lng, circ.lat, circ.lng);
    out = d - Math.min(p.accuracy ?? 0, 10) > circ.r;
  }
  if (!out) { patch.outside_since = null; return patch; }
  const since = p.outside_since ? new Date(p.outside_since).getTime() : now;
  patch.outside_since = new Date(since).toISOString();
  const health = p.health - dt * circ.dps;
  patch.health = Math.max(0, health);
  if (health <= 0 || now - since >= OUTSIDE_KILL_S * 1000) {
    patch.health = Math.max(0, health);
    patch.alive = false;
    patch.eliminated_at = new Date(now).toISOString();
  }
  return patch;
}

async function updatePlayer(p: any, patch: Record<string, any>) {
  Object.assign(p, patch);
  must(await sb.from("players").update(patch).eq("id", p.id), "update player");
}

async function checkFinish(match: any, players: any[], now: number) {
  if (match.status !== "running") return;
  const alive = players.filter((p) => p.alive);
  if (alive.length <= 1) {
    match.status = "finished";
    match.winner_id = alive[0]?.id ?? null;
    must(await sb.from("matches").update({ status: "finished", winner_id: match.winner_id }).eq("id", match.id));
  }
}

async function maybeSupplyDrop(match: any, loot: any[], now: number) {
  if (match.status !== "running") return;
  const circ = circleAt(match.zone, elapsedOf(match, now));
  if (circ.stage <= match.supply_stage) return;
  // Claim this stage atomically so two simultaneous pings do not both spawn drops.
  const claim = must(
    await sb.from("matches").update({ supply_stage: circ.stage }).eq("id", match.id).eq("supply_stage", match.supply_stage).select("id"),
  );
  match.supply_stage = circ.stage;
  if (!claim || claim.length === 0) return;
  const rows = spawnPoints(circ.lat, circ.lng, circ.r * 0.8, 3, 15).map((p) => ({
    match_id: match.id, lat: p.lat, lng: p.lng, kind: pickLootKind(true), supply: true,
  }));
  const ins = must(await sb.from("loot").insert(rows).select("*"));
  loot.push(...(ins as any[]));
}

function stateOf(match: any, me: any, players: any[], loot: any[], now: number) {
  const el = elapsedOf(match, now);
  let zone: any = null;
  if (match.status === "running" && match.zone) {
    const c = circleAt(match.zone, el);
    zone = {
      circle: { lat: c.lat, lng: c.lng, r: c.r }, next: c.next, phase: c.phase,
      phase_left: c.left, stage: c.stage, dps: c.dps,
    };
  }
  return {
    server_time: now,
    match: {
      id: match.id, code: match.code, status: match.status, host_id: match.host_id,
      radius: match.radius, elapsed: el, grace_left: match.status === "running" ? Math.max(0, GRACE_S - el) : GRACE_S,
      winner_id: match.winner_id, min_players: MIN_PLAYERS, zone,
    },
    me: {
      id: me.id, health: me.health, armor: me.armor, weapon: me.weapon, ammo: me.ammo,
      alive: me.alive, kills: me.kills, last_hit_by: me.last_hit_by,
      last_hit_at: me.last_hit_at ? new Date(me.last_hit_at).getTime() : null,
    },
    players: players.map((p) => ({
      id: p.id, name: p.name, lat: p.lat, lng: p.lng, accuracy: p.accuracy, heading: p.heading,
      health: p.health, armor: p.armor, weapon: p.weapon, kills: p.kills, alive: p.alive,
    })),
    loot: loot.map((l) => ({ id: l.id, lat: l.lat, lng: l.lng, kind: l.kind, supply: l.supply })),
  };
}

function positionPatch(body: any): Record<string, any> {
  const patch: Record<string, any> = { last_seen: new Date().toISOString() };
  if (isNum(body.lat) && isNum(body.lng) && Math.abs(body.lat) <= 90 && Math.abs(body.lng) <= 180) {
    patch.lat = body.lat; patch.lng = body.lng;
    if (isNum(body.accuracy)) patch.accuracy = Math.max(0, body.accuracy);
  }
  if (isNum(body.heading)) patch.heading = ((body.heading % 360) + 360) % 360;
  return patch;
}

// ---------- actions ----------

async function create(body: any) {
  const name = cleanName(body.name);
  const code = await newCode();
  const match = must(await sb.from("matches").insert({ code }).select("*").single());
  const token = crypto.randomUUID();
  const p = must(await sb.from("players").insert({ match_id: match.id, token, name }).select("*").single());
  must(await sb.from("matches").update({ host_id: p.id }).eq("id", match.id));
  return { match_id: match.id, player_id: p.id, token, code };
}

async function join(body: any) {
  const name = cleanName(body.name);
  const code = String(body.code ?? "").toUpperCase().trim();
  const match = must(await sb.from("matches").select("*").eq("code", code).maybeSingle());
  if (!match) throw new HttpError("No match with that code", 404);
  if (match.status !== "lobby") throw new HttpError("That match has already started");
  const { count } = await sb.from("players").select("id", { count: "exact", head: true }).eq("match_id", match.id);
  if ((count ?? 0) >= MAX_PLAYERS) throw new HttpError("Match is full");
  const token = crypto.randomUUID();
  const p = must(await sb.from("players").insert({ match_id: match.id, token, name }).select("*").single());
  return { match_id: match.id, player_id: p.id, token, code };
}

async function ping(body: any) {
  const me = await auth(body);
  const now = Date.now();
  const { match, players, loot } = await loadAll(me.match_id);
  const mine = players.find((p) => p.id === me.id)!;
  const patch = { ...positionPatch(body) };
  Object.assign(mine, patch);
  Object.assign(patch, zonePatch(mine, match, now));
  await updatePlayer(mine, patch);
  // Players who stopped reporting still take zone damage.
  for (const p of players) {
    if (p.id !== mine.id && p.alive && match.status === "running" && now - new Date(p.last_seen).getTime() > STALE_S * 1000) {
      await updatePlayer(p, zonePatch(p, match, now));
    }
  }
  await maybeSupplyDrop(match, loot, now);
  await checkFinish(match, players, now);
  return stateOf(match, mine, players, loot, now);
}

async function start(body: any) {
  const me = await auth(body);
  const { match, players } = await loadAll(me.match_id);
  if (match.host_id !== me.id) throw new HttpError("Only the host can start", 403);
  if (match.status !== "lobby") throw new HttpError("Already started");
  if (players.length < MIN_PLAYERS) throw new HttpError(`Need at least ${MIN_PLAYERS} players`);
  if (!isNum(body.lat) || !isNum(body.lng)) throw new HttpError("Host location not available yet");
  const radius = Math.min(500, Math.max(100, isNum(body.radius) ? body.radius : 300));
  const now = Date.now();
  const zone = buildZone(body.lat, body.lng, radius);
  const upd = {
    status: "running", center_lat: body.lat, center_lng: body.lng, radius, zone,
    started_at: new Date(now).toISOString(), supply_stage: 1,
  };
  must(await sb.from("matches").update(upd).eq("id", match.id));
  Object.assign(match, upd);
  const reset = { health: 100, armor: 0, weapon: "pistol", ammo: 0, alive: true, kills: 0, outside_since: null, last_tick: new Date(now).toISOString() };
  must(await sb.from("players").update(reset).eq("match_id", match.id));
  for (const p of players) Object.assign(p, reset);
  const rows = spawnPoints(body.lat, body.lng, radius * 0.9, 12, 25).map((p) => ({
    match_id: match.id, lat: p.lat, lng: p.lng, kind: pickLootKind(false),
  }));
  const loot = must(await sb.from("loot").insert(rows).select("*")) as any[];
  const mine = players.find((p) => p.id === me.id)!;
  return stateOf(match, mine, players, loot, now);
}

async function shoot(body: any) {
  const me = await auth(body);
  const now = Date.now();
  const { match, players, loot } = await loadAll(me.match_id);
  const mine = players.find((p) => p.id === me.id)!;
  if (match.status !== "running") throw new HttpError("Match is not running");
  if (!mine.alive) throw new HttpError("You are out");
  if (elapsedOf(match, now) < GRACE_S) throw new HttpError("Weapons locked during the grace period");
  const w = WEAPONS[mine.weapon] ?? WEAPONS.pistol;
  if (mine.last_shot_at && now - new Date(mine.last_shot_at).getTime() < (1000 / w.rate) * 0.9) {
    throw new HttpError("Cooling down", 429);
  }
  if (w.mag > 0 && mine.ammo <= 0) throw new HttpError("Out of ammo");
  if (!isNum(body.heading)) throw new HttpError("No heading");
  const pos = positionPatch(body);
  // Trust the shooter's fresh fix only if it is near their last stored one.
  if (isNum(mine.lat) && pos.lat !== undefined && haversine(mine.lat, mine.lng, pos.lat, pos.lng) > 25) {
    delete pos.lat; delete pos.lng; delete pos.accuracy;
  }
  Object.assign(mine, pos);
  if (!isNum(mine.lat)) throw new HttpError("No GPS fix");
  if ((mine.accuracy ?? 99) > MAX_ACC_M) throw new HttpError("GPS too weak to shoot");
  const targets = players
    .filter((p) => p.id !== mine.id && p.alive && isNum(p.lat) && (p.accuracy ?? 99) <= MAX_ACC_M &&
      now - new Date(p.last_seen).getTime() <= STALE_S * 1000)
    .map((p) => ({ id: p.id, lat: p.lat, lng: p.lng, accuracy: p.accuracy ?? MAX_ACC_M }));
  const hit = resolveShot({ lat: mine.lat, lng: mine.lng }, body.heading, w.range, targets);
  const shooterPatch: Record<string, any> = { ...pos, last_shot_at: new Date(now).toISOString() };
  if (w.mag > 0) shooterPatch.ammo = mine.ammo - 1;
  let killed = false;
  let damage = 0;
  if (hit) {
    const t = players.find((p) => p.id === hit.id)!;
    damage = w.dmg;
    killed = applyDamage(t, damage);
    const tp: Record<string, any> = {
      health: Math.max(0, t.health), armor: t.armor, last_hit_by: mine.id, last_hit_at: new Date(now).toISOString(),
    };
    if (killed) { tp.alive = false; tp.eliminated_at = new Date(now).toISOString(); shooterPatch.kills = mine.kills + 1; }
    await updatePlayer(t, tp);
  }
  await updatePlayer(mine, shooterPatch);
  await checkFinish(match, players, now);
  return { hit: !!hit, target_id: hit?.id ?? null, damage, killed, ...stateOf(match, mine, players, loot, now) };
}

async function collect(body: any) {
  const me = await auth(body);
  const now = Date.now();
  const { match, players, loot } = await loadAll(me.match_id);
  const mine = players.find((p) => p.id === me.id)!;
  if (match.status !== "running") throw new HttpError("Match is not running");
  if (!mine.alive) throw new HttpError("You are out");
  const item = loot.find((l) => l.id === body.loot_id);
  if (!item) throw new HttpError("Already taken");
  Object.assign(mine, positionPatch(body));
  if (!isNum(mine.lat)) throw new HttpError("No GPS fix");
  const reach = PICKUP_M + Math.min(mine.accuracy ?? 0, 8);
  if (haversine(mine.lat, mine.lng, item.lat, item.lng) > reach) throw new HttpError("Too far from the item");
  const circ = circleAt(match.zone, elapsedOf(match, now));
  if (haversine(circ.lat, circ.lng, item.lat, item.lng) > circ.r) throw new HttpError("That item is outside the zone");
  const claimed = must(await sb.from("loot").update({ taken_by: mine.id }).eq("id", item.id).is("taken_by", null).select("id"));
  if (!claimed || claimed.length === 0) throw new HttpError("Someone got there first");
  loot.splice(loot.indexOf(item), 1);
  const patch: Record<string, any> = {};
  switch (item.kind) {
    case "smg": case "rifle": case "sniper":
      patch.weapon = item.kind; patch.ammo = WEAPONS[item.kind].mag; break;
    case "bandage": patch.health = Math.min(100, mine.health + 15); break;
    case "medkit": patch.health = Math.min(100, mine.health + 50); break;
    case "armor": patch.armor = Math.min(60, mine.armor + 30); break;
    case "ammo": patch.ammo = WEAPONS[mine.weapon]?.mag ?? 0; break;
  }
  await updatePlayer(mine, patch);
  return { item: item.kind, ...stateOf(match, mine, players, loot, now) };
}

async function leave(body: any) {
  const me = await auth(body);
  const { match, players } = await loadAll(me.match_id);
  if (match.status === "lobby") {
    must(await sb.from("players").delete().eq("id", me.id));
    const rest = players.filter((p) => p.id !== me.id);
    if (rest.length === 0) must(await sb.from("matches").delete().eq("id", match.id));
    else if (match.host_id === me.id) must(await sb.from("matches").update({ host_id: rest[0].id }).eq("id", match.id));
  } else if (match.status === "running" && me.alive) {
    await updatePlayer(me, { alive: false, eliminated_at: new Date().toISOString() });
    await checkFinish(match, players.map((p) => (p.id === me.id ? me : p)), Date.now());
  }
  return { ok: true };
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  try {
    const body = await req.json();
    switch (body.action) {
      case "create": return json(await create(body));
      case "join": return json(await join(body));
      case "ping": return json(await ping(body));
      case "start": return json(await start(body));
      case "shoot": return json(await shoot(body));
      case "collect": return json(await collect(body));
      case "leave": return json(await leave(body));
      default: throw new HttpError("Unknown action");
    }
  } catch (e) {
    if (e instanceof HttpError) return json({ error: e.message }, e.status);
    console.error(e);
    return json({ error: "Server error" }, 500);
  }
});
