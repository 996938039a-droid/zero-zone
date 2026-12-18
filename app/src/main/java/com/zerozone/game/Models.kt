package com.zerozone.game

import org.json.JSONObject

data class Circle(val lat: Double, val lng: Double, val r: Double)
data class ZoneState(
    val circle: Circle, val next: Circle?, val phase: String,
    val phaseLeft: Double, val stage: Int, val dps: Double,
)
data class MatchInfo(
    val id: String, val code: String, val status: String, val hostId: String?,
    val radius: Double, val elapsed: Double, val graceLeft: Double,
    val winnerId: String?, val minPlayers: Int, val zone: ZoneState?,
)
data class MeInfo(
    val id: String, val health: Double, val armor: Double, val weapon: String, val ammo: Int,
    val alive: Boolean, val kills: Int, val lastHitBy: String?, val lastHitAt: Long?,
)
data class PlayerInfo(
    val id: String, val name: String, val lat: Double?, val lng: Double?, val accuracy: Double?,
    val health: Double, val armor: Double, val weapon: String, val kills: Int, val alive: Boolean,
)
data class LootInfo(val id: String, val lat: Double, val lng: Double, val kind: String, val supply: Boolean)
data class GameState(
    val serverTime: Long, val match: MatchInfo, val me: MeInfo,
    val players: List<PlayerInfo>, val loot: List<LootInfo>,
)

private fun JSONObject.str(k: String): String? = if (isNull(k)) null else getString(k)
private fun JSONObject.dbl(k: String): Double? = if (isNull(k)) null else getDouble(k)

private fun parseCircle(o: JSONObject) = Circle(o.getDouble("lat"), o.getDouble("lng"), o.getDouble("r"))

fun parseState(j: JSONObject): GameState {
    val m = j.getJSONObject("match")
    val zoneJson = m.optJSONObject("zone")
    val zone = zoneJson?.let {
        ZoneState(
            circle = parseCircle(it.getJSONObject("circle")),
            next = it.optJSONObject("next")?.let(::parseCircle),
            phase = it.getString("phase"),
            phaseLeft = it.getDouble("phase_left"),
            stage = it.getInt("stage"),
            dps = it.getDouble("dps"),
        )
    }
    val match = MatchInfo(
        id = m.getString("id"), code = m.getString("code"), status = m.getString("status"),
        hostId = m.str("host_id"), radius = m.getDouble("radius"), elapsed = m.getDouble("elapsed"),
        graceLeft = m.getDouble("grace_left"), winnerId = m.str("winner_id"),
        minPlayers = m.getInt("min_players"), zone = zone,
    )
    val me = j.getJSONObject("me")
    val meInfo = MeInfo(
        id = me.getString("id"), health = me.getDouble("health"), armor = me.getDouble("armor"),
        weapon = me.getString("weapon"), ammo = me.getInt("ammo"), alive = me.getBoolean("alive"),
        kills = me.getInt("kills"), lastHitBy = me.str("last_hit_by"),
        lastHitAt = if (me.isNull("last_hit_at")) null else me.getLong("last_hit_at"),
    )
    val ps = j.getJSONArray("players")
    val players = (0 until ps.length()).map { i ->
        val p = ps.getJSONObject(i)
        PlayerInfo(
            id = p.getString("id"), name = p.getString("name"), lat = p.dbl("lat"), lng = p.dbl("lng"),
            accuracy = p.dbl("accuracy"), health = p.getDouble("health"), armor = p.getDouble("armor"),
            weapon = p.getString("weapon"), kills = p.getInt("kills"), alive = p.getBoolean("alive"),
        )
    }
    val ls = j.getJSONArray("loot")
    val loot = (0 until ls.length()).map { i ->
        val l = ls.getJSONObject(i)
        LootInfo(l.getString("id"), l.getDouble("lat"), l.getDouble("lng"), l.getString("kind"), l.getBoolean("supply"))
    }
    return GameState(j.getLong("server_time"), match, meInfo, players, loot)
}
