package io.github.tokumeiesu.expressllama.core.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.Headers.Companion.toHeaders
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class WebSearchHit(
    val title: String,
    val url: String,
    val snippet: String,
)

class WebTools(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
    private val searchBaseUrl: String = "https://html.duckduckgo.com/html/",
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val userAgent = "Mozilla/5.0 (Linux; Android 16) ExpressLlama/0.1.6"

    fun search(query: String, maxResults: Int = 5): List<WebSearchHit> {
        val cap = maxResults.coerceIn(1, 10)
        val ddgHits = runCatching { searchDuckDuckGo(query, cap) }.getOrDefault(emptyList())
        if (ddgHits.isNotEmpty()) return ddgHits
        return runCatching { searchWikipedia(query, cap) }.getOrDefault(emptyList())
    }

    private fun searchDuckDuckGo(query: String, cap: Int): List<WebSearchHit> {
        val form = FormBody.Builder().add("q", query).build()
        val req = Request.Builder()
            .url(searchBaseUrl)
            .header("User-Agent", userAgent)
            .post(form)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val html = resp.body?.string().orEmpty()
            return parseDuckDuckGoHtml(html, cap)
        }
    }

    internal fun parseDuckDuckGoHtml(html: String, maxResults: Int): List<WebSearchHit> {
        val titleRegex = Regex("""<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val snippetRegex = Regex("""<a[^>]*class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</a>|<div[^>]*class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</div>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val titles = titleRegex.findAll(html).take(maxResults).toList()
        val snippets = snippetRegex.findAll(html).take(maxResults).toList()
        return titles.mapIndexed { i, m ->
            val rawHref = m.groupValues[1]
            val decodedUrl = extractDdgTargetUrl(rawHref)
            val title = stripHtml(m.groupValues[2]).trim()
            val snip = snippets.getOrNull(i)?.let { s ->
                stripHtml(s.groupValues[1].ifBlank { s.groupValues[2] }).trim()
            }.orEmpty()
            WebSearchHit(title = title, url = decodedUrl, snippet = snip)
        }.filter { it.title.isNotBlank() && it.url.isNotBlank() }
    }

    private fun extractDdgTargetUrl(href: String): String {
        val clean = decodeEntities(href)
        val uddg = Regex("""[?&]uddg=([^&]+)""").find(clean)?.groupValues?.get(1)
        return if (uddg != null) runCatching { URLDecoder.decode(uddg, "UTF-8") }.getOrDefault(clean)
        else if (clean.startsWith("//")) "https:$clean" else clean
    }

    private fun searchWikipedia(query: String, cap: Int): List<WebSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val lang = if (query.any { it.code > 0x3000 }) "ja" else "en"
        val req = Request.Builder()
            .url("https://$lang.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=$cap&format=json")
            .header("User-Agent", userAgent)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val arr = root["query"]?.jsonObject?.get("search")?.jsonArray ?: return emptyList()
            return arr.mapNotNull { el ->
                val obj = el.jsonObject
                val title = obj["title"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val snippet = stripHtml(obj["snippet"]?.jsonPrimitive?.content.orEmpty())
                val url = "https://$lang.wikipedia.org/wiki/${URLEncoder.encode(title.replace(' ', '_'), "UTF-8")}"
                WebSearchHit(title, url, snippet)
            }
        }
    }

    fun readPage(url: String, maxChars: Int = 16_000): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.message}")
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            val body = resp.body?.string().orEmpty()
            val text = if (contentType.contains("html") || body.trimStart().startsWith("<")) {
                htmlToReadableText(body)
            } else {
                body
            }
            val cap = maxChars.coerceIn(500, 64_000)
            return if (text.length > cap) text.take(cap) + "\n...(truncated at $cap chars)" else text
        }
    }

    fun httpRequest(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        maxChars: Int = 12_000,
    ): String {
        val upper = method.uppercase()
        val reqBody = if (upper in setOf("POST", "PUT", "PATCH")) {
            (body.orEmpty()).toRequestBody((headers["Content-Type"] ?: "application/json").toMediaTypeOrNull())
        } else null
        val req = Request.Builder()
            .url(url)
            .headers(headers.toHeaders())
            .method(upper, reqBody)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            val cap = maxChars.coerceIn(500, 64_000)
            val clipped = if (raw.length > cap) raw.take(cap) + "\n...(truncated)" else raw
            return "HTTP ${resp.code} ${resp.message}\n$clipped"
        }
    }

    fun downloadFile(url: String, dest: File): Long {
        dest.parentFile?.mkdirs()
        val req = Request.Builder().url(url).header("User-Agent", userAgent).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.message}")
            val stream = resp.body?.byteStream() ?: error("Empty response body")
            var total = 0L
            dest.outputStream().use { out ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
            }
            return total
        }
    }

    internal fun htmlToReadableText(html: String): String {
        var s = html
            .replace(Regex("""(?is)<script[^>]*>.*?</script>"""), " ")
            .replace(Regex("""(?is)<style[^>]*>.*?</style>"""), " ")
            .replace(Regex("""(?is)<noscript[^>]*>.*?</noscript>"""), " ")
            .replace(Regex("""(?is)<svg[^>]*>.*?</svg>"""), " ")
            .replace(Regex("""(?is)<!--.*?-->"""), " ")
            .replace(Regex("""(?i)<(?:br|/p|/div|/li|/tr|/h[1-6])[^>]*>"""), "\n")
            .replace(Regex("""(?is)<h([1-6])[^>]*>"""), "\n# ")
        s = stripHtml(s)
        return s.lines()
            .map { it.trim().replace(Regex("""[ \t]{2,}"""), " ") }
            .filter { it.isNotBlank() }
            .joinToString("\n")
    }

    private fun stripHtml(s: String): String =
        decodeEntities(s.replace(Regex("""<[^>]+>"""), ""))

    private fun decodeEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
}
