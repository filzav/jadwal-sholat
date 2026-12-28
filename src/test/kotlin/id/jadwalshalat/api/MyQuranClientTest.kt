package id.jadwalshalat.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.URI
import java.nio.charset.StandardCharsets

class MyQuranClientTest {
    @Test
    fun `validateCityId accepts safe IDs and rejects path traversal`() {
        assertEquals("1301", MyQuranClient.validateCityId(" 1301 "))
        assertEquals("city_1-a", MyQuranClient.validateCityId("city_1-a"))

        listOf("", "   ", "../1301", "1301/extra", "1301?a=1", "a b", "..").forEach { bad ->
            val rejected = runCatching { MyQuranClient.validateCityId(bad) }.isFailure
            assertTrue("Expected '$bad' to be rejected", rejected)
        }
    }

    @Test
    fun `validateIsoDate accepts valid calendar dates and rejects invalid ones`() {
        assertEquals("2026-12-28", MyQuranClient.validateIsoDate(" 2026-12-28 "))

        listOf("", "../2026-12-28", "2026-02-30", "2026/12/28", "2026-13-01").forEach { bad ->
            val rejected = runCatching { MyQuranClient.validateIsoDate(bad) }.isFailure
            assertTrue("Expected '$bad' to be rejected", rejected)
        }
    }

    @Test
    fun `isAllowedRedirectUri only allows HTTPS on myquran domain`() {
        assertTrue(MyQuranClient.isAllowedRedirectUri(URI.create("https://api.myquran.com/v2/sholat/kota/semua")))
        assertTrue(MyQuranClient.isAllowedRedirectUri(URI.create("https://cdn.myquran.com/v2/test")))

        assertFalse(MyQuranClient.isAllowedRedirectUri(URI.create("http://api.myquran.com/v2/sholat/kota/semua")))
        assertFalse(MyQuranClient.isAllowedRedirectUri(URI.create("https://evil.example/v2/sholat/kota/semua")))
        assertFalse(MyQuranClient.isAllowedRedirectUri(URI.create("https://notmyquran.com/v2/test")))
    }

    @Test
    fun `readBoundedString enforces maxBytes limit`() {
        val small = "hello".toByteArray(StandardCharsets.UTF_8)
        assertEquals("hello", MyQuranClient.readBoundedString(ByteArrayInputStream(small), maxBytes = 10))

        val large = ByteArray(128) { 'a'.code.toByte() }
        val failed = runCatching {
            MyQuranClient.readBoundedString(ByteArrayInputStream(large), maxBytes = 64)
        }.isFailure
        assertTrue(failed)
    }

    @Test
    fun `parseCitiesPayload filters invalid city IDs and sorts by lokasi`() {
        val json = """
            {
              "status": true,
              "data": [
                {"id": "1301", "lokasi": "KOTA JAKARTA"},
                {"id": "../bad", "lokasi": "MALICIOUS"},
                {"id": "1201", "lokasi": "KAB. BANDUNG"}
              ]
            }
        """.trimIndent()
        val cities = MyQuranClient.parseCitiesPayload(json)
        assertEquals(2, cities.size)
        assertEquals("1201", cities[0].id)
        assertEquals("1301", cities[1].id)
    }

    @Test
    fun `parseSchedulePayload accepts valid payload and rejects malformed prayer times`() {
        val validJson = """
            {
              "status": true,
              "data": {
                "id": "1301",
                "lokasi": "KOTA JAKARTA",
                "daerah": "DKI JAKARTA",
                "jadwal": {
                  "tanggal": "Senin, 28/12/2026",
                  "date": "2026-12-28",
                  "imsak": "04:05",
                  "subuh": "04:15",
                  "terbit": "05:35",
                  "dhuha": "06:00",
                  "dzuhur": "11:55",
                  "ashar": "15:20",
                  "maghrib": "18:05",
                  "isya": "19:20"
                }
              }
            }
        """.trimIndent()
        val schedule = MyQuranClient.parseSchedulePayload(validJson)
        assertEquals("1301", schedule.cityId)
        assertEquals("04:15", schedule.subuh)

        val badTimeJson = validJson.replace("\"04:15\"", "\"--:--\"")
        assertTrue(runCatching { MyQuranClient.parseSchedulePayload(badTimeJson) }.isFailure)
    }
}
