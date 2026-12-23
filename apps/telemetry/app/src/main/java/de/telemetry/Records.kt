package de.telemetry

import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Одна запись — папка с CSV-файлами. */
class Record(val dir: File) {
    val id: String get() = dir.name
    val samples get() = File(dir, "samples.csv")
    val sizeBytes get() = dir.listFiles().orEmpty().sumOf { it.length() }
    val nameFile get() = File(dir, "name.txt")
    var title: String
        get() = runCatching { nameFile.readText().trim() }.getOrDefault("")
        set(v) { if (v.isBlank()) nameFile.delete() else nameFile.writeText(v.trim()) }
}

/** Разобранный samples.csv: столбцы чисел, пропуски — NaN. */
class RecordData(val times: LongArray, val columns: Map<String, DoubleArray>, val texts: Map<String, List<String>>) {
    val size get() = times.size
    val durationMs get() = if (size > 1) times.last() - times.first() else 0L
    fun col(id: String) = columns[id]
    fun max(id: String) = col(id)?.filter { !it.isNaN() }?.maxOrNull()
    fun min(id: String) = col(id)?.filter { !it.isNaN() }?.minOrNull()
    fun avg(id: String) = col(id)?.filter { !it.isNaN() }?.takeIf { it.isNotEmpty() }?.average()

    val hasTrack get() = col("lat")?.any { !it.isNaN() } == true

    /** Индексы строк с координатами. */
    fun trackIndices(): IntArray {
        val la = col("lat") ?: return IntArray(0); val lo = col("lon") ?: return IntArray(0)
        return times.indices.filter { !la[it].isNaN() && !lo[it].isNaN() }.toIntArray()
    }

    val trip: Trip by lazy {
        val t = Trip(); val la = col("lat"); val lo = col("lon"); val v = col("speed_kmh"); val a = col("alt_wgs_m"); val h = col("hacc_m")
        if (la != null && lo != null) for (i in trackIndices())
            t.add(times[i], la[i], lo[i], v?.get(i)?.takeIf { !it.isNaN() }?.div(3.6) ?: 0.0, a?.get(i)?.takeIf { !it.isNaN() }, h?.get(i)?.takeIf { !it.isNaN() } ?: 10.0)
        t
    }

    companion object {
        private val TEXT = setOf("net", "operator", "band")
        fun parse(lines: Sequence<String>): RecordData {
            val it = lines.iterator()
            if (!it.hasNext()) return RecordData(LongArray(0), emptyMap(), emptyMap())
            val head = Csv.split(it.next())
            val times = ArrayList<Long>()
            val nums = head.map { ArrayList<Double>() }; val txt = head.map { ArrayList<String>() }
            while (it.hasNext()) {
                val f = Csv.split(it.next())
                // последняя строка может оборваться, если телефон выключился
                if (f.size != head.size) continue
                times += f[0].toLongOrNull() ?: continue
                for (i in 2 until head.size) if (head[i] in TEXT) txt[i] += f[i] else nums[i] += f[i].toDoubleOrNull() ?: Double.NaN
            }
            return RecordData(times.toLongArray(),
                (2 until head.size).filter { head[it] !in TEXT }.associate { head[it] to nums[it].toDoubleArray() },
                (2 until head.size).filter { head[it] in TEXT }.associate { head[it] to txt[it] })
        }
    }
}

object Records {
    val root: File get() = File(Hub.ctx.getExternalFilesDir(null) ?: Hub.ctx.filesDir, "records").apply { mkdirs() }
    fun list(): List<Record> = root.listFiles { f -> f.isDirectory }.orEmpty().sortedByDescending { it.name }.map(::Record)
    fun load(r: Record): RecordData = if (!r.samples.exists()) RecordData(LongArray(0), emptyMap(), emptyMap()) else r.samples.useLines { RecordData.parse(it) }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun f(v: Double, d: Int) = String.format(Locale.US, "%.${d}f", v)

    fun gpx(title: String, d: RecordData): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Telemetry\" xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v2\">\n")
        append("<trk><name>").append(esc(title)).append("</name><trkseg>\n")
        val la = d.col("lat"); val lo = d.col("lon"); val alt = d.col("alt_msl_m"); val altW = d.col("alt_wgs_m")
        val v = d.col("speed_kmh"); val b = d.col("bearing_deg"); val sat = d.col("sats_used"); val hd = d.col("hdop")
        var prev = -1
        for (i in d.trackIndices()) {
            if (prev >= 0 && d.times[i] - d.times[prev] > 60_000) append("</trkseg><trkseg>\n")
            prev = i
            fun ok(a: DoubleArray?) = a?.get(i)?.takeIf { !it.isNaN() }
            append("<trkpt lat=\"").append(f(la!![i], 7)).append("\" lon=\"").append(f(lo!![i], 7)).append("\">")
            (ok(alt) ?: ok(altW))?.let { append("<ele>").append(f(it, 1)).append("</ele>") }
            append("<time>").append(Instant.ofEpochMilli(d.times[i])).append("</time>")
            ok(sat)?.let { append("<sat>").append(it.toInt()).append("</sat>") }
            ok(hd)?.let { append("<hdop>").append(f(it, 1)).append("</hdop>") }
            if (ok(v) != null) {
                append("<extensions><gpxtpx:TrackPointExtension><gpxtpx:speed>").append(f(ok(v)!! / 3.6, 2)).append("</gpxtpx:speed>")
                ok(b)?.let { append("<gpxtpx:course>").append(f(it, 1)).append("</gpxtpx:course>") }
                append("</gpxtpx:TrackPointExtension></extensions>")
            }
            append("</trkpt>\n")
        }
        append("</trkseg></trk></gpx>\n")
    }

    fun waypoint(name: String, lat: Double, lon: Double, ele: Double?, time: Long) = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Telemetry\" xmlns=\"http://www.topografix.com/GPX/1/1\"><wpt lat=\"" +
        f(lat, 8) + "\" lon=\"" + f(lon, 8) + "\">" + (ele?.let { "<ele>" + f(it, 2) + "</ele>" } ?: "") + "<time>" + Instant.ofEpochMilli(time) + "</time><name>" + esc(name) + "</name></wpt></gpx>\n"

    fun kml(title: String, d: RecordData): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>").append(esc(title))
        append("</name><Placemark><name>").append(esc(title)).append("</name><Style><LineStyle><color>ff3c78ff</color><width>4</width></LineStyle></Style><LineString><tessellate>1</tessellate><coordinates>\n")
        for (i in d.trackIndices()) append(f(d.col("lon")!![i], 7)).append(',').append(f(d.col("lat")!![i], 7)).append(",0\n")
        append("</coordinates></LineString></Placemark></Document></kml>\n")
    }

    fun zip(r: Record, title: String, d: RecordData, out: OutputStream) = ZipOutputStream(out.buffered()).use { z ->
        for (file in r.dir.listFiles().orEmpty().filter { it.isFile }) {
            z.putNextEntry(ZipEntry("${r.id}/${file.name}")); file.inputStream().use { it.copyTo(z) }; z.closeEntry()
        }
        if (d.hasTrack) {
            z.putNextEntry(ZipEntry("${r.id}/track.gpx")); z.write(gpx(title, d).toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("${r.id}/track.kml")); z.write(kml(title, d).toByteArray()); z.closeEntry()
        }
    }
}
