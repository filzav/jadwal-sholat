package id.jadwalshalat.api

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.util.io.HttpRequests
import id.jadwalshalat.model.City
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.util.PrayerTimeUtils
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.LocalDate

/**
 * Client for myQuran v2, which publishes Kementerian Agama RI (Bimas Islam) schedules.
 * Uses IntelliJ Platform's HttpRequests so IDE proxy settings, trusted certificates,
 * and ProgressIndicator cancellation are respected.
 */
object MyQuranClient {
    private const val BASE_URL = "https://api.myquran.com/v2"
    private const val ALLOWED_HOST = "api.myquran.com"
    private const val CONNECT_TIMEOUT_MILLIS = 15_000
    private const val READ_TIMEOUT_MILLIS = 20_000
    private const val USER_AGENT = "JadwalShalat-AndroidStudio/1.0"
    internal const val MAX_CITIES_RESPONSE_BYTES = 2 * 1024 * 1024
    internal const val MAX_SCHEDULE_RESPONSE_BYTES = 256 * 1024

    private val CITY_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,32}$")
    private val ISO_DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    private val citiesLock = Any()

    @Volatile
    private var cachedCities: List<City>? = null

    fun fetchCities(indicator: ProgressIndicator? = null): List<City> {
        cachedCities?.takeIf { it.isNotEmpty() }?.let { return it }
        indicator?.checkCanceled()
        synchronized(citiesLock) {
            cachedCities?.takeIf { it.isNotEmpty() }?.let { return it }
            indicator?.checkCanceled()
            val body = httpGet("$BASE_URL/sholat/kota/semua", MAX_CITIES_RESPONSE_BYTES, true, indicator)
            val cities = parseCitiesPayload(body)
            if (cities.isNotEmpty()) {
                cachedCities = cities
            }
            return cities
        }
    }

    fun fetchSchedule(
        cityId: String,
        isoDate: String,
        indicator: ProgressIndicator? = null,
    ): DailySchedule {
        return fetchScheduleFromBaseUrl(BASE_URL, cityId, isoDate, enforceAllowedHost = true, indicator = indicator)
    }

    internal fun fetchCitiesFromUrl(
        url: String,
        enforceAllowedHost: Boolean = true,
        indicator: ProgressIndicator? = null,
    ): List<City> {
        val body = httpGet(url, MAX_CITIES_RESPONSE_BYTES, enforceAllowedHost, indicator)
        return parseCitiesPayload(body)
    }

    internal fun fetchScheduleFromBaseUrl(
        baseUrl: String,
        cityId: String,
        isoDate: String,
        enforceAllowedHost: Boolean = true,
        indicator: ProgressIndicator? = null,
    ): DailySchedule {
        val validatedCityId = validateCityId(cityId)
        val validatedDate = validateIsoDate(isoDate)
        val url = "$baseUrl/sholat/jadwal/$validatedCityId/$validatedDate"
        val body = httpGet(url, MAX_SCHEDULE_RESPONSE_BYTES, enforceAllowedHost, indicator)
        return parseSchedulePayload(body)
    }

    internal fun validateCityId(rawCityId: String): String {
        val trimmed = rawCityId.trim()
        if (!CITY_ID_REGEX.matches(trimmed)) {
            throw IllegalArgumentException("Invalid city ID format")
        }
        return trimmed
    }

    internal fun validateIsoDate(rawIsoDate: String): String {
        val trimmed = rawIsoDate.trim()
        if (!ISO_DATE_REGEX.matches(trimmed)) {
            throw IllegalArgumentException("Invalid schedule date format")
        }
        runCatching { LocalDate.parse(trimmed) }
            .getOrElse { throw IllegalArgumentException("Invalid schedule calendar date", it) }
        return trimmed
    }

    internal fun isAllowedRedirectUri(uri: URI): Boolean {
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return false
        }
        val host = uri.host?.lowercase() ?: return false
        return host == ALLOWED_HOST || host.endsWith(".myquran.com")
    }

    internal fun parseCitiesPayload(json: String): List<City> {
        val root = parseJsonObject(json)
        if (root.get("status")?.takeIf { it.isJsonPrimitive }?.asBoolean != true) {
            throw IllegalStateException("myQuran returned an unsuccessful city list response")
        }
        val data = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: throw IllegalStateException("myQuran returned an invalid city list payload")
        return data.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val obj = element.asJsonObject
            val id = obj.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.trim() ?: return@mapNotNull null
            val lokasi = obj.get("lokasi")?.takeIf { it.isJsonPrimitive }?.asString?.trim() ?: return@mapNotNull null
            if (!CITY_ID_REGEX.matches(id) || lokasi.isEmpty()) {
                return@mapNotNull null
            }
            City(id = id, lokasi = lokasi)
        }.sortedBy { it.lokasi }
    }

    internal fun parseSchedulePayload(json: String): DailySchedule {
        val root = parseJsonObject(json)
        if (root.get("status")?.takeIf { it.isJsonPrimitive }?.asBoolean != true) {
            throw IllegalStateException("myQuran returned an unsuccessful schedule response")
        }
        val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalStateException("myQuran returned an invalid schedule payload")
        val jadwal = data.get("jadwal")?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalStateException("myQuran returned a missing jadwal object")
        val schedule = DailySchedule(
            cityId = validateCityId(data.requiredString("id")),
            cityName = data.requiredString("lokasi"),
            region = data.requiredString("daerah"),
            dateLabel = jadwal.requiredString("tanggal"),
            isoDate = validateIsoDate(jadwal.requiredString("date")),
            imsak = jadwal.requiredString("imsak"),
            subuh = jadwal.requiredString("subuh"),
            terbit = jadwal.requiredString("terbit"),
            dhuha = jadwal.requiredString("dhuha"),
            dzuhur = jadwal.requiredString("dzuhur"),
            ashar = jadwal.requiredString("ashar"),
            maghrib = jadwal.requiredString("maghrib"),
            isya = jadwal.requiredString("isya"),
        )
        if (!PrayerTimeUtils.isValidSchedule(schedule)) {
            throw IllegalStateException("myQuran returned malformed prayer times")
        }
        return schedule
    }

    internal fun readBoundedString(
        input: InputStream,
        maxBytes: Int,
        indicator: ProgressIndicator? = null,
    ): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            indicator?.checkCanceled()
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IllegalStateException("Response from myQuran exceeded size limit")
            }
            out.write(buffer, 0, read)
        }
        return out.toString(StandardCharsets.UTF_8)
    }

    private fun parseJsonObject(json: String): JsonObject {
        val element = JsonParser.parseString(json)
        if (!element.isJsonObject) {
            throw IllegalStateException("Expected JSON object from myQuran")
        }
        return element.asJsonObject
    }

    private fun JsonObject.requiredString(key: String): String {
        return get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("myQuran response is missing required field '$key'")
    }

    internal fun httpGet(
        url: String,
        maxBytes: Int,
        enforceAllowedHost: Boolean = true,
        indicator: ProgressIndicator? = null,
    ): String {
        indicator?.checkCanceled()
        return HttpRequests.request(url)
            .accept("application/json")
            .userAgent(USER_AGENT)
            .connectTimeout(CONNECT_TIMEOUT_MILLIS)
            .readTimeout(READ_TIMEOUT_MILLIS)
            .forceHttps(enforceAllowedHost)
            .connect { request ->
                indicator?.checkCanceled()
                val conn = request.connection
                if (conn is HttpURLConnection) {
                    if (enforceAllowedHost) {
                        val finalUri = conn.url.toURI()
                        if (!isAllowedRedirectUri(finalUri)) {
                            throw IllegalStateException("Blocked unexpected redirect to host '${finalUri.host}'")
                        }
                    }
                    val contentLength = conn.contentLengthLong
                    if (contentLength > maxBytes) {
                        throw IllegalStateException("Response from myQuran exceeded size limit")
                    }
                }
                request.inputStream.use { input ->
                    readBoundedString(input, maxBytes, indicator)
                }
            }
    }
}
