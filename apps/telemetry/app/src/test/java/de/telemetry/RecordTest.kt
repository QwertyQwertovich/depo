package de.telemetry

import org.junit.Assert.*
import org.junit.Test

class RecordTest {
    private val csv = """
time_ms,time_utc,lat,lon,speed_kmh,alt_wgs_m,operator,hacc_m
1000,x,51.0,12.0,36.00,100.0,"A, ~~B~~",5
2000,x,51.00009,12.0,36.00,,T,5
3000,x,,,,,T,
4000,x,51.00027,12.0,36.00,100.0,T,5
5000,x,51.0003""".trim().replace("~~", "\"\"")

    @Test fun parse() {
        val d = RecordData.parse(csv.lineSequence())
        assertEquals("оборванная строка отброшена", 4, d.size)
        assertEquals("A, \"B\"", d.texts["operator"]!![0])
        assertTrue(d.col("lat")!![2].isNaN())
        assertEquals(3, d.trackIndices().size)
        assertEquals(30.0, d.trip.distance, 0.01)
        assertEquals(36.0, d.max("speed_kmh")!!, 0.0)
    }

    @Test fun exportIsValidXml() {
        val d = RecordData.parse(csv.lineSequence())
        val f = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val g = f.parse(Records.gpx("A & <B>", d).byteInputStream())
        assertEquals(3, g.getElementsByTagName("trkpt").length)
        assertEquals("A & <B>", g.getElementsByTagName("name").item(0).textContent)
        f.parse(Records.kml("A & <B>", d).byteInputStream())
    }

    @Test fun csvRoundTrip() {
        for (s in listOf("a", "a,b", "q\"x", "")) assertEquals(listOf("1", s, "2"), Csv.split("1,${Csv.cell(s)},2"))
        assertEquals("1.50", Csv.cell(1.5, 2)); assertEquals("", Csv.cell(Double.NaN)); assertEquals("", Csv.cell(null))
    }

    @Test fun thermalZones() {
        assertNull(Device.celsius(-273000)); assertEquals(56.4, Device.celsius(56400)!!, 0.0); assertEquals(37.0, Device.celsius(37)!!, 0.0)
        assertFalse(Device.isTemperature("pm8550b-ibat-lvl0")); assertFalse(Device.isTemperature("sub1_lte_cc")); assertTrue(Device.isTemperature("cpuss-0"))
        assertEquals("CPU", Device.group("cpu-1-0")); assertEquals("Корпус", Device.group("skin-msm-therm")); assertEquals("Питание", Device.group("pm8550_tz"))
    }
}
