package eu.kanade.tachiyomi.network

import okhttp3.Dns
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * IPv4-first DNS resolver with bounded OS lookup timeout (1.8s) and strict-TLS DoH
 * (1.1.1.1 / 9.9.9.9) fallback when the OS/sandbox resolver stalls or fails (fixes
 * "Name or service not known" and 25-30s glibc stub hangs such as tsundoku.com.br).
 */
object NoxDns : Dns {
    private const val TTL_MS = 300_000L
    private const val SYS_LOOKUP_TIMEOUT_MS = 1_800L
    private data class Entry(val addrs: List<InetAddress>, val expiresAt: Long)
    private val cache = ConcurrentHashMap<String, Entry>()
    private val sysLookupExec = Executors.newCachedThreadPool { r ->
        Thread(r, "nox-dns-sys").apply { isDaemon = true }
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val key = hostname.trim().lowercase()
        val now = System.currentTimeMillis()
        cache[key]?.let { if (now < it.expiresAt && it.addrs.isNotEmpty()) return it.addrs }

        val future = sysLookupExec.submit(Callable { Dns.SYSTEM.lookup(hostname) })
        try {
            val sys = future.get(SYS_LOOKUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (sys.isNotEmpty()) {
                val sorted = sys.sortedBy { if (it is Inet4Address) 0 else 1 }
                cache[key] = Entry(sorted, now + TTL_MS)
                return sorted
            }
        } catch (_: TimeoutException) {
            future.cancel(true)
            // Fall through immediately to strict-TLS DoH
        } catch (_: UnknownHostException) {
            // Fall through to strict-TLS DoH
        } catch (_: Exception) {
            // Fall through to strict-TLS DoH
        }

        val doh = lookupViaDoh(key)
        if (doh.isNotEmpty()) {
            cache[key] = Entry(doh, now + TTL_MS)
            return doh
        }
        throw UnknownHostException("Unable to resolve $hostname via system DNS or DoH")
    }

    private fun lookupViaDoh(hostname: String): List<InetAddress> {
        val endpoints = listOf(
            "https://1.1.1.1/dns-query?name=$hostname&type=A",
            "https://9.9.9.9/dns-query?name=$hostname&type=A",
        )
        for (endpoint in endpoints) {
            try {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2500
                    readTimeout = 2500
                    setRequestProperty("Accept", "application/dns-json")
                    setRequestProperty("User-Agent", "ProjectNoxDesktop/0.4.1")
                }
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val json = JSONObject(body)
                    val answers = json.optJSONArray("Answer") ?: continue
                    val out = mutableListOf<InetAddress>()
                    for (i in 0 until answers.length()) {
                        val a = answers.optJSONObject(i) ?: continue
                        if (a.optInt("type") == 1) {
                            val ip = a.optString("data").trim()
                            if (ip.isNotEmpty()) {
                                runCatching { out.add(InetAddress.getByName(ip)) }
                            }
                        }
                    }
                    if (out.isNotEmpty()) return out
                }
            } catch (_: Exception) {
                // try next DoH provider
            }
        }
        return emptyList()
    }
}
