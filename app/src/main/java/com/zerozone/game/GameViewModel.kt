package com.zerozone.game

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class Screen { HOME, LOBBY, GAME, RESULT }

data class Session(val matchId: String, val playerId: String, val token: String, val code: String)

class GameViewModel : ViewModel() {
    var screen by mutableStateOf(Screen.HOME)
        private set
    var state by mutableStateOf<GameState?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set
    var online by mutableStateOf(true)
        private set
    var radius by mutableFloatStateOf(300f)
    var shotFlash by mutableLongStateOf(0L)
        private set
    var shotHit by mutableStateOf(false)
        private set

    var session: Session? = null
        private set
    var sensors: SensorHub? = null

    private var loop: Job? = null

    private fun base(action: String): JSONObject {
        val s = session ?: throw ApiException("Not in a match")
        val o = JSONObject().put("action", action).put("player_id", s.playerId).put("token", s.token)
        sensors?.let { h ->
            h.location?.let { l ->
                o.put("lat", l.latitude).put("lng", l.longitude).put("accuracy", l.accuracy.toDouble())
            }
            o.put("heading", h.heading.toDouble())
        }
        return o
    }

    fun create(name: String) = enter { Api.call(JSONObject().put("action", "create").put("name", name)) }

    fun join(name: String, code: String) =
        enter { Api.call(JSONObject().put("action", "join").put("name", name).put("code", code)) }

    private fun enter(block: suspend () -> JSONObject) {
        if (busy) return
        viewModelScope.launch {
            busy = true
            try {
                val r = block()
                session = Session(r.getString("match_id"), r.getString("player_id"), r.getString("token"), r.getString("code"))
                state = null
                screen = Screen.LOBBY
                startLoop()
            } catch (e: Exception) {
                message = e.message ?: "Something went wrong"
            } finally {
                busy = false
            }
        }
    }

    private fun startLoop() {
        loop?.cancel()
        loop = viewModelScope.launch {
            while (isActive) {
                try {
                    apply(parseState(Api.call(base("ping"))))
                    online = true
                } catch (e: Exception) {
                    online = false
                }
                delay(1000)
            }
        }
    }

    private fun apply(s: GameState) {
        state = s
        when (s.match.status) {
            "running" -> if (screen == Screen.LOBBY) screen = Screen.GAME
            "finished" -> if (screen == Screen.GAME || screen == Screen.LOBBY) screen = Screen.RESULT
        }
    }

    private fun act(
        action: String,
        extra: (JSONObject) -> Unit = {},
        onResult: (JSONObject) -> Unit = {},
    ) {
        viewModelScope.launch {
            try {
                val o = base(action)
                extra(o)
                val r = Api.call(o)
                apply(parseState(r))
                onResult(r)
            } catch (e: Exception) {
                val m = e.message ?: ""
                if (m != "Cooling down") message = m
            }
        }
    }

    fun start() = act("start", extra = { o ->
        if (sensors?.location == null) throw ApiException("Waiting for a GPS fix")
        o.put("radius", radius.toDouble())
    })

    fun shoot() = act("shoot", onResult = { r ->
        shotHit = r.optBoolean("hit")
        shotFlash = System.currentTimeMillis()
    })

    fun collect(lootId: String) = act("collect", extra = { it.put("loot_id", lootId) }, onResult = { r ->
        message = "Picked up: " + r.optString("item")
    })

    fun leave() {
        val o = try { base("leave") } catch (e: Exception) { null }
        loop?.cancel()
        if (o != null) viewModelScope.launch { try { Api.call(o) } catch (_: Exception) {} }
        session = null
        state = null
        screen = Screen.HOME
    }
}
