package eu.kanade.tachiyomi.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

class AndroidCookieJar : CookieJar {

    private val manager = CookieManager.getInstance()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val urlString = url.toString()

        cookies.forEach { manager.setCookie(urlString, it.toString()) }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        return get(url)
    }

    fun get(url: HttpUrl): List<Cookie> {
        val cookies = manager.getCookie(url.toString())

        return if (cookies != null && cookies.isNotEmpty()) {
            cookies.split(";").mapNotNull { Cookie.parse(url, it) }
        } else {
            emptyList()
        }
    }

    fun remove(url: HttpUrl, cookieNames: List<String>? = null, maxAge: Int = -1): Int {
        val urlString = url.toString()
        val cookies = manager.getCookie(urlString) ?: return 0

        fun List<String>.filterNames(): List<String> {
            return if (cookieNames != null) {
                this.filter { it in cookieNames }
            } else {
                this
            }
        }

        // Adapted from Komikku c563765875 (Apache-2.0): expire cookies across parent domains and partitioned storage.
        val attributes = "Max-Age=$maxAge;Path=/"
        fun expireCookie(name: String, domainSuffix: String) {
            manager.setCookie(urlString, "$name=;$attributes$domainSuffix")
            if (url.isHttps) {
                manager.setCookie(urlString, "$name=;$attributes$domainSuffix;SameSite=None;Partitioned")
            }
        }

        val siteDomain = url.topPrivateDomain()
        return cookies.split(";")
            .map { it.substringBefore("=").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .filterNames()
            .onEach { name ->
                expireCookie(name, "")
                if (siteDomain != null) {
                    var domain = url.host
                    while (true) {
                        expireCookie(name, ";Domain=$domain")
                        if (domain == siteDomain || '.' !in domain) break
                        domain = domain.substringAfter('.')
                    }
                }
            }
            .count()
    }

    fun removeAll() {
        manager.removeAllCookies {}
    }
}
