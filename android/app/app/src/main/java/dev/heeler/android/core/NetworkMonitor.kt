package dev.heeler.android.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reports the default network to the core as `network.path` (BRIDGE.md,
 * "App"), on every change ConnectivityManager reports.
 */
class NetworkMonitor(context: Context, private val report: (JSONObject) -> Unit) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private var last: JSONObject? = null

    fun start() {
        manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = publish(network)
            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = publish(network)
            override fun onLost(network: Network) = publish(null)
            override fun onUnavailable() = publish(null)
        })
        publish(manager.activeNetwork)
    }

    @Synchronized
    private fun publish(network: Network?) {
        val capabilities = network?.let { manager.getNetworkCapabilities(it) }
        val properties = network?.let { manager.getLinkProperties(it) }
        val satisfied = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val name = properties?.interfaceName
        val gateways = properties?.routes.orEmpty()
            .filter { it.isDefaultRoute && it.hasGateway() }
            .mapNotNull { it.gateway?.hostAddress }
            .distinct()
        val path = JSONObject()
            .put("satisfied", satisfied)
            .put("interfaces", JSONArray(listOfNotNull(name)))
            .put("gateways", JSONArray(gateways))
            .put("defaultInterface", name ?: JSONObject.NULL)
        if (path.toString() == last?.toString()) return
        last = path
        report(path)
    }
}
