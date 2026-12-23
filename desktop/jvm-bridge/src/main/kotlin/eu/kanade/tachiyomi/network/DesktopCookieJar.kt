package eu.kanade.tachiyomi.network

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList

data class StoredCookie(
    val name: String,
    val value: String,
    val domain: String,
    val hostOnly: Boolean = false,
    val path: String = "/",
    val expiresAt: Long = 253402300799999L,
    val secure: Boolean = false,
    val httpOnly: Boolean = false,
)

object DesktopCookieJar : CookieJar {
    private val gson = Gson()
    private val cookies = CopyOnWriteArrayList<StoredCookie>()
    @Volatile
    private var storeFile: File? = null

    fun init(file: File) {
        synchronized(this) {
            storeFile = file
            file.parentFile?.mkdirs()
            cookies.clear()
            if (file.isFile) {
                runCatching {
                    val text = file.readText(StandardCharsets.UTF_8)
                    val type = object : TypeToken<List<StoredCookie>>() {}.type
                    val loaded: List<StoredCookie>? = gson.fromJson(text, type)
                    val now = System.currentTimeMillis()
                    if (loaded != null) {
                        cookies.addAll(loaded.filter { it.expiresAt > now })
                    }
                }
            }
        }
    }

    private fun persistLocked() {
        val file = storeFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            val now = System.currentTimeMillis()
            val active = cookies.filter { it.expiresAt > now }
            tmp.writeText(gson.toJson(active), StandardCharsets.UTF_8)
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        }
    }

    private fun StoredCookie.toOkHttp(): Cookie? = runCatching {
        val b = Cookie.Builder()
            .name(name)
            .value(value)
            .path(path.ifBlank { "/" })
            .expiresAt(expiresAt)
        if (hostOnly) b.hostOnlyDomain(domain) else b.domain(domain)
        if (secure) b.secure()
        if (httpOnly) b.httpOnly()
        b.build()
    }.getOrNull()

    private fun Cookie.toStored(): StoredCookie = StoredCookie(
        name = name,
        value = value,
        domain = domain,
        hostOnly = hostOnly,
        path = path,
        expiresAt = expiresAt,
        secure = secure,
        httpOnly = httpOnly,
    )

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        synchronized(this) {
            val now = System.currentTimeMillis()
            for (c in cookies) {
                this.cookies.removeIf {
                    it.name == c.name &&
                        it.domain.equals(c.domain, ignoreCase = true) &&
                        it.path == c.path
                }
                if (c.expiresAt > now) {
                    this.cookies.add(c.toStored())
                }
            }
            persistLocked()
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        val matched = ArrayList<Cookie>()
        for (sc in cookies) {
            if (sc.expiresAt <= now) continue
            val ok = sc.toOkHttp() ?: continue
            if (ok.matches(url)) matched.add(ok)
        }
        return matched
    }

    @JvmStatic
    fun getCookieHeader(urlStr: String?): String {
        val url = urlStr?.toHttpUrlOrNull() ?: return ""
        return loadForRequest(url).joinToString("; ") { "${it.name}=${it.value}" }
    }

    @JvmStatic
    fun setCookie(urlStr: String?, rawValue: String?) {
        val url = urlStr?.toHttpUrlOrNull() ?: return
        val value = rawValue?.trim().orEmpty()
        if (value.isEmpty()) return
        val parsed = Cookie.parse(url, value) ?: return
        saveFromResponse(url, listOf(parsed))
    }

    fun setCookiesBulk(urlStr: String, items: List<StoredCookie>) {
        val url = urlStr.toHttpUrlOrNull() ?: return
        synchronized(this) {
            val now = System.currentTimeMillis()
            for (sc in items) {
                val dom = sc.domain.ifBlank { url.host }
                this.cookies.removeIf {
                    it.name == sc.name &&
                        it.domain.equals(dom, ignoreCase = true) &&
                        it.path == sc.path.ifBlank { "/" }
                }
                if (sc.expiresAt > now) {
                    this.cookies.add(sc.copy(domain = dom, path = sc.path.ifBlank { "/" }))
                }
            }
            persistLocked()
        }
    }

    fun listCookies(urlStr: String? = null): List<StoredCookie> {
        val now = System.currentTimeMillis()
        val url = urlStr?.toHttpUrlOrNull()
        return cookies.filter { sc ->
            if (sc.expiresAt <= now) return@filter false
            if (url == null) true else (sc.toOkHttp()?.matches(url) == true)
        }
    }

    fun clearForUrl(urlStr: String) {
        val url = urlStr.toHttpUrlOrNull() ?: return
        val host = url.host.lowercase()
        synchronized(this) {
            cookies.removeIf { sc ->
                val d = sc.domain.lowercase().removePrefix(".")
                host == d || host.endsWith(".$d")
            }
            persistLocked()
        }
    }

    @JvmStatic
    fun clearAll() {
        synchronized(this) {
            cookies.clear()
            persistLocked()
        }
    }

    @JvmStatic
    fun flush() {
        synchronized(this) { persistLocked() }
    }
}
