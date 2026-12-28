package id.jadwalshalat.api

import com.google.gson.JsonParser
import id.jadwalshalat.model.City
import id.jadwalshalat.model.DailySchedule
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/**
 * Client for myQuran v2, which publishes Kementerian Agama RI (Bimas Islam) schedules.
 * Same source used by Aditya Putra Pratama's VS Code Sholat Reminder.
 */
object MyQuranClient {
    private const val BASE_URL = "https://api.myquran.com/v2"
    private val http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(15))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()

    @Volatile
    private var cachedCities: List<City>? = null

    fun fetchCities(forceRefresh: Boolean = false): List<City> {
        if (!forceRefresh) {
            cachedCities?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val root = getJson("$BASE_URL/sholat/kota/semua")
        if (root.get("status")?.asBoolean != true) {
            throw IllegalStateException("myQuran returned an unsuccessful city list response")
        }
        val data = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw IllegalStateException("myQuran returned an invalid city list payload")
        val cities = data.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val obj = element.asJsonObject
            val id = obj.get("id")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: return@mapNotNull null
            val lokasi = obj.get("lokasi")?.takeIf { !it.isJsonNull }?.asString?.trim() ?: return@mapNotNull null
            City(id = id, lokasi = lokasi)
        }.sortedBy { it.lokasi }
        if (cities.isNotEmpty()) {
            cachedCities = cities
        }
        return cities
    }

    fun searchCities(keyword: String): List<City> {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) {
            return emptyList()
        }
        val encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8).replace("+", "%20")
        val root = getJson("$BASE_URL/sholat/kota/cari/$encoded")
        if (root.get("status")?.asBoolean != true) {
            return emptyList()
        }
        val data = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return data.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val obj = element.asJsonObject
            val id = obj.get("id")?.takeIf { !it.isJsonNull }?.asString ?: return@mapNotNull null
            val lokasi = obj.get("lokasi")?.takeIf { !it.isJsonNull }?.asString ?: return@mapNotNull null
            City(id = id, lokasi = lokasi)
        }
    }

    fun fetchSchedule(cityId: String, isoDate: String): DailySchedule {
        val encodedCityId = URLEncoder.encode(cityId.trim(), StandardCharsets.UTF_8).replace("+", "%20")
        val encodedDate = URLEncoder.encode(isoDate.trim(), StandardCharsets.UTF_8).replace("+", "%20")
        val root = getJson("$BASE_URL/sholat/jadwal/$encodedCityId/$encodedDate")
        if (root.get("status")?.asBoolean != true) {
            throw IllegalStateException("myQuran returned an unsuccessful schedule response")
        }
        val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalStateException("myQuran returned an invalid schedule payload")
        val jadwal = data.get("jadwal")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalStateException("myQuran returned a missing jadwal object")
        return DailySchedule(
            cityId = data.requiredString("id"),
            cityName = data.requiredString("lokasi"),
            region = data.requiredString("daerah"),
            dateLabel = jadwal.requiredString("tanggal"),
            isoDate = jadwal.requiredString("date"),
            imsak = jadwal.requiredString("imsak"),
            subuh = jadwal.requiredString("subuh"),
            terbit = jadwal.requiredString("terbit"),
            dhuha = jadwal.requiredString("dhuha"),
            dzuhur = jadwal.requiredString("dzuhur"),
            ashar = jadwal.requiredString("ashar"),
            maghrib = jadwal.requiredString("maghrib"),
            isya = jadwal.requiredString("isya"),
        )
    }

    private fun com.google.gson.JsonObject.requiredString(key: String): String {
        return get(key)?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("myQuran response is missing required field '$key'")
    }

    private fun getJson(url: String) = JsonParser.parseString(httpGet(url)).let { element ->
        if (!element.isJsonObject) {
            throw IllegalStateException("Expected JSON object from $url")
        }
        element.asJsonObject
    }

    private fun httpGet(url: String): String {
        val request = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofSeconds(20))
            .header("Accept", "application/json")
            .header("User-Agent", "JadwalShalat-AndroidStudio/1.0")
            .GET()
            .build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            throw IllegalStateException("HTTP ${response.statusCode()} from $url")
        }
        return response.body()
    }
}
