package dev.heeler.android.core

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Find on Local Network's search (BRIDGE.md, "Local network"): NsdManager
 * looks for `_ssh._tcp` while Swift's `bonjour` event asks, reports what it
 * finds, and resolves the machine a `bonjourResolve` event names. Swift
 * decides what the sheet shows and which address a Route keeps.
 */
object Bonjour {
    private const val SERVICE_TYPE = "_ssh._tcp"
    private val main = Handler(Looper.getMainLooper())
    private var nsd: NsdManager? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private val found = LinkedHashMap<String, NsdServiceInfo>()

    fun install(context: Context) {
        nsd = context.applicationContext.getSystemService(NsdManager::class.java)
    }

    fun onSearch(searching: Boolean) {
        stop()
        if (searching) start()
    }

    private fun start() {
        val manager = nsd ?: return AppState.send("bonjour.failed", JSONObject().put("message", "no NsdManager"))
        found.clear()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                main.post {
                    if (discovery !== this) return@post
                    discovery = null
                    AppState.send("bonjour.failed", JSONObject().put("message", "NsdManager error $errorCode"))
                }
            }

            override fun onServiceFound(info: NsdServiceInfo) {
                main.post {
                    if (discovery !== this) return@post
                    found[info.serviceName] = info
                    report()
                }
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                main.post {
                    if (discovery !== this) return@post
                    found.remove(info.serviceName)
                    report()
                }
            }
        }
        discovery = listener
        manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    private fun stop() {
        discovery?.let { listener -> runCatching { nsd?.stopServiceDiscovery(listener) } }
        discovery = null
        found.clear()
    }

    private fun report() {
        val machines = JSONArray()
        found.values.forEach { info ->
            machines.put(JSONObject().put("name", info.serviceName).put("serviceType", info.serviceType).put("domain", "local."))
        }
        AppState.send("bonjour.found", JSONObject().put("machines", machines))
    }

    /** Resolves the service a `bonjourResolve` event names; Swift times the answer out. */
    @Suppress("DEPRECATION")
    fun resolve(event: JSONObject) {
        val request = event.optInt("request")
        val name = event.optString("name")
        val manager = nsd ?: return answer(JSONObject().put("request", request).put("name", name).put("failure", "no NsdManager"))
        val info = found[name] ?: NsdServiceInfo().apply {
            serviceName = name
            serviceType = event.optString("serviceType")
        }
        manager.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                answer(JSONObject().put("request", request).put("name", name).put("failure", "NsdManager error $errorCode"))
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                val hosts = if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)
                answer(
                    JSONObject().put("request", request).put("name", name).put("port", info.port)
                        .put("addresses", JSONArray(hosts.mapNotNull { it.hostAddress })),
                )
            }
        })
    }

    private fun answer(body: JSONObject) {
        main.post { AppState.send("bonjour.resolved", body) }
    }
}
