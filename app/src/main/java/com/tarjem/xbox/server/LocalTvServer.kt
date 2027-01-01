package com.tarjem.xbox.server

import android.content.Context
import android.util.Log
import com.tarjem.xbox.data.LiveTranslationPayload
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.time.Duration.Companion.seconds

/**
 * Embedded HTTP + WebSocket server running on the phone's Wi-Fi IP (just like Sard's TV companion).
 * Open `http://<phone-ip>:8787` on any Smart TV browser, Android TV, Google TV, LG (Media Station X),
 * Samsung Tizen, or PC monitor to display real-time Arabic subtitles.
 */
class LocalTvServer(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { encodeDefaults = true }
    private val clients = CopyOnWriteArraySet<DefaultWebSocketServerSession>()

    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null
    private var currentPort: Int = 8787

    @Volatile
    private var lastPayload: LiveTranslationPayload = LiveTranslationPayload()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _connectedClients = MutableStateFlow(0)
    val connectedClients: StateFlow<Int> = _connectedClients.asStateFlow()

    private val tvHtml: String by lazy {
        context.assets.open("tv/index.html").bufferedReader().use { it.readText() }
    }

    fun start(port: Int = 8787) {
        if (_isRunning.value && currentPort == port) return
        stop()
        currentPort = port

        try {
            val engine = embeddedServer(CIO, host = "0.0.0.0", port = port) {
                install(WebSockets) {
                    pingPeriod = 15.seconds
                    timeout = 30.seconds
                    maxFrameSize = Long.MAX_VALUE
                    masking = false
                }
                routing {
                    get("/") {
                        call.respondText(tvHtml, ContentType.Text.Html.withCharset(Charsets.UTF_8))
                    }
                    get("/api/status") {
                        call.respondText(
                            """{"status":"ok","clients":${clients.size},"port":$port}""",
                            ContentType.Application.Json,
                            HttpStatusCode.OK
                        )
                    }
                    get("/api/test") {
                        broadcast(
                            lastPayload.copy(
                                type = "subtitle",
                                english = "Press A to start your adventure!",
                                arabic = "اضغط A لبدء مغامرتك!",
                                timestampMs = System.currentTimeMillis()
                            )
                        )
                        call.respondText("""{"sent":true}""", ContentType.Application.Json)
                    }
                    webSocket("/ws") {
                        clients.add(this)
                        _connectedClients.value = clients.size
                        try {
                            // Push current style + latest subtitle immediately on connect
                            send(Frame.Text(json.encodeToString(lastPayload)))
                            for (frame in incoming) {
                                // Keep listening until client disconnects
                            }
                        } catch (_: Throwable) {
                            // Client disconnected
                        } finally {
                            clients.remove(this)
                            _connectedClients.value = clients.size
                        }
                    }
                }
            }
            engine.start(wait = false)
            server = engine
            _isRunning.value = true
            Log.i(TAG, "Local TV server running at ${getDisplayUrl(port)}")
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start local TV server", t)
            _isRunning.value = false
        }
    }

    fun broadcast(payload: LiveTranslationPayload) {
        lastPayload = payload
        if (clients.isEmpty()) return
        val encoded = json.encodeToString(payload)
        scope.launch {
            val dead = mutableListOf<DefaultWebSocketServerSession>()
            for (session in clients) {
                try {
                    session.send(Frame.Text(encoded))
                } catch (_: Throwable) {
                    dead.add(session)
                }
            }
            if (dead.isNotEmpty()) {
                clients.removeAll(dead.toSet())
                _connectedClients.value = clients.size
            }
        }
    }

    fun stop() {
        scope.launch {
            clients.forEach { runCatching { it.close() } }
            clients.clear()
            _connectedClients.value = 0
        }
        server?.stop(gracePeriodMillis = 200, timeoutMillis = 500)
        server = null
        _isRunning.value = false
    }

    fun getLocalIpAddress(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            return ip
                        }
                    }
                }
            }
            "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }

    fun getDisplayUrl(port: Int = currentPort): String = "http://${getLocalIpAddress()}:$port"

    companion object {
        private const val TAG = "LocalTvServer"
    }
}
