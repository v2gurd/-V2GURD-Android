package com.v2gurd.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder

/** The only place that produces Xray JSON. It emits no routing or geodata rules. */
object XrayConfigBuilder {
    val testPass: String = java.util.UUID.randomUUID().toString()

    fun build(link: String, iranDirect: Boolean = false): String {
        val raw = link.trim().substringBefore('#')
        val outbound = when {
            raw.startsWith("vless://") -> vless(raw)
            raw.startsWith("vmess://") -> vmess(raw)
            raw.startsWith("trojan://") -> trojan(raw)
            raw.startsWith("ss://") -> shadowsocks(raw)
            else -> throw IllegalArgumentException("این نوع کانفیگ پشتیبانی نمی‌شود")
        }
        val tun = JSONObject().put("tag", "tun").put("protocol", "tun")
            .put("settings", JSONObject().put("name", "xray0").put("MTU", 1500).put("userLevel", 8))
            .put("sniffing", JSONObject().put("enabled", true)
                .put("destOverride", JSONArray().put("http").put("tls").put("quic")))
        // The first outbound is the default one, so no routing section is needed.
        return JSONObject()
            .put("log", JSONObject().put("loglevel", "warning"))
            .put("dns", JSONObject().put("servers", JSONArray().put("1.1.1.1").put("8.8.8.8")))
            .put("inbounds", JSONArray().put(tun))
            .put("outbounds", JSONArray().put(outbound))
            .also { root ->
                // Password-protected local proxy, used only by the in-app speed test.
                root.getJSONArray("inbounds").put(JSONObject().put("tag", "speed").put("listen", "127.0.0.1").put("port", 10871).put("protocol", "http")
                    .put("settings", JSONObject().put("accounts", JSONArray().put(JSONObject().put("user", "v2").put("pass", testPass)))))
                if (iranDirect) {
                    root.getJSONArray("outbounds").put(JSONObject().put("protocol", "freedom").put("tag", "direct"))
                    root.put("routing", JSONObject().put("rules", JSONArray().put(JSONObject().put("type", "field")
                        .put("domain", JSONArray().put("domain:ir")).put("outboundTag", "direct"))))
                }
            }
            .toString()
    }

    private fun outbound(protocol: String, settings: JSONObject) =
        JSONObject().put("tag", "proxy").put("protocol", protocol).put("settings", settings)

    private fun server(address: String, port: Int): JSONObject {
        val clean = address.removePrefix("[").removeSuffix("]")
        require(clean.isNotBlank() && port in 1..65535) { "آدرس یا پورت سرور نامعتبر است" }
        return JSONObject().put("address", clean).put("port", port)
    }

    private fun vless(link: String): JSONObject {
        val u = URI(link)
        val q = query(u.rawQuery)
        val host = u.host ?: error("آدرس سرور VLESS نامعتبر است")
        val settings = server(host, u.port)
            .put("id", u.userInfo ?: error("شناسه VLESS وجود ندارد"))
            .put("encryption", q.value("encryption") ?: "none")
        q.value("flow")?.let { settings.put("flow", it) }
        return outbound("vless", settings)
            .put("streamSettings", stream(q, host, "none"))
    }

    private fun vmess(link: String): JSONObject {
        val data = JSONObject(decode(link.removePrefix("vmess://")))
        val host = data.optString("add")
        val settings = server(host, data.optInt("port", 443)).put("id", data.getString("id"))
            .put("security", data.optString("scy").ifBlank { "auto" })
        val network = data.optString("net").ifBlank { "tcp" }
        val q = mutableMapOf("type" to network, "security" to data.optString("tls"))
        for (key in listOf("host", "path", "sni", "alpn", "fp")) q[key] = data.optString(key)
        if (network == "tcp") q["headerType"] = data.optString("type")
        else q["mode"] = data.optString("type")
        if (network == "grpc") q["serviceName"] = data.optString("path")
        return outbound("vmess", settings)
            .put("streamSettings", stream(q, host, "none"))
    }

    private fun trojan(link: String): JSONObject {
        val u = URI(link)
        val q = query(u.rawQuery)
        val host = u.host ?: error("آدرس سرور Trojan نامعتبر است")
        val node = server(host, u.port).put("password", u.userInfo ?: error("رمز Trojan وجود ندارد"))
        // Trojan uses TLS unless the link explicitly says otherwise.
        return outbound("trojan", node)
            .put("streamSettings", stream(q, host, "tls"))
    }

    private fun shadowsocks(link: String): JSONObject {
        val body = link.removePrefix("ss://")
        require(!body.contains("plugin=")) { "افزونه‌های Shadowsocks پشتیبانی نمی‌شوند" }
        val main = body.substringBefore('?').removeSuffix("/")
        val full = if (main.contains('@')) main else decode(main)
        val at = full.lastIndexOf('@')
        require(at > 0) { "لینک Shadowsocks نامعتبر است" }
        var auth = full.substring(0, at)
        auth = if (auth.contains(':')) unescape(auth) else decode(unescape(auth))
        val endpoint = full.substring(at + 1)
        val node = server(endpoint.substringBeforeLast(':'),
            endpoint.substringAfterLast(':').toIntOrNull() ?: 0)
            .put("method", auth.substringBefore(':'))
            .put("password", auth.substringAfter(':'))
        return outbound("shadowsocks", node)
    }

    private fun stream(q: Map<String, String>, address: String, defaultSecurity: String): JSONObject {
        val network = when (val n = q.value("type") ?: q.value("network") ?: "tcp") {
            "tcp", "raw" -> "tcp"
            "ws", "httpupgrade", "xhttp" -> n
            "splithttp" -> "xhttp"
            "grpc", "gun" -> "grpc"
            else -> throw IllegalArgumentException("نوع انتقال $n پشتیبانی نمی‌شود")
        }
        val security = q.value("security")
            ?: if (q.value("sni") != null) "tls" else defaultSecurity
        val host = q.value("host")
        val path = q.value("path") ?: "/"
        val sni = q.value("sni") ?: host?.substringBefore(',') ?: address.removePrefix("[").removeSuffix("]")
        val s = JSONObject().put("network", network).put("security", security)

        if (security == "tls") {
            val tls = JSONObject().put("serverName", sni)
            q.value("alpn")?.let { tls.put("alpn", JSONArray(it.split(","))) }
            q.value("fp")?.let { tls.put("fingerprint", it) }
            s.put("tlsSettings", tls)
        } else if (security == "reality") {
            val reality = JSONObject().put("serverName", sni)
                .put("fingerprint", q.value("fp") ?: "chrome")
                .put("publicKey", q.value("pbk") ?: error("کلید عمومی Reality (pbk) وجود ندارد"))
                .put("shortId", q.value("sid") ?: "")
                .put("spiderX", q.value("spx") ?: "")
            q.value("pqv")?.let { reality.put("mldsa65Verify", it) }
            s.put("realitySettings", reality)
        }

        when (network) {
            "tcp" -> if (q["headerType"] == "http") {
                val request = JSONObject().put("path", JSONArray(path.split(",")))
                host?.let { request.put("headers", JSONObject().put("Host", JSONArray(it.split(",")))) }
                s.put("tcpSettings", JSONObject().put("header",
                    JSONObject().put("type", "http").put("request", request)))
            }
            "ws" -> s.put("wsSettings", JSONObject().put("path", path).put("host", host ?: sni))
            "httpupgrade" -> s.put("httpupgradeSettings",
                JSONObject().put("path", path).put("host", host ?: sni))
            "xhttp" -> s.put("xhttpSettings", JSONObject().put("path", path).put("host", host ?: sni)
                .put("mode", q.value("mode") ?: "auto"))
            "grpc" -> {
                val grpc = JSONObject().put("serviceName", q.value("serviceName") ?: "")
                    .put("multiMode", q["mode"] == "multi")
                q.value("authority")?.let { grpc.put("authority", it) }
                s.put("grpcSettings", grpc)
            }
        }
        return s
    }

    private fun Map<String, String>.value(key: String) = this[key]?.takeIf { it.isNotBlank() }

    private fun query(raw: String?): Map<String, String> =
        raw.orEmpty().split("&").filter { it.isNotEmpty() }.associate {
            unescape(it.substringBefore('=')) to unescape(it.substringAfter('=', ""))
        }

    // URLDecoder would turn a literal '+' into a space.
    private fun unescape(s: String): String = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")

    private fun decode(s: String): String {
        val normal = s.trim().replace('-', '+').replace('_', '/').trimEnd('=', '/')
        val padded = normal + "=".repeat((4 - normal.length % 4) % 4)
        return String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
    }
}
