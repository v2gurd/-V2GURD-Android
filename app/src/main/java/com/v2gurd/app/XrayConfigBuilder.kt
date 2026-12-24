package com.v2gurd.app

import android.util.Base64
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object XrayConfigBuilder {
    fun build(link: String): String {
        val raw = link.trim()
        val outbound = when {
            raw.startsWith("vless://") -> vless(raw)
            raw.startsWith("vmess://") -> vmess(raw)
            raw.startsWith("trojan://") -> trojan(raw)
            raw.startsWith("ss://") -> shadowsocks(raw)
            else -> throw IllegalArgumentException("این نوع کانفیگ فعلاً پشتیبانی نمی‌شود")
        }
        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", "warning"))
        root.put("dns", JSONObject().put("servers", org.json.JSONArray().put("1.1.1.1").put("8.8.8.8")))
        // The TUN inbound is required; CoreController.startLoop attaches the fd to it.
        val inbounds = org.json.JSONArray()
            .put(JSONObject().put("tag", "socks").put("port", 10808)
                .put("protocol", "socks").put("listen", "127.0.0.1")
                .put("settings", JSONObject().put("auth", "noauth").put("udp", true).put("userLevel", 8)))
            .put(JSONObject().put("tag", "tun").put("protocol", "tun")
                .put("settings", JSONObject().put("name", "xray0").put("MTU", 1500).put("userLevel", 8))
                .put("sniffing", JSONObject().put("enabled", true)
                    .put("destOverride", org.json.JSONArray().put("http").put("tls").put("quic"))))
        root.put("inbounds", inbounds)
        root.put("outbounds", org.json.JSONArray().put(outbound)
            .put(JSONObject().put("tag", "direct").put("protocol", "freedom"))
            .put(JSONObject().put("tag", "block").put("protocol", "blackhole")))
        root.put("routing", JSONObject().put("domainStrategy", "AsIs")
            .put("rules", org.json.JSONArray().put(JSONObject()
                .put("type", "field").put("ip", org.json.JSONArray().put("geoip:private"))
                .put("outboundTag", "direct"))))
        return root.toString()
    }

    private fun vless(link: String): JSONObject {
        val u = URI(link)
        val q = query(u.rawQuery)
        val id = u.userInfo ?: error("شناسه VLESS وجود ندارد")
        val user = JSONObject().put("id", id).put("encryption", q["encryption"] ?: "none")
        q["flow"]?.takeIf { it.isNotBlank() }?.let { user.put("flow", it) }
        val settings = JSONObject().put("vnext", org.json.JSONArray().put(
            JSONObject().put("address", u.host).put("port", u.port)
                .put("users", org.json.JSONArray().put(user))))
        val out = JSONObject().put("tag", "proxy").put("protocol", "vless").put("settings", settings)
        out.put("streamSettings", stream(q, u.host))
        return out
    }

    private fun vmess(link: String): JSONObject {
        val encoded = link.removePrefix("vmess://").substringBefore('#')
        val data = JSONObject(String(Base64.decode(pad(encoded), Base64.URL_SAFE or Base64.NO_WRAP), StandardCharsets.UTF_8))
        val host = data.optString("add")
        val user = JSONObject().put("id", data.getString("id"))
            .put("alterId", data.optInt("aid", 0)).put("security", data.optString("scy", "auto"))
        val settings = JSONObject().put("vnext", org.json.JSONArray().put(
            JSONObject().put("address", host).put("port", data.optInt("port", 443))
                .put("users", org.json.JSONArray().put(user))))
        val q = mutableMapOf<String,String>()
        q["type"] = data.optString("net", "tcp")
        q["host"] = data.optString("host", host)
        q["path"] = data.optString("path", "/")
        q["security"] = data.optString("tls", "")
        q["sni"] = data.optString("sni", "")
        return JSONObject().put("tag", "proxy").put("protocol", "vmess")
            .put("settings", settings).put("streamSettings", stream(q, host))
    }

    private fun trojan(link: String): JSONObject {
        val u = URI(link)
        val q = query(u.rawQuery)
        val server = JSONObject().put("address", u.host).put("port", u.port)
            .put("password", u.userInfo ?: error("رمز Trojan وجود ندارد"))
        return JSONObject().put("tag", "proxy").put("protocol", "trojan")
            .put("settings", JSONObject().put("servers", org.json.JSONArray().put(server)))
            .put("streamSettings", stream(q, u.host))
    }

    private fun shadowsocks(link: String): JSONObject {
        val raw = link.removePrefix("ss://").substringBefore('#')
        val method: String
        val password: String
        val host: String
        val port: Int

        if (raw.contains("@")) {
            val u = URI("ss://$raw")
            host = u.host ?: error("آدرس سرور Shadowsocks نامعتبر است")
            port = u.port
            val auth = u.userInfo ?: error("اطلاعات ورود Shadowsocks وجود ندارد")
            val decodedAuth = if (auth.contains(":")) auth else
                String(Base64.decode(pad(auth), Base64.DEFAULT), StandardCharsets.UTF_8)
            val pair = decodedAuth.split(":", limit = 2)
            method = pair[0]
            password = pair.getOrElse(1) { error("رمز Shadowsocks نامعتبر است") }
        } else {
            val decoded = String(Base64.decode(pad(raw), Base64.DEFAULT), StandardCharsets.UTF_8)
            val at = decoded.lastIndexOf('@')
            require(at > 0) { "لینک Shadowsocks نامعتبر است" }
            val pair = decoded.substring(0, at).split(":", limit = 2)
            method = pair[0]
            password = pair.getOrElse(1) { error("رمز Shadowsocks نامعتبر است") }
            val endpoint = decoded.substring(at + 1).split(":", limit = 2)
            host = endpoint[0]
            port = endpoint.getOrNull(1)?.toIntOrNull() ?: error("پورت Shadowsocks نامعتبر است")
        }

        val server = JSONObject().put("address", host).put("port", port)
            .put("method", method).put("password", password)
        return JSONObject().put("tag", "proxy").put("protocol", "shadowsocks")
            .put("settings", JSONObject().put("servers", org.json.JSONArray().put(server)))
    }

    private fun stream(q: Map<String,String>, fallbackHost: String): JSONObject {
        val network = q["type"] ?: q["network"] ?: "tcp"
        val security = q["security"] ?: if (!q["sni"].isNullOrBlank()) "tls" else "none"
        val s = JSONObject().put("network", network).put("security", security)
        if (security == "tls" || security == "reality") {
            val tls = JSONObject()
            val sni = q["sni"] ?: q["host"] ?: fallbackHost
            if (sni.isNotBlank()) tls.put("serverName", sni)
            tls.put("alpn", org.json.JSONArray().put("h2").put("http/1.1"))
            q["fp"]?.let { tls.put("fingerprint", it) }
            if (security == "reality") {
                val reality = JSONObject()
                q["pbk"]?.let { reality.put("publicKey", it) }
                q["sid"]?.let { reality.put("shortId", it) }
                q["spx"]?.let { reality.put("spiderX", it) }
                q["fp"]?.let { reality.put("fingerprint", it) }
                s.put("realitySettings", reality)
            } else s.put("tlsSettings", tls)
        }
        when (network) {
            "ws" -> {
                val ws = JSONObject()
                val path = q["path"] ?: "/"
                ws.put("path", path)
                val host = q["host"]
                if (!host.isNullOrBlank()) ws.put("headers", JSONObject().put("Host", host))
                s.put("wsSettings", ws)
            }
            "grpc" -> s.put("grpcSettings", JSONObject()
                .put("serviceName", q["serviceName"] ?: q["path"] ?: "")
                .put("multiMode", q["mode"] == "multi"))
            "httpupgrade" -> s.put("httpupgradeSettings", JSONObject()
                .put("path", q["path"] ?: "/").put("host", q["host"] ?: fallbackHost))
        }
        return s
    }

    private fun query(raw: String?): Map<String,String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split("&").associate {
            val p = it.split("=", limit = 2)
            URLDecoder.decode(p[0], "UTF-8") to URLDecoder.decode(p.getOrElse(1) { "" }, "UTF-8")
        }
    }
    private fun pad(s: String) = s + "=".repeat((4 - s.length % 4) % 4)
}
