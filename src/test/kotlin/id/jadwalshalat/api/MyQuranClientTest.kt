package id.jadwalshalat.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.URI
import java.nio.charset.StandardCharsets

class MyQuranClientTest {
    private val jakartaV3Id = "58a2fc6ed39fd083f55d4182bf88826d"
    private val acehBaratV3Id = "c4ca4238a0b923820dcc509a6f75849b"

    @Test
    fun `validateCityId accepts v3 hex IDs and rejects path traversal`() {
        assertEquals(jakartaV3Id, MyQuranClient.validateCityId(" $jakartaV3Id "))
        assertEquals("city_1-a", MyQuranClient.validateCityId("city_1-a"))

        listOf("", "   ", "../$jakartaV3Id", "$jakartaV3Id/extra", "1301?a=1", "a b", "..").forEach { bad ->
            val rejected = runCatching { MyQuranClient.validateCityId(bad) }.isFailure
            assertTrue("Expected '$bad' to be rejected", rejected)
        }
    }

    @Test
    fun `isLegacyV2CityId identifies numeric v2 IDs but not v3 hex IDs`() {
        assertTrue(MyQuranClient.isLegacyV2CityId("1301"))
        assertTrue(MyQuranClient.isLegacyV2CityId(" 1201 "))
        assertFalse(MyQuranClient.isLegacyV2CityId(jakartaV3Id))
        assertFalse(MyQuranClient.isLegacyV2CityId(acehBaratV3Id))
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
        assertTrue(MyQuranClient.isAllowedRedirectUri(URI.create("https://api.myquran.com/v3/sholat/kabkota/semua")))
        assertTrue(MyQuranClient.isAllowedRedirectUri(URI.create("https://cdn.myquran.com/v3/test")))

        assertFalse(MyQuranClient.isAllowedRedirectUri(URI.create("http://api.myquran.com/v3/sholat/kabkota/semua")))
        assertFalse(MyQuranClient.isAllowedRedirectUri(URI.create("https://evil.example/v3/sholat/kabkota/semua")))
        assertFalse(MyQuranClient.isAllowedRedirectUri(URI.create("https://notmyquran.com/v3/test")))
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
              "message": "success",
              "data": [
                {"id": "$jakartaV3Id", "lokasi": "KOTA JAKARTA"},
                {"id": "../bad", "lokasi": "MALICIOUS"},
                {"id": "$acehBaratV3Id", "lokasi": "KAB. ACEH BARAT"}
              ]
            }
        """.trimIndent()
        val cities = MyQuranClient.parseCitiesPayload(json)
        assertEquals(2, cities.size)
        assertEquals(acehBaratV3Id, cities[0].id)
        assertEquals(jakartaV3Id, cities[1].id)
    }

    @Test
    fun `parseSchedulePayload parses v3 nested jadwal format and rejects malformed times`() {
        val validV3Json = """
            {
              "status": true,
              "message": "success",
              "data": {
                "id": "$jakartaV3Id",
                "kabko": "KOTA JAKARTA",
                "prov": "DKI JAKARTA",
                "jadwal": {
                  "2026-12-28": {
                    "tanggal": "Senin, 28/12/2026",
                    "imsak": "04:07",
                    "subuh": "04:17",
                    "terbit": "05:36",
                    "dhuha": "06:05",
                    "dzuhur": "11:58",
                    "ashar": "15:24",
                    "maghrib": "18:12",
                    "isya": "19:27"
                  }
                }
              }
            }
        """.trimIndent()
        val schedule = MyQuranClient.parseSchedulePayload(validV3Json, requestedIsoDate = "2026-12-28")
        assertEquals(jakartaV3Id, schedule.cityId)
        assertEquals("KOTA JAKARTA", schedule.cityName)
        assertEquals("DKI JAKARTA", schedule.region)
        assertEquals("2026-12-28", schedule.isoDate)
        assertEquals("04:17", schedule.subuh)

        val badTimeJson = validV3Json.replace("\"04:17\"", "\"--:--\"")
        assertTrue(runCatching { MyQuranClient.parseSchedulePayload(badTimeJson, "2026-12-28") }.isFailure)

        // Strict requestedIsoDate check: payload for 2026-12-28 must be rejected when 2026-12-29 was requested
        assertTrue(runCatching { MyQuranClient.parseSchedulePayload(validV3Json, "2026-12-29") }.isFailure)
    }
}
