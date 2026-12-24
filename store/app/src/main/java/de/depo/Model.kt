package de.depo

import org.json.JSONArray
import org.json.JSONObject

data class AppInfo(
    val id: String, val pkg: String, val name: String, val category: String, val color: String,
    val tagline: String, val about: String, val repo: String, val tagPrefix: String,
    val asset: String, val minSdk: Int, val cert: String, val iconUrl: String,
    /** Сколько скриншотов лежит на сайте и где исходники в репозитории. */
    val shots: Int, val source: String,
) {
    val page get() = "$SITE/$id/"
    fun shot(n: Int) = "$SITE/shots/$id/${if (RU_UI) "ru" else "en"}-$n.webp"
    val sourceUrl get() = "https://github.com/$repo" + if (source.isEmpty()) "" else "/tree/main/$source"
}

const val SITE = "https://qwertyqwertovich.github.io/depo"

data class Site(val id: String, val name: String, val tagline: String, val url: String, val iconUrl: String)

data class Catalog(val rev: Int, val apps: List<AppInfo>, val sites: List<Site>)

data class Release(val version: String, val notes: String, val date: String, val url: String, val size: Long, val sha256: String)

fun parseCatalog(text: String): Catalog {
    val o = JSONObject(text)
    val apps = o.getJSONArray("apps").objects().map {
        AppInfo(
            it.getString("id"), it.getString("pkg"), it.text("name"), it.text("category"),
            it.optString("color", "#12805C"), it.text("tagline"), it.text("about"), it.getString("repo"),
            it.optString("tagPrefix"), it.getString("asset"), it.optInt("minSdk", 1), it.getString("cert").lowercase(), it.optString("icon"),
            it.optInt("shots"), it.optString("source"),
        )
    }
    val sites = o.getJSONArray("sites").objects().map {
        Site(it.getString("id"), it.text("name"), it.text("tagline"), it.getString("url"), it.optString("icon"))
    }.filter { it.url.startsWith("https://") }
    return Catalog(o.getInt("rev"), apps, sites)
}

/** Релизы одного приложения из ответа GitHub API, новые сверху. */
fun parseReleases(json: String, app: AppInfo): List<Release> = JSONArray(json).objects()
    .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") && it.getString("tag_name").startsWith(app.tagPrefix) }
    .mapNotNull { r ->
        val a = r.getJSONArray("assets").objects().firstOrNull { it.getString("name") == app.asset } ?: return@mapNotNull null
        Release(
            versionOf(r.getString("tag_name"), app.tagPrefix), if (r.isNull("body")) "" else r.optString("body"),
            r.optString("published_at").take(10), a.getString("browser_download_url"), a.optLong("size"),
            if (a.isNull("digest")) "" else a.optString("digest").removePrefix("sha256:"),
        )
    }
    .sortedWith { x, y -> compareVersions(y.version, x.version) }

/** Тег и дата каждого релиза из ленты GitHub (releases.atom). */
fun parseFeed(atom: String): List<Pair<String, String>> = atom.split("<entry>").drop(1).mapNotNull { e ->
    val tag = Regex("/releases/tag/([^\"<]+)\"").find(e)?.groupValues?.get(1) ?: return@mapNotNull null
    java.net.URLDecoder.decode(tag.replace("+", "%2B"), "UTF-8") to (Regex("<updated>(\\d{4}-\\d\\d-\\d\\d)").find(e)?.groupValues?.get(1) ?: "")
}

/** Добавляет версии, которых ещё нет в списке. Заметок, размера и контрольной суммы в ленте нет, подпись файла проверяется всегда. */
fun mergeFeed(old: List<Release>, feed: List<Pair<String, String>>, a: AppInfo): List<Release> {
    val new = feed.filter { (tag, _) -> tag.startsWith(a.tagPrefix) && old.none { compareVersions(it.version, versionOf(tag, a.tagPrefix)) == 0 } }
        .map { (tag, date) -> Release(versionOf(tag, a.tagPrefix), "", date, "https://github.com/${a.repo}/releases/download/$tag/${a.asset}", 0, "") }
    return (old + new).sortedWith { x, y -> compareVersions(y.version, x.version) }
}

fun versionOf(tag: String, prefix: String) = tag.removePrefix(prefix).removePrefix("v")

fun compareVersions(a: String, b: String): Int {
    fun parts(s: String) = Regex("\\d+").findAll(s).map { it.value.toLongOrNull() ?: 0 }.toList()
    val x = parts(a); val y = parts(b)
    for (i in 0 until maxOf(x.size, y.size)) {
        val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
        if (c != 0) return c
    }
    return 0
}

/** Заметки к релизу написаны в Markdown; здесь нужен просто читаемый текст. */
fun plainNotes(md: String): String = md.replace("\r", "").lines().joinToString("\n") { line ->
    line.replace(Regex("^\\s*#+\\s*"), "")
        .replace(Regex("^(\\s*)[-*]\\s+"), "$1• ")
        .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
        .replace("**", "").replace("`", "").trimEnd()
}.replace(Regex("\n{3,}"), "\n\n").trim()

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

/** Текст каталога: либо строка, либо {"ru": …, "en": …}. */
fun JSONObject.text(key: String): String = optJSONObject(key)?.let { it.optString(if (RU_UI) "ru" else "en").ifEmpty { it.optString("en") } } ?: optString(key)
