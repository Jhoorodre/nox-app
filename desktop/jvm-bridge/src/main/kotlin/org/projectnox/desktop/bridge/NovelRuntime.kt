package org.projectnox.desktop.bridge

import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Elements
import org.mozilla.javascript.*
import java.io.File
import java.net.URI
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Pure-JVM Light Novel JS plugin executor (LNReader / Project Nox `novel-extensoes` compatible)
 * powered by Mozilla Rhino 1.8.0 (CommonJS host + synchronous Promise + OkHttp fetch + Jsoup cheerio).
 *
 * Explicitly tags every result with `runtime: "rhino-lnreader-js"` (when the plugin's actual JS
 * methods ran) or `"jsoup-fallback"` (only when the plugin JS itself could not be evaluated), so
 * callers and reports stay 100% honest.
 */
object NovelRuntime {
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(eu.kanade.tachiyomi.network.NoxDns)
            .cookieJar(eu.kanade.tachiyomi.network.DesktopCookieJar)
            .addInterceptor(eu.kanade.tachiyomi.network.UserAgentInterceptor { DEFAULT_UA })
            .addInterceptor(eu.kanade.tachiyomi.network.CloudflareInterceptor())
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 16; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Mobile Safari/537.36"

    private val pluginCache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    @JvmStatic
    fun httpFetch(url: String, method: String?, headersJson: String?, bodyStr: String?): String {
        val m = (method ?: "GET").uppercase()
        return try {
            val reqBuilder = Request.Builder().url(url)
                .header("User-Agent", DEFAULT_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "pt-BR,pt;q=0.9,en-US;q=0.8,en;q=0.7")
            var explicitCt: String? = null
            if (!headersJson.isNullOrBlank()) {
                runCatching {
                    val obj = Json.parseToJsonElement(headersJson).jsonObject
                    for ((k, v) in obj) {
                        val sv = v.jsonPrimitive.contentOrNull ?: continue
                        if (sv.isNotBlank()) {
                            if (k.equals("content-type", ignoreCase = true)) explicitCt = sv
                            reqBuilder.header(k, sv)
                        }
                    }
                }
            }
            if (m == "POST" || m == "PUT" || m == "PATCH") {
                val ct = (explicitCt ?: "application/x-www-form-urlencoded; charset=utf-8").toMediaTypeOrNull()
                reqBuilder.method(m, (bodyStr ?: "").toRequestBody(ct))
            } else if (m == "HEAD") {
                reqBuilder.head()
            } else {
                reqBuilder.get()
            }
            http.newCall(reqBuilder.build()).execute().use { resp ->
                val text = if (m == "HEAD") "" else resp.body.string()
                val finalUrl = resp.request.url.toString()
                buildJsonObject {
                    put("ok", resp.isSuccessful)
                    put("status", resp.code)
                    put("statusText", resp.message)
                    put("url", finalUrl)
                    put("body", text)
                    put("contentType", resp.header("Content-Type") ?: "")
                }.toString()
            }
        } catch (e: Throwable) {
            buildJsonObject {
                put("ok", false)
                put("status", 0)
                put("statusText", e.message ?: e.javaClass.simpleName)
                put("url", url)
                put("body", "")
                put("error", "${e.javaClass.simpleName}: ${e.message}")
            }.toString()
        }
    }

    @JvmStatic
    fun jsoupParse(html: String?, baseUrl: String?): Document =
        if (!baseUrl.isNullOrBlank()) Jsoup.parse(html.orEmpty(), baseUrl) else Jsoup.parse(html.orEmpty())

    @JvmStatic
    fun base64Encode(s: String): String = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    @JvmStatic
    fun base64Decode(s: String): String = String(Base64.getDecoder().decode(s), Charsets.UTF_8)

    @JvmStatic
    fun aesEncrypt(plain: String, key: String, iv: String?, mode: String?): String = runCatching {
        val m = (mode ?: "CBC").uppercase()
        val transform = if (m.contains("ECB")) "AES/ECB/PKCS5Padding" else "AES/CBC/PKCS5Padding"
        val cipher = javax.crypto.Cipher.getInstance(transform)
        val keyBytes = key.toByteArray(Charsets.UTF_8).let { kb ->
            when {
                kb.size == 16 || kb.size == 24 || kb.size == 32 -> kb
                kb.size < 16 -> kb.copyOf(16)
                kb.size < 24 -> kb.copyOf(24)
                else -> kb.copyOf(32)
            }
        }
        val secret = javax.crypto.spec.SecretKeySpec(keyBytes, "AES")
        if (m.contains("ECB")) {
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secret)
        } else {
            val ivBytes = (iv ?: "").toByteArray(Charsets.UTF_8).copyOf(16)
            cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, secret, javax.crypto.spec.IvParameterSpec(ivBytes))
        }
        Base64.getEncoder().encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }.getOrDefault("")

    @JvmStatic
    fun aesDecrypt(cipherB64: String, key: String, iv: String?, mode: String?): String = runCatching {
        val m = (mode ?: "CBC").uppercase()
        val transform = if (m.contains("ECB")) "AES/ECB/PKCS5Padding" else "AES/CBC/PKCS5Padding"
        val cipher = javax.crypto.Cipher.getInstance(transform)
        val keyBytes = key.toByteArray(Charsets.UTF_8).let { kb ->
            when {
                kb.size == 16 || kb.size == 24 || kb.size == 32 -> kb
                kb.size < 16 -> kb.copyOf(16)
                kb.size < 24 -> kb.copyOf(24)
                else -> kb.copyOf(32)
            }
        }
        val secret = javax.crypto.spec.SecretKeySpec(keyBytes, "AES")
        if (m.contains("ECB")) {
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secret)
        } else {
            val ivBytes = (iv ?: "").toByteArray(Charsets.UTF_8).copyOf(16)
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, secret, javax.crypto.spec.IvParameterSpec(ivBytes))
        }
        String(cipher.doFinal(Base64.getDecoder().decode(cipherB64)), Charsets.UTF_8)
    }.getOrDefault("")

    @JvmStatic
    fun encodeUriSafe(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    @JvmStatic
    fun decodeUriSafe(s: String): String = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    private fun fetchUrl(url: String, method: String = "GET", headersJson: String? = null, bodyStr: String? = null): Triple<Int, String, String> {
        val raw = httpFetch(url, method, headersJson, bodyStr)
        val obj = Json.parseToJsonElement(raw).jsonObject
        val err = obj["error"]?.jsonPrimitive?.contentOrNull
        if (!err.isNullOrBlank() && (obj["status"]?.jsonPrimitive?.intOrNull ?: 0) == 0) {
            throw IllegalStateException(err)
        }
        return Triple(
            obj["status"]?.jsonPrimitive?.intOrNull ?: 0,
            obj["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            obj["url"]?.jsonPrimitive?.contentOrNull ?: url
        )
    }

    private fun loadPluginScript(params: JsonObject): Pair<String, String> {
        val jsPath = params["jsPath"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val jsUrl = (params["jsUrl"]?.jsonPrimitive?.contentOrNull
            ?: params["pluginUrl"]?.jsonPrimitive?.contentOrNull)?.trim().orEmpty()
        if (jsPath.isNotEmpty() && File(jsPath).isFile) {
            return File(jsPath).readText(Charsets.UTF_8) to jsPath
        }
        if (jsUrl.isNotEmpty()) {
            pluginCache[jsUrl]?.let { return it }
            val (code, text, _) = fetchUrl(jsUrl)
            if (code in 200..299 && text.isNotBlank()) {
                val pair = text to jsUrl
                pluginCache[jsUrl] = pair
                return pair
            }
            throw IllegalStateException("Falha baixando plugin JS (HTTP $code): $jsUrl")
        }
        throw IllegalArgumentException("Missing jsPath or jsUrl/pluginUrl")
    }

    private fun resolveUrl(base: String, rel: String): String {
        val r = rel.trim()
        if (r.isEmpty()) return ""
        if (r.startsWith("http://") || r.startsWith("https://")) return r
        if (r.startsWith("//")) return "https:$r"
        return runCatching { URI(base).resolve(r).toString() }.getOrElse {
            val b = base.trimEnd('/')
            if (r.startsWith("/")) "$b$r" else "$b/$r"
        }
    }

    /**
     * Evaluates an LNReader CommonJS plugin in Rhino 1.8.0 and invokes a named plugin method.
     */
    private fun evalPluginCall(script: String, scriptUrl: String, callExpr: String): JsonObject {
        val cx = Context.enter()
        cx.languageVersion = Context.VERSION_ES6
        cx.isInterpretedMode = true
        cx.optimizationLevel = -1
        try {
            val scope = cx.initStandardObjects()
            ScriptableObject.putProperty(scope, "__noxJava", Context.javaToJS(this, scope))
            cx.evaluateString(scope, bootstrapLnReaderJs(), "nox-lnreader-host.js", 1, null)
            // Patch minor unsupported syntax if present in transpiled bundles (e.g. nullish/global)
            val safeScript = script
                .replace("globalThis", "this")
            cx.evaluateString(scope, safeScript, scriptUrl, 1, null)
            val raw = cx.evaluateString(scope, callExpr, "nox-lnreader-call.js", 1, null)
            val jsonStr = Context.toString(raw)
            return Json.parseToJsonElement(jsonStr).jsonObject
        } finally {
            Context.exit()
        }
    }

    private fun bootstrapLnReaderJs(): String = """
        var exports = {};
        var module = { exports: exports };
        var console = { log: function(){}, warn: function(){}, error: function(){}, debug: function(){}, info: function(){} };
        var setTimeout = function(fn) { if (typeof fn === 'function') fn(); return 0; };
        var clearTimeout = function() {};
        var setInterval = function() { return 0; };
        var clearInterval = function() {};

        // Synchronous Promise polyfill so TypeScript __awaiter/__generator runs cleanly in Rhino!
        function __NoxPromise(executor) {
          this._state = 'pending';
          this._value = undefined;
          this._thens = [];
          var self = this;
          function resolve(val) {
            if (self._state !== 'pending') return;
            if (val && typeof val.then === 'function') {
              val.then(resolve, reject);
              return;
            }
            self._state = 'fulfilled';
            self._value = val;
            self._flush();
          }
          function reject(err) {
            if (self._state !== 'pending') return;
            self._state = 'rejected';
            self._value = err;
            self._flush();
          }
          try {
            if (typeof executor === 'function') executor(resolve, reject);
          } catch (e) { reject(e); }
        }
        __NoxPromise.prototype._flush = function() {
          var q = this._thens;
          this._thens = [];
          for (var i = 0; i < q.length; i++) {
            var item = q[i];
            if (this._state === 'fulfilled') {
              if (item.onFulfilled) {
                try { item.resolve(item.onFulfilled(this._value)); } catch (e) { item.reject(e); }
              } else item.resolve(this._value);
            } else {
              if (item.onRejected) {
                try { item.resolve(item.onRejected(this._value)); } catch (e) { item.reject(e); }
              } else item.reject(this._value);
            }
          }
        };
        __NoxPromise.prototype.then = function(onFulfilled, onRejected) {
          var self = this;
          return new __NoxPromise(function(resolve, reject) {
            self._thens.push({ onFulfilled: onFulfilled, onRejected: onRejected, resolve: resolve, reject: reject });
            if (self._state !== 'pending') self._flush();
          });
        };
        __NoxPromise.prototype['catch'] = function(onRejected) { return this.then(null, onRejected); };
        __NoxPromise.prototype['finally'] = function(cb) {
          return this.then(function(v){ if (cb) cb(); return v; }, function(e){ if (cb) cb(); throw e; });
        };
        __NoxPromise.resolve = function(v) {
          if (v instanceof __NoxPromise) return v;
          return new __NoxPromise(function(res){ res(v); });
        };
        __NoxPromise.reject = function(e) { return new __NoxPromise(function(_, rej){ rej(e); }); };
        __NoxPromise.all = function(arr) {
          var out = [];
          var err = null;
          for (var i = 0; i < arr.length; i++) {
            var p = __NoxPromise.resolve(arr[i]);
            p.then(function(v){ out.push(v); }, function(e){ err = e; });
          }
          return err ? __NoxPromise.reject(err) : __NoxPromise.resolve(out);
        };
        var Promise = __NoxPromise;

        function URLSearchParams(init) {
          this._pairs = [];
          if (typeof init === 'string') {
            var s = init.charAt(0) === '?' ? init.slice(1) : init;
            if (s) {
              var parts = s.split('&');
              for (var i = 0; i < parts.length; i++) {
                var kv = parts[i].split('=');
                if (kv[0]) this._pairs.push([__noxJava.decodeUriSafe(kv[0]), __noxJava.decodeUriSafe(kv[1] || '')]);
              }
            }
          } else if (init && typeof init === 'object') {
            for (var k in init) if (Object.prototype.hasOwnProperty.call(init, k)) this._pairs.push([k, String(init[k])]);
          }
        }
        URLSearchParams.prototype.append = function(k, v) { this._pairs.push([String(k), String(v)]); };
        URLSearchParams.prototype.set = function(k, v) {
          var ks = String(k); var found = false;
          for (var i = 0; i < this._pairs.length; i++) {
            if (this._pairs[i][0] === ks) { this._pairs[i][1] = String(v); found = true; break; }
          }
          if (!found) this._pairs.push([ks, String(v)]);
        };
        URLSearchParams.prototype.get = function(k) {
          for (var i = 0; i < this._pairs.length; i++) if (this._pairs[i][0] === k) return this._pairs[i][1];
          return null;
        };
        URLSearchParams.prototype.has = function(k) { return this.get(k) !== null; };
        URLSearchParams.prototype.toString = function() {
          var out = [];
          for (var i = 0; i < this._pairs.length; i++) {
            out.push(__noxJava.encodeUriSafe(this._pairs[i][0]) + '=' + __noxJava.encodeUriSafe(this._pairs[i][1]));
          }
          return out.join('&');
        };

        function URL(u, base) {
          var s = String(u || '');
          if (s.indexOf('//') === 0) {
            var bp = base && String(base).match(/^(https?:)/i);
            s = (bp ? bp[1] : 'https:') + s;
          } else if (base && !/^https?:\/\//i.test(s)) {
            var b = String(base).replace(/\/$/, '');
            s = s.charAt(0) === '/' ? b.replace(/^(https?:\/\/[^\/]+).*$/, '$1') + s : b + '/' + s;
          }
          this.href = s;
          var m = s.match(/^(https?:)\/\/([^\/?#]+)([^?#]*)(\?[^#]*)?(#.*)?$/i);
          this.protocol = m ? m[1] : 'https:';
          this.host = m ? m[2] : '';
          this.hostname = this.host.split(':')[0];
          this.port = this.host.indexOf(':') !== -1 ? this.host.split(':')[1] : '';
          this.origin = m ? (m[1] + '//' + m[2]) : '';
          this.pathname = m ? (m[3] || '/') : '/';
          this.search = m ? (m[4] || '') : '';
          this.hash = m ? (m[5] || '') : '';
          this.searchParams = new URLSearchParams(this.search);
          this.toString = function() {
            var qs = this.searchParams.toString();
            return this.origin + this.pathname + (qs ? '?' + qs : '') + this.hash;
          };
        }

        function atob(s) { return String(__noxJava.base64Decode(String(s || ''))); }
        function btoa(s) { return String(__noxJava.base64Encode(String(s || ''))); }
        function TextEncoder() {}
        TextEncoder.prototype.encode = function(str) {
          var utf8 = unescape(encodeURIComponent(String(str == null ? '' : str)));
          var bytes = new Uint8Array(utf8.length);
          for (var i = 0; i < utf8.length; i++) bytes[i] = utf8.charCodeAt(i);
          return bytes;
        };
        function TextDecoder() {}
        TextDecoder.prototype.decode = function(arr) {
          if (!arr) return '';
          var s = '';
          for (var i = 0; i < arr.length; i++) s += String.fromCharCode(arr[i] & 0xff);
          try { return decodeURIComponent(escape(s)); } catch (_e) { return s; }
        };

        function __noxFetch(url, init) {
          var method = (init && init.method) ? String(init.method) : 'GET';
          var headers = (init && init.headers) ? init.headers : {};
          var body = (init && init.body != null) ? (typeof init.body === 'string' ? init.body : String(init.body)) : null;
          var raw = JSON.parse(String(__noxJava.httpFetch(String(url), method, JSON.stringify(headers), body)));
          return __NoxPromise.resolve({
            ok: !!raw.ok,
            status: raw.status || 0,
            statusText: raw.statusText || '',
            url: raw.url || String(url),
            headers: { get: function(n){ return String(n).toLowerCase() === 'content-type' ? (raw.contentType || '') : null; } },
            text: function(){ return __NoxPromise.resolve(raw.body || ''); },
            json: function(){ return __NoxPromise.resolve(JSON.parse(raw.body || 'null')); },
            arrayBuffer: function(){ return __NoxPromise.resolve(null); }
          });
        }
        var fetch = __noxFetch;

        // Proper JS DOM node wrapper so .attribs / .name / .type work without NativeJavaObject errors
        function __noxWrapDomNode(el) {
          if (!el) return null;
          if (el._noxWrapped) return el;
          var at = {};
          try {
            if (el.attributes) {
              var attrs = el.attributes();
              if (attrs) {
                var it = attrs.iterator();
                while (it.hasNext()) { var a = it.next(); at[String(a.getKey())] = String(a.getValue()); }
              }
            }
          } catch (_e) {}
          var nodeType = 'tag';
          var tagName = '';
          try { tagName = String(el.tagName ? el.tagName() : (el.nodeName ? el.nodeName() : '')).toLowerCase(); } catch (_e) {}
          if (tagName === '#text') nodeType = 'text';
          else if (tagName === '#comment') nodeType = 'comment';
          else if (tagName === '#document' || tagName === '#root') nodeType = 'root';
          return {
            _noxWrapped: true,
            _el: el,
            type: nodeType,
            name: tagName,
            tagName: tagName,
            attribs: at,
            data: (nodeType === 'text' || nodeType === 'comment') ? String(el.text ? el.text() : '') : '',
            select: function(s){ return el.select(s); },
            text: function(){ return el.text ? String(el.text()) : ''; },
            html: function(){ return el.html ? String(el.html()) : ''; },
            outerHtml: function(){ return el.outerHtml ? String(el.outerHtml()) : ''; },
            attr: function(n, v){ return v !== undefined ? el.attr(String(n), String(v)) : (el.hasAttr && el.hasAttr(String(n)) ? String(el.attr(String(n))) : undefined); },
            hasAttr: function(n){ return el.hasAttr ? !!el.hasAttr(String(n)) : false; },
            removeAttr: function(n){ if (el.removeAttr) el.removeAttr(String(n)); },
            hasClass: function(c){ return el.hasClass ? !!el.hasClass(String(c)) : false; },
            is: function(s){ return el.is ? !!el.is(String(s)) : false; },
            remove: function(){ try { if (el.remove && el.parentNode && el.parentNode() !== null) el.remove(); } catch (_e) {} },
            empty: function(){ try { if (el.empty) el.empty(); } catch (_e) {} },
            before: function(h){ try { if (el.before && el.parentNode && el.parentNode() !== null) el.before(h); } catch (_e) {} },
            after: function(h){ try { if (el.after && el.parentNode && el.parentNode() !== null) el.after(h); } catch (_e) {} },
            append: function(h){ try { if (el.append) el.append(h); } catch (_e) {} },
            prepend: function(h){ try { if (el.prepend) el.prepend(h); } catch (_e) {} },
            closest: function(s){ return el.closest ? el.closest(String(s)) : null; },
            siblingElements: function(){ return el.siblingElements ? el.siblingElements() : null; },
            nextElementSibling: function(){ return el.nextElementSibling ? el.nextElementSibling() : null; },
            previousElementSibling: function(){ return el.previousElementSibling ? el.previousElementSibling() : null; },
            children: function(){ return el.children ? el.children() : null; },
            parent: function(){ return el.parent ? el.parent() : null; }
          };
        }
        var __noxStorageMap = {};
        var __noxStorage = {
          get: function(k) { return Object.prototype.hasOwnProperty.call(__noxStorageMap, String(k)) ? __noxStorageMap[String(k)] : undefined; },
          set: function(k, v) { __noxStorageMap[String(k)] = v; },
          delete: function(k) { delete __noxStorageMap[String(k)]; },
          clearAll: function() { __noxStorageMap = {}; },
          getAllKeys: function() { return Object.keys(__noxStorageMap); }
        };
        var localStorage = {
          getItem: function(k) { var v = __noxStorage.get(k); return v === undefined ? null : String(v); },
          setItem: function(k, v) { __noxStorage.set(k, String(v)); },
          removeItem: function(k) { __noxStorage.delete(k); },
          clear: function() { __noxStorage.clearAll(); }
        };
        var sessionStorage = localStorage;

        function __noxHtmlParser2Walk(node, cbs) {
          if (!node || !cbs) return;
          var nn = '';
          try { nn = String(node.nodeName ? node.nodeName() : '').toLowerCase(); } catch (_e) {}
          if (nn === '#text') {
            if (cbs.ontext) { try { cbs.ontext(String(node.getWholeText ? node.getWholeText() : node.text())); } catch (_e) {} }
            return;
          }
          if (nn === '#comment') {
            if (cbs.oncomment) { try { cbs.oncomment(String(node.getData ? node.getData() : '')); } catch (_e) {} }
            return;
          }
          var isElem = (nn !== '#document' && nn !== '#root' && nn !== '');
          if (isElem) {
            var at = {};
            try {
              var attrs = node.attributes();
              if (attrs) {
                var it = attrs.iterator();
                while (it.hasNext()) { var a = it.next(); at[String(a.getKey())] = String(a.getValue()); }
              }
            } catch (_e) {}
            if (cbs.onopentag) { try { cbs.onopentag(nn, at); } catch (_e) {} }
            if (cbs.onattribute) {
              try { for (var ak in at) if (Object.prototype.hasOwnProperty.call(at, ak)) cbs.onattribute(ak, at[ak]); } catch (_e) {}
            }
          }
          try {
            var cnodes = node.childNodes ? node.childNodes() : null;
            if (cnodes) {
              for (var ci = 0; ci < cnodes.size(); ci++) __noxHtmlParser2Walk(cnodes.get(ci), cbs);
            }
          } catch (_e) {}
          if (isElem && cbs.onclosetag) { try { cbs.onclosetag(nn); } catch (_e) {} }
        }

        // Jsoup-backed Cheerio implementation
        function __noxCheerioLoad(html, opts) {
          var doc = __noxJava.jsoupParse(String(html || ''), '');
          function wrap(els, prev) {
            var arr = [];
            if (els) {
              if (typeof els.size === 'function') {
                for (var i = 0; i < els.size(); i++) arr.push(els.get(i));
              } else if (els.nodeName) {
                arr.push(els);
              } else if (Array.isArray(els)) {
                arr = els;
              }
            }
            var obj = {
              length: arr.length,
              _els: arr,
              _prev: prev || null,
              find: function(sel) {
                var out = [];
                var s = String(sel || '').trim();
                if (s.charAt(0) === '>') {
                  var childSel = s.slice(1).trim();
                  for (var i = 0; i < arr.length; i++) {
                    var chs = arr[i].children();
                    for (var j = 0; j < chs.size(); j++) {
                      var ch = chs.get(j);
                      if (!childSel || ch.is(childSel)) out.push(ch);
                    }
                  }
                  return wrap(out, obj);
                }
                for (var i = 0; i < arr.length; i++) {
                  var f = arr[i].select(s);
                  for (var j = 0; j < f.size(); j++) out.push(f.get(j));
                }
                return wrap(out, obj);
              },
              each: function(fn) {
                for (var i = 0; i < arr.length; i++) {
                  var wn = __noxWrapDomNode(arr[i]);
                  if (fn.call(wn, i, wn) === false) break;
                }
                return obj;
              },
              map: function(fn) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var wn = __noxWrapDomNode(arr[i]);
                  var r = fn.call(wn, i, wn);
                  if (r !== null && r !== undefined) out.push(r);
                }
                var mapped = wrap([], obj);
                mapped.get = function(){ return out; };
                mapped.toArray = function(){ return out; };
                return mapped;
              },
              filter: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  if (typeof sel === 'function') {
                    var wn = __noxWrapDomNode(arr[i]);
                    if (sel.call(wn, i, wn)) out.push(arr[i]);
                  } else if (arr[i].is(String(sel))) {
                    out.push(arr[i]);
                  }
                }
                return wrap(out, obj);
              },
              first: function() { return wrap(arr.length > 0 ? [arr[0]] : [], obj); },
              last: function() { return wrap(arr.length > 0 ? [arr[arr.length - 1]] : [], obj); },
              eq: function(idx) { var i = idx < 0 ? arr.length + idx : idx; return wrap(arr[i] ? [arr[i]] : [], obj); },
              get: function(idx) {
                if (idx === undefined) return arr.map(__noxWrapDomNode);
                return __noxWrapDomNode(arr[idx]);
              },
              toArray: function() { return arr.map(__noxWrapDomNode); },
              text: function() {
                var s = '';
                for (var i = 0; i < arr.length; i++) {
                  var el = arr[i];
                  var tn = el.tagName ? String(el.tagName()).toLowerCase() : '';
                  s += (tn === 'script' || tn === 'style') && el.data ? String(el.data()) : String(el.text());
                }
                return s;
              },
              html: function() { return arr.length > 0 ? String(arr[0].html()) : null; },
              attr: function(name, val) {
                if (arr.length === 0) return val !== undefined ? obj : undefined;
                if (val !== undefined) {
                  for (var i = 0; i < arr.length; i++) arr[i].attr(String(name), String(val));
                  return obj;
                }
                var el = arr[0];
                if (!el.hasAttr(String(name))) return undefined;
                return String(el.attr(String(name)));
              },
              removeAttr: function(name) {
                for (var i = 0; i < arr.length; i++) {
                  if (arr[i].removeAttr) arr[i].removeAttr(String(name));
                }
                return obj;
              },
              parents: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var ps = arr[i].parents ? arr[i].parents() : null;
                  if (ps) {
                    for (var j = 0; j < ps.size(); j++) {
                      var p = ps.get(j);
                      if (!sel || p.is(String(sel))) out.push(p);
                    }
                  }
                }
                return wrap(out, obj);
              },
              data: function(name) { return obj.attr('data-' + String(name)); },
              val: function() { return obj.attr('value') || ''; },
              prop: function(name) { return obj.attr(name); },
              hasClass: function(cls) { return arr.length > 0 ? !!arr[0].hasClass(String(cls)) : false; },
              is: function(sel) { return arr.length > 0 ? !!arr[0].is(String(sel)) : false; },
              remove: function() {
                for (var i = 0; i < arr.length; i++) {
                  try { if (arr[i] && arr[i].parentNode && arr[i].parentNode() !== null) arr[i].remove(); } catch (_e) {}
                }
                return obj;
              },
              empty: function() {
                for (var i = 0; i < arr.length; i++) {
                  try { if (arr[i]) arr[i].empty(); } catch (_e) {}
                }
                return obj;
              },
              replaceWith: function(content) {
                var html = (content && content._els) ? (content._els[0] ? String(content._els[0].outerHtml()) : '') : String(content || '');
                for (var i = 0; i < arr.length; i++) {
                  try {
                    if (arr[i] && arr[i].parentNode && arr[i].parentNode() !== null) {
                      arr[i].before(html);
                      arr[i].remove();
                    }
                  } catch (_e) {}
                }
                return obj;
              },
              after: function(content) {
                var html = (content && content._els) ? (content._els[0] ? String(content._els[0].outerHtml()) : '') : String(content || '');
                for (var i = 0; i < arr.length; i++) {
                  try { if (arr[i] && arr[i].parentNode && arr[i].parentNode() !== null) arr[i].after(html); } catch (_e) {}
                }
                return obj;
              },
              before: function(content) {
                var html = (content && content._els) ? (content._els[0] ? String(content._els[0].outerHtml()) : '') : String(content || '');
                for (var i = 0; i < arr.length; i++) {
                  try { if (arr[i] && arr[i].parentNode && arr[i].parentNode() !== null) arr[i].before(html); } catch (_e) {}
                }
                return obj;
              },
              append: function(content) {
                var html = (content && content._els) ? (content._els[0] ? String(content._els[0].outerHtml()) : '') : String(content || '');
                for (var i = 0; i < arr.length; i++) {
                  try { if (arr[i]) arr[i].append(html); } catch (_e) {}
                }
                return obj;
              },
              prepend: function(content) {
                var html = (content && content._els) ? (content._els[0] ? String(content._els[0].outerHtml()) : '') : String(content || '');
                for (var i = 0; i < arr.length; i++) {
                  try { if (arr[i]) arr[i].prepend(html); } catch (_e) {}
                }
                return obj;
              },
              closest: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var c = arr[i].closest(String(sel));
                  if (c) out.push(c);
                }
                return wrap(out, obj);
              },
              siblings: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var s = arr[i].siblingElements();
                  for (var j = 0; j < s.size(); j++) {
                    if (!sel || s.get(j).is(String(sel))) out.push(s.get(j));
                  }
                }
                return wrap(out, obj);
              },
              nextAll: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var cur = arr[i].nextElementSibling();
                  while (cur) { if (!sel || cur.is(String(sel))) out.push(cur); cur = cur.nextElementSibling(); }
                }
                return wrap(out, obj);
              },
              prevAll: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var cur = arr[i].previousElementSibling();
                  while (cur) { if (!sel || cur.is(String(sel))) out.push(cur); cur = cur.previousElementSibling(); }
                }
                return wrap(out, obj);
              },
              nextUntil: function(sel, filter) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var cur = arr[i].nextElementSibling();
                  while (cur && (!sel || !cur.is(String(sel)))) {
                    if (!filter || cur.is(String(filter))) out.push(cur);
                    cur = cur.nextElementSibling();
                  }
                }
                return wrap(out, obj);
              },
              prevUntil: function(sel, filter) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var cur = arr[i].previousElementSibling();
                  while (cur && (!sel || !cur.is(String(sel)))) {
                    if (!filter || cur.is(String(filter))) out.push(cur);
                    cur = cur.previousElementSibling();
                  }
                }
                return wrap(out, obj);
              },
              has: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  if (arr[i].select(String(sel)).size() > 0) out.push(arr[i]);
                }
                return wrap(out, obj);
              },
              not: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  if (!sel || !arr[i].is(String(sel))) out.push(arr[i]);
                }
                return wrap(out, obj);
              },
              index: function() {
                if (!arr.length) return -1;
                return arr[0].elementSiblingIndex();
              },
              children: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var ch = arr[i].children();
                  for (var j = 0; j < ch.size(); j++) {
                    if (!sel || ch.get(j).is(String(sel))) out.push(ch.get(j));
                  }
                }
                return wrap(out, obj);
              },
              parent: function() {
                var out = [];
                for (var i = 0; i < arr.length; i++) { var p = arr[i].parent(); if (p) out.push(p); }
                return wrap(out, obj);
              },
              next: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var n = arr[i].nextElementSibling();
                  if (n && (!sel || n.is(String(sel)))) out.push(n);
                }
                return wrap(out, obj);
              },
              prev: function(sel) {
                var out = [];
                for (var i = 0; i < arr.length; i++) {
                  var n = arr[i].previousElementSibling();
                  if (n && (!sel || n.is(String(sel)))) out.push(n);
                }
                return wrap(out, obj);
              },
              contents: function() { return obj.children(); },
              clone: function() { return obj; },
              end: function() { return obj._prev || wrap([]); },
              slice: function(a, b) { return wrap(arr.slice(a, b), obj); },
              addClass: function(){ return obj; },
              removeClass: function(){ return obj; }
            };
            for (var k = 0; k < arr.length; k++) {
              obj[k] = __noxWrapDomNode(arr[k]);
            }
            return obj;
          }
          var dollar = function(sel, ctx) {
            if (!sel) return wrap([]);
            if (typeof sel === 'string') {
              var s = sel.trim();
              if (s.charAt(0) === '<') return wrap(__noxJava.jsoupParse(s, '').body().children());
              if (ctx) {
                var c = (ctx._els ? ctx : wrap(ctx));
                return c.find(s);
              }
              return wrap(doc.select(s));
            }
            if (sel._els) return sel;
            if (sel._el) return wrap([sel._el]);
            return wrap(sel);
          };
          dollar.html = function(el) {
            if (!el) return String(doc.body().html());
            var w = el._els ? el : wrap(el);
            return w.length > 0 ? String(w._els[0].outerHtml()) : '';
          };
          dollar.text = function(el) {
            var w = el._els ? el : wrap(el);
            return w.text();
          };
          dollar.root = function() { return wrap([doc]); };
          return dollar;
        }

        function __makeDayjs(val, fmt) {
          var s = val ? String(val).trim() : '';
          var d = null;
          if (s) {
            var dmy = s.match(/^(\d{1,2})[\/\-](\d{1,2})[\/\-](\d{2,4})/);
            var ymd = s.match(/^(\d{4})[\/\-](\d{1,2})[\/\-](\d{1,2})/);
            if (fmt && /D.*M.*Y/i.test(String(fmt)) && dmy) {
              var yr = parseInt(dmy[3], 10); if (yr < 100) yr += 2000;
              var mo = parseInt(dmy[2], 10) - 1;
              var da = parseInt(dmy[1], 10);
              var cand = new Date(Date.UTC(yr, mo, da));
              if (cand.getUTCFullYear() === yr && cand.getUTCMonth() === mo && cand.getUTCDate() === da) d = cand;
            } else if (ymd) {
              var yr2 = parseInt(ymd[1], 10), mo2 = parseInt(ymd[2], 10) - 1, da2 = parseInt(ymd[3], 10);
              var c2 = new Date(Date.UTC(yr2, mo2, da2));
              if (c2.getUTCFullYear() === yr2 && c2.getUTCMonth() === mo2 && c2.getUTCDate() === da2) d = c2;
            } else if (dmy) {
              var yr3 = parseInt(dmy[3], 10); if (yr3 < 100) yr3 += 2000;
              var mo3 = parseInt(dmy[2], 10) - 1, da3 = parseInt(dmy[1], 10);
              var c3 = new Date(Date.UTC(yr3, mo3, da3));
              if (c3.getUTCFullYear() === yr3 && c3.getUTCMonth() === mo3 && c3.getUTCDate() === da3) d = c3;
            } else {
              var p = Date.parse(s);
              if (!isNaN(p)) d = new Date(p);
            }
          } else {
            d = new Date();
          }
          var api = {
            _d: d,
            date: function(){ return d ? d.getUTCDate() : NaN; },
            month: function(){ return d ? d.getUTCMonth() : NaN; },
            year: function(){ return d ? d.getUTCFullYear() : NaN; },
            day: function(){ return d ? d.getUTCDay() : NaN; },
            format: function(f){
              if (!d) return s;
              if (!f) return d.toISOString();
              var p2 = function(n){ return (n < 10 ? '0' : '') + n; };
              return String(f).replace(/YYYY/g, String(d.getUTCFullYear())).replace(/MM/g, p2(d.getUTCMonth()+1)).replace(/DD/g, p2(d.getUTCDate()));
            },
            toISOString: function(){ return d ? d.toISOString() : ''; },
            valueOf: function(){ return d ? d.getTime() : NaN; },
            unix: function(){ return d ? Math.floor(d.getTime() / 1000) : NaN; },
            subtract: function(n, u){
              if (!d) return api;
              var ms = d.getTime(); var k = Number(n || 0);
              var unit = String(u || 'day').toLowerCase();
              if (unit.indexOf('min') === 0) ms -= k * 60000;
              else if (unit.indexOf('hour') === 0) ms -= k * 3600000;
              else if (unit.indexOf('week') === 0) ms -= k * 604800000;
              else if (unit.indexOf('month') === 0) ms -= k * 30 * 86400000;
              else if (unit.indexOf('year') === 0) ms -= k * 365 * 86400000;
              else ms -= k * 86400000;
              return __makeDayjs(new Date(ms).toISOString());
            },
            add: function(n, u){ return api.subtract(-Number(n || 0), u); },
            isValid: function(){ return d !== null && !isNaN(d.getTime()); }
          };
          return api;
        }
        __makeDayjs.extend = function(){};
        __makeDayjs.locale = function(){};

        function require(name) {
          if (name === 'cheerio') return { load: __noxCheerioLoad, default: { load: __noxCheerioLoad } };
          if (name === '@libs/fetch') return {
            fetchApi: __noxFetch,
            fetchText: function(u, init) { return __noxFetch(u, init).then(function(r){ return r.text(); }); },
            fetchFile: function(){ return __NoxPromise.resolve(''); },
            fetchProto: function(){ return __NoxPromise.resolve({}); }
          };
          if (name === '@libs/novelStatus') return {
            NovelStatus: {
              Unknown: 'Unknown', Ongoing: 'Ongoing', Completed: 'Completed',
              Licensed: 'Licensed', PublishingFinished: 'Publishing Finished',
              Cancelled: 'Cancelled', OnHiatus: 'On Hiatus'
            }
          };
          if (name === '@libs/filterInputs') return {
            FilterTypes: {
              Picker: 'Picker', TextInput: 'Text', CheckboxGroup: 'Checkbox',
              ExcludableCheckboxGroup: 'XCheckbox', Switch: 'Switch'
            }
          };
          if (name === '@libs/isAbsoluteUrl') return { isUrlAbsolute: function(u){ return /^https?:\/\//i.test(String(u || '')); } };
          if (name === '@libs/storage') return { storage: __noxStorage, localStorage: localStorage, sessionStorage: sessionStorage };
          if (name === '@libs/defaultCover') return { defaultCover: '' };
          if (name === '@libs/aes') return {
            encrypt: function(plain, key, iv, mode) { return String(__noxJava.aesEncrypt(String(plain || ''), String(key || ''), iv || '', mode || 'CBC')); },
            decrypt: function(cipherB64, key, iv, mode) { return String(__noxJava.aesDecrypt(String(cipherB64 || ''), String(key || ''), iv || '', mode || 'CBC')); },
            AES: {
              encrypt: function(plain, key, iv) { return String(__noxJava.aesEncrypt(String(plain || ''), String(key || ''), iv || '', 'CBC')); },
              decrypt: function(cipherB64, key, iv) { return String(__noxJava.aesDecrypt(String(cipherB64 || ''), String(key || ''), iv || '', 'CBC')); }
            }
          };
          if (name === 'dayjs' || String(name).indexOf('dayjs/') === 0) return __makeDayjs;
          if (name === 'urlencode') return { encode: __noxJava.encodeUriSafe, decode: __noxJava.decodeUriSafe };
          if (name === 'qs') return {
            parse: function(s) {
              var out = {};
              var raw = String(s || '').replace(/^\?/, '');
              if (!raw) return out;
              var parts = raw.split('&');
              for (var i = 0; i < parts.length; i++) {
                var kv = parts[i].split('=');
                if (!kv[0]) continue;
                var k = decodeURIComponent(kv[0].replace(/\+/g, ' '));
                var v = kv.length > 1 ? decodeURIComponent(kv.slice(1).join('=').replace(/\+/g, ' ')) : '';
                out[k] = v;
              }
              return out;
            },
            stringify: function(obj) {
              if (!obj || typeof obj !== 'object') return '';
              var parts = [];
              var keys = Object.keys(obj);
              for (var i = 0; i < keys.length; i++) {
                var k = keys[i], v = obj[k];
                if (v === undefined || v === null) continue;
                parts.push(encodeURIComponent(k) + '=' + encodeURIComponent(String(v)));
              }
              return parts.join('&');
            }
          };
          if (name === 'htmlparser2') {
            return {
              Parser: function(cbs) {
                this._cbs = cbs || {};
                this._buf = '';
                this.write = function(s) { this._buf += String(s || ''); };
                this.end = function(s) {
                  if (s !== undefined) this._buf += String(s || '');
                  var doc = __noxJava.jsoupParse(this._buf, '');
                  var body = doc.body();
                  __noxHtmlParser2Walk(body, this._cbs);
                  if (this._cbs.onend) { try { this._cbs.onend(); } catch (_e) {} }
                };
              }
            };
          }
          return {};
        }

        function __noxPlugin() {
          return (module && module.exports && (module.exports.default || module.exports)) || exports.default || exports;
        }
        function __noxCallResult(promiseOrVal) {
          var done = null; var err = null;
          __NoxPromise.resolve(promiseOrVal).then(function(v){ done = v; }, function(e){ err = e; });
          if (err !== null) {
            return JSON.stringify({ __noxErr: String(err && err.message ? err.message : err) });
          }
          return JSON.stringify({ __noxOk: true, value: done });
        }
        function __noxGetMeta() {
          var p = __noxPlugin();
          return JSON.stringify({
            id: (p && p.id) || '',
            name: (p && p.name) || '',
            site: (p && p.site) || '',
            lang: (p && p.lang) || '',
            version: (p && p.version) || ''
          });
        }
    """.trimIndent()

    private fun normalizeAbsUrl(site: String, raw: String): String {
        val r = raw.trim()
        if (r.isEmpty()) return ""
        if (r.startsWith("http://") || r.startsWith("https://")) return r
        if (r.startsWith("//")) return "https:$r"
        return resolveUrl(site, r)
    }

    private fun htmlToReadableText(html: String): String {
        if (html.isBlank()) return ""
        val doc = Jsoup.parseBodyFragment(html)
        doc.select("script, style, ins, .adsbygoogle, .code-block, .sharedaddy, nav, button").remove()
        val lines = mutableListOf<String>()
        val blocks = doc.select("h1, h2, h3, h4, p, li, blockquote")
        if (blocks.isNotEmpty()) {
            for (el in blocks) {
                val t = el.text().trim()
                if (t.isNotBlank()) lines.add(t)
            }
        }
        return if (lines.isNotEmpty()) lines.joinToString("\n\n") else doc.text().trim()
    }

    // === Public RPC endpoints ===

    fun popular(params: JsonObject): JsonObject {
        val page = params["page"]?.jsonPrimitive?.intOrNull ?: 1
        val siteHint = params["site"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val (script, scriptUrl) = runCatching { loadPluginScript(params) }.getOrElse { "" to "" }
        val meta = if (script.isNotBlank()) runCatching { evalPluginCall(script, scriptUrl, "__noxGetMeta();") }.getOrNull() else null
        val site = (meta?.get("site")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: siteHint).trimEnd('/')

        // 1. Primary: Execute real LNReader plugin JS popularNovels(page, { showLatestNovels: false, filters })
        var rhinoError: String? = null
        if (script.isNotBlank()) {
            try {
                val res = evalPluginCall(
                    script,
                    scriptUrl,
                    "__noxCallResult(__noxPlugin().popularNovels($page, { showLatestNovels: false, filters: (__noxPlugin().filters || {}) }));"
                )
                val err = res["__noxErr"]?.jsonPrimitive?.contentOrNull
                if (err != null) {
                    rhinoError = err
                } else {
                    val arr = res["value"] as? JsonArray
                    if (arr != null && arr.isNotEmpty()) {
                        val novels = arr.mapNotNull { el ->
                            val o = el as? JsonObject ?: return@mapNotNull null
                            val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            val path = o["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            val cover = o["cover"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            if (name.isBlank() || path.isBlank()) return@mapNotNull null
                            buildJsonObject {
                                put("url", normalizeAbsUrl(site, path))
                                put("path", path)
                                put("title", name)
                                put("thumbnailUrl", normalizeAbsUrl(site, cover))
                                put("author", "")
                                put("description", "")
                                put("genre", "")
                                put("status", 0)
                            }
                        }
                        if (novels.isNotEmpty()) {
                            return buildJsonObject {
                                put("id", meta?.get("id")?.jsonPrimitive?.contentOrNull.orEmpty())
                                put("name", meta?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty())
                                put("site", site)
                                put("hasNextPage", novels.size >= 5)
                                put("runtime", "rhino-lnreader-js")
                                put("novels", buildJsonArray { for (n in novels) add(n) })
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                rhinoError = "${e.javaClass.simpleName}: ${e.message}"
            }
        }

        // 2. Fallback: Jsoup generic catalog probe (honestly tagged!)
        // Never mask a real Cloudflare/HTTP 403/503 error from the Rhino plugin behind a generic 404!
        if (!rhinoError.isNullOrBlank() && (rhinoError.contains("403") || rhinoError.contains("503") || rhinoError.contains("Cloudflare", ignoreCase = true))) {
            throw IllegalStateException(rhinoError.take(300))
        }
        if (site.isBlank()) throw IllegalStateException(rhinoError ?: "Site da extensão de novel não encontrado")
        val fallbackNovels = try {
            probeSiteNovelsFallback(site, page)
        } catch (fe: Throwable) {
            val re = if (!rhinoError.isNullOrBlank()) " | rhinoError=${rhinoError.take(240)}" else ""
            throw IllegalStateException("${fe.message}$re")
        }
        return buildJsonObject {
            put("id", meta?.get("id")?.jsonPrimitive?.contentOrNull.orEmpty())
            put("name", meta?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty())
            put("site", site)
            put("hasNextPage", fallbackNovels.size >= 5)
            put("runtime", "jsoup-fallback")
            if (rhinoError != null) put("rhinoError", rhinoError.take(240))
            put("novels", buildJsonArray { for (n in fallbackNovels) add(n) })
        }
    }

    fun search(params: JsonObject): JsonObject {
        val query = params["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (query.isEmpty()) return popular(params)
        val page = params["page"]?.jsonPrimitive?.intOrNull ?: 1
        val siteHint = params["site"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val (script, scriptUrl) = runCatching { loadPluginScript(params) }.getOrElse { "" to "" }
        val meta = if (script.isNotBlank()) runCatching { evalPluginCall(script, scriptUrl, "__noxGetMeta();") }.getOrNull() else null
        val site = (meta?.get("site")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: siteHint).trimEnd('/')

        var rhinoError: String? = null
        if (script.isNotBlank()) {
            try {
                val escaped = Json.encodeToString(JsonPrimitive(query))
                val res = evalPluginCall(
                    script,
                    scriptUrl,
                    "__noxCallResult(__noxPlugin().searchNovels($escaped, $page));"
                )
                val err = res["__noxErr"]?.jsonPrimitive?.contentOrNull
                if (err != null) {
                    rhinoError = err
                } else {
                    val arr = res["value"] as? JsonArray
                    if (arr != null) {
                        val novels = arr.mapNotNull { el ->
                            val o = el as? JsonObject ?: return@mapNotNull null
                            val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            val path = o["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            val cover = o["cover"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            if (name.isBlank() || path.isBlank()) return@mapNotNull null
                            buildJsonObject {
                                put("url", normalizeAbsUrl(site, path))
                                put("path", path)
                                put("title", name)
                                put("thumbnailUrl", normalizeAbsUrl(site, cover))
                                put("author", "")
                                put("description", "")
                                put("genre", "")
                                put("status", 0)
                            }
                        }
                        return buildJsonObject {
                            put("site", site)
                            put("hasNextPage", novels.size >= 5)
                            put("runtime", "rhino-lnreader-js")
                            put("novels", buildJsonArray { for (n in novels) add(n) })
                        }
                    }
                }
            } catch (e: Throwable) {
                rhinoError = "${e.javaClass.simpleName}: ${e.message}"
            }
        }

        if (site.isBlank()) throw IllegalStateException(rhinoError ?: "Site não encontrado")
        val qEnc = java.net.URLEncoder.encode(query, "UTF-8")
        val (code, html, finalUrl) = fetchUrl("$site/?s=$qEnc")
        if (code !in 200..299) throw IllegalStateException(rhinoError ?: "HTTP $code pesquisando novel")
        val found = parseNovelsFromDoc(Jsoup.parse(html, finalUrl), finalUrl)
        return buildJsonObject {
            put("site", site)
            put("hasNextPage", false)
            put("runtime", "jsoup-fallback")
            if (rhinoError != null) put("rhinoError", rhinoError.take(240))
            put("novels", buildJsonArray { for (n in found) add(n) })
        }
    }

    fun details(params: JsonObject): JsonObject {
        val rawUrl = params["url"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: throw IllegalArgumentException("Missing url")
        val rawPath = params["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val (script, scriptUrl) = runCatching { loadPluginScript(params) }.getOrElse { "" to "" }
        val meta = if (script.isNotBlank()) runCatching { evalPluginCall(script, scriptUrl, "__noxGetMeta();") }.getOrNull() else null
        val site = (meta?.get("site")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: runCatching { val u = URI(rawUrl); "${u.scheme}://${u.host}" }.getOrDefault("")).trimEnd('/')

        val pluginPath = when {
            rawPath.isNotBlank() -> rawPath
            site.isNotBlank() && rawUrl.startsWith(site) -> rawUrl.removePrefix(site).ifBlank { "/" }
            else -> rawUrl
        }

        var rhinoError: String? = null
        if (script.isNotBlank()) {
            try {
                val escaped = Json.encodeToString(JsonPrimitive(pluginPath))
                val res = evalPluginCall(
                    script,
                    scriptUrl,
                    "__noxCallResult(__noxPlugin().parseNovel($escaped));"
                )
                val err = res["__noxErr"]?.jsonPrimitive?.contentOrNull
                if (err != null) {
                    rhinoError = err
                } else {
                    val o = res["value"] as? JsonObject
                    if (o != null) {
                        val title = o["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val cover = o["cover"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val summary = o["summary"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val author = o["author"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val genres = o["genres"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val chaptersArr = o["chapters"] as? JsonArray ?: buildJsonArray {}
                        val chapters = chaptersArr.mapIndexedNotNull { idx, cel ->
                            val c = cel as? JsonObject ?: return@mapIndexedNotNull null
                            val cname = c["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            val cpath = c["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                            if (cname.isBlank() || cpath.isBlank()) return@mapIndexedNotNull null
                            buildJsonObject {
                                put("url", normalizeAbsUrl(site, cpath))
                                put("path", cpath)
                                put("name", cname)
                                put("chapterNumber", (c["chapterNumber"]?.jsonPrimitive?.doubleOrNull ?: (idx + 1).toDouble()))
                                put("dateUpload", 0L)
                                put("scanlator", "")
                            }
                        }
                        if (title.isNotBlank() || chapters.isNotEmpty()) {
                            return buildJsonObject {
                                put("url", normalizeAbsUrl(site, pluginPath))
                                put("path", pluginPath)
                                put("title", title)
                                put("thumbnailUrl", normalizeAbsUrl(site, cover))
                                put("author", author)
                                put("genre", genres)
                                put("description", summary)
                                put("runtime", "rhino-lnreader-js")
                                put("chapters", buildJsonArray { for (c in chapters) add(c) })
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                rhinoError = "${e.javaClass.simpleName}: ${e.message}"
            }
        }

        val (code, html, finalUrl) = fetchUrl(normalizeAbsUrl(site, rawUrl))
        if (code !in 200..299) throw IllegalStateException(rhinoError ?: "HTTP $code carregando detalhes da novel")
        val doc = Jsoup.parse(html, finalUrl)
        val title = doc.selectFirst("h1.entry-title, h1.post-title, h1, meta[property=og:title]")?.let {
            if (it.tagName() == "meta") it.attr("content") else it.text()
        }?.trim().orEmpty()
        val thumb = doc.selectFirst(".thumb img, .summary_image img, meta[property=og:image]")?.let {
            if (it.tagName() == "meta") it.attr("content") else it.attr("data-src").ifBlank { it.attr("src") }
        }?.trim().orEmpty().let { if (it.isNotBlank()) resolveUrl(finalUrl, it) else "" }
        val desc = doc.selectFirst(".entry-content[itemprop=description], .summary__content, .description, meta[property=og:description], meta[name=description]")?.let {
            if (it.tagName() == "meta") it.attr("content") else it.text()
        }?.trim().orEmpty()
        val chapters = parseChaptersFromDoc(doc, finalUrl)
        return buildJsonObject {
            put("url", finalUrl)
            put("path", pluginPath)
            put("title", title)
            put("thumbnailUrl", thumb)
            put("description", desc)
            put("runtime", "jsoup-fallback")
            if (rhinoError != null) put("rhinoError", rhinoError.take(240))
            put("chapters", buildJsonArray { for (c in chapters) add(c) })
        }
    }

    fun chapterContent(params: JsonObject): JsonObject {
        val rawUrl = params["url"]?.jsonPrimitive?.contentOrNull?.trim()
            ?: throw IllegalArgumentException("Missing url")
        val rawPath = params["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val (script, scriptUrl) = runCatching { loadPluginScript(params) }.getOrElse { "" to "" }
        val meta = if (script.isNotBlank()) runCatching { evalPluginCall(script, scriptUrl, "__noxGetMeta();") }.getOrNull() else null
        val site = (meta?.get("site")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: runCatching { val u = URI(rawUrl); "${u.scheme}://${u.host}" }.getOrDefault("")).trimEnd('/')

        val pluginPath = when {
            rawPath.isNotBlank() -> rawPath
            site.isNotBlank() && rawUrl.startsWith(site) -> rawUrl.removePrefix(site).ifBlank { "/" }
            else -> rawUrl
        }

        var rhinoError: String? = null
        if (script.isNotBlank()) {
            try {
                val escaped = Json.encodeToString(JsonPrimitive(pluginPath))
                val res = evalPluginCall(
                    script,
                    scriptUrl,
                    "__noxCallResult(__noxPlugin().parseChapter($escaped));"
                )
                val err = res["__noxErr"]?.jsonPrimitive?.contentOrNull
                if (err != null) {
                    rhinoError = err
                } else {
                    val html = res["value"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val text = htmlToReadableText(html)
                    if (text.length >= 20) {
                        return buildJsonObject {
                            put("url", normalizeAbsUrl(site, pluginPath))
                            put("title", "")
                            put("text", text)
                            put("html", html)
                            put("charCount", text.length)
                            put("runtime", "rhino-lnreader-js")
                        }
                    }
                }
            } catch (e: Throwable) {
                rhinoError = "${e.javaClass.simpleName}: ${e.message}"
            }
        }

        val (code, html, finalUrl) = fetchUrl(normalizeAbsUrl(site, rawUrl))
        if (code !in 200..299) throw IllegalStateException(rhinoError ?: "HTTP $code carregando capítulo da novel")
        val doc = Jsoup.parse(html, finalUrl)
        val title = doc.selectFirst("h1.entry-title, h1.chapter-title, h1")?.text()?.trim().orEmpty()
        val contentEl = doc.selectFirst(".epcontent, #chapter-content, .chapter__content, .entry-content, .reading-content, article")
        contentEl?.select("script, style, ins, .adsbygoogle, .code-block, .sharedaddy, .navigation, .nav-links")?.remove()
        val rawHtml = contentEl?.html().orEmpty()
        val text = htmlToReadableText(rawHtml)
        return buildJsonObject {
            put("url", finalUrl)
            put("title", title)
            put("text", text)
            put("html", rawHtml)
            put("charCount", text.length)
            put("runtime", "jsoup-fallback")
            if (rhinoError != null) put("rhinoError", rhinoError.take(240))
        }
    }

    private fun probeSiteNovelsFallback(site: String, page: Int): List<JsonObject> {
        val candidates = listOf(
            "$site/series/?page=$page&order=popular",
            "$site/manga/?page=$page",
            "$site/novels/?page=$page",
            "$site/page/$page/",
            site,
        )
        var lastErr = ""
        for (url in candidates) {
            try {
                val (code, html, finalUrl) = fetchUrl(url)
                if (code !in 200..299) { lastErr = "HTTP $code em $url"; continue }
                val novels = parseNovelsFromDoc(Jsoup.parse(html, finalUrl), finalUrl)
                if (novels.isNotEmpty()) return novels
            } catch (e: Throwable) {
                lastErr = e.message ?: e.javaClass.simpleName
            }
        }
        throw IllegalStateException("Nenhuma novel encontrada em $site ($lastErr)")
    }

    private fun parseNovelsFromDoc(doc: Document, baseUrl: String): List<JsonObject> {
        val selectors = listOf(
            "article.bs a[href]",
            ".listupd .bs a[href]",
            ".page-item-detail .item-thumb a[href]",
            ".page-listing-item .item-thumb a[href]",
            ".novel-item a[href]",
            ".card-novel a[href]",
            ".bsx a[href]",
            "article.post a[href]",
            ".c-tabs-item__content .tab-thumb a[href]",
        )
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<JsonObject>()
        for (sel in selectors) {
            val els = doc.select(sel)
            if (els.isEmpty()) continue
            for (el in els) {
                val href = el.attr("abs:href").ifBlank { resolveUrl(baseUrl, el.attr("href")) }
                if (href.isBlank() || !href.startsWith("http") || href == baseUrl || href == "$baseUrl/") continue
                if (href in seen) continue
                val img = el.selectFirst("img") ?: el.parent()?.selectFirst("img")
                val rawTitle = el.attr("title").ifBlank {
                    el.selectFirst(".tt, .ntitle, .title, h2, h3, h4")?.text()
                        ?: img?.attr("alt")
                        ?: el.text()
                }.trim()
                if (rawTitle.length < 2 || rawTitle.length > 160) continue
                val lowerH = href.lowercase()
                if (lowerH.contains("/category/") || lowerH.contains("/tag/") || lowerH.contains("/page/") || lowerH.contains("/genero/") || lowerH.contains("/author/")) continue
                val thumb = img?.let {
                    it.attr("data-src").ifBlank { it.attr("data-lazy-src") }.ifBlank { it.attr("src") }
                }.orEmpty().let { if (it.isNotBlank()) resolveUrl(baseUrl, it) else "" }
                seen.add(href)
                out.add(buildJsonObject {
                    put("url", href)
                    put("title", rawTitle)
                    put("thumbnailUrl", thumb)
                    put("author", "")
                    put("description", "")
                    put("genre", "")
                    put("status", 0)
                })
                if (out.size >= 40) return out
            }
            if (out.size >= 3) return out
        }
        return out
    }

    private fun parseChaptersFromDoc(doc: Document, baseUrl: String): List<JsonObject> {
        val selectors = listOf(".eplister li a[href]", ".wp-manga-chapter a[href]", ".chapter-list a[href]", "ul.chapters li a[href]")
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<JsonObject>()
        for (sel in selectors) {
            val els = doc.select(sel)
            if (els.isEmpty()) continue
            for ((idx, el) in els.withIndex()) {
                val href = el.attr("abs:href").ifBlank { resolveUrl(baseUrl, el.attr("href")) }
                if (href.isBlank() || href in seen) continue
                val title = el.selectFirst(".chapternum, .epl-title")?.text()?.trim().orEmpty().ifBlank { el.text().trim() }
                if (title.isBlank()) continue
                seen.add(href)
                out.add(buildJsonObject {
                    put("url", href)
                    put("name", title)
                    put("chapterNumber", (els.size - idx).toDouble())
                    put("dateUpload", 0L)
                    put("scanlator", "")
                })
            }
            if (out.isNotEmpty()) return out
        }
        return out
    }
}
