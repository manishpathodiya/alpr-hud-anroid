package com.example.alprhud

import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class RcDetails(
    val ownerName: String? = null,
    val model: String? = null,
    val fuel: String? = null,
    val rcColor: String? = null,
    val statusNote: String = "",
    val isSuccess: Boolean = false
) {
    fun toHudLine(): String {
        val parts = mutableListOf<String>()
        if (!ownerName.isNullOrBlank()) parts.add("OWNER: $ownerName")
        if (!model.isNullOrBlank()) parts.add(model)
        if (!fuel.isNullOrBlank()) parts.add(fuel)
        return if (parts.isNotEmpty()) parts.joinToString(" | ") else statusNote
    }

    fun checkVisualMismatch(detectedColor: String): Boolean {
        if (!isSuccess || rcColor.isNullOrBlank() || detectedColor.isBlank()) return false
        val rc = rcColor.uppercase()
        val det = detectedColor.uppercase()
        if (det == "SILVER/GREY" && (rc.contains("SILVER") || rc.contains("GREY") || rc.contains("GRAY"))) return false
        return !rc.contains(det) && !det.contains(rc)
    }
}

class RcLookupClient {
    private val executor = Executors.newCachedThreadPool()
    private val cache = ConcurrentHashMap<String, RcDetails>()
    private val lastFailureMs = ConcurrentHashMap<String, Long>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    fun getCached(plate: String): RcDetails? = cache[plate]

    fun clearCache() {
        cache.clear()
        lastFailureMs.clear()
        inFlight.clear()
    }

    fun fetchIfNeeded(
        plate: String,
        apiUrlTemplate: String,
        apiKey: String,
        apiHeaderName: String,
        usePost: Boolean,
        forceRefresh: Boolean = false,
        onResult: (String, RcDetails) -> Unit
    ) {
        if (!forceRefresh) {
            val existing = cache[plate]
            if (existing != null && existing.isSuccess) return
            val prevFail = lastFailureMs[plate] ?: 0L
            if (System.currentTimeMillis() - prevFail < 10_000L) return
        }

        if (!inFlight.add(plate)) return

        if (apiUrlTemplate.isBlank()) {
            val noApi = RcDetails(statusNote = "Owner info: Add RC API URL in Settings", isSuccess = false)
            inFlight.remove(plate)
            onResult(plate, noApi)
            return
        }

        executor.execute {
            val details = executeRequestSync(plate, apiUrlTemplate, apiKey, apiHeaderName, usePost)
            if (details.isSuccess) {
                cache[plate] = details
                lastFailureMs.remove(plate)
            } else {
                lastFailureMs[plate] = System.currentTimeMillis()
            }
            inFlight.remove(plate)
            onResult(plate, details)
        }
    }

    fun testConnection(
        testPlate: String,
        apiUrlTemplate: String,
        apiKey: String,
        apiHeaderName: String,
        usePost: Boolean,
        onResult: (RcDetails) -> Unit
    ) {
        executor.execute {
            val details = executeRequestSync(testPlate, apiUrlTemplate, apiKey, apiHeaderName, usePost)
            onResult(details)
        }
    }

    private fun executeRequestSync(
        plate: String,
        apiUrlTemplate: String,
        apiKey: String,
        apiHeaderName: String,
        usePost: Boolean
    ): RcDetails {
        var conn: HttpURLConnection? = null
        return try {
            val encoded = URLEncoder.encode(plate, "UTF-8")
            val finalUrl = if (apiUrlTemplate.contains("{PLATE}")) {
                apiUrlTemplate.replace("{PLATE}", encoded)
            } else if (!usePost) {
                val sep = if (apiUrlTemplate.contains("?")) "&" else "?"
                "${apiUrlTemplate}${sep}plate=$encoded"
            } else {
                apiUrlTemplate
            }

            val connection = (URL(finalUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = if (usePost) "POST" else "GET"
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "ALPR-Tactical-HUD/3.1")
                if (apiKey.isNotBlank()) {
                    val header = apiHeaderName.ifBlank { "x-api-key" }
                    setRequestProperty(header, apiKey)
                }
                if (usePost) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    val payload = JSONObject().apply {
                        put("plate", plate)
                        put("id_number", plate)
                        put("rc_number", plate)
                        put("reg_no", plate)
                    }.toString()
                    OutputStreamWriter(outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(payload)
                        writer.flush()
                    }
                }
            }
            conn = connection

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""

            if (code in 200..299 && body.isNotBlank()) {
                parseFlexibleJson(body)
            } else {
                RcDetails(statusNote = "RC API Error ($code)", isSuccess = false)
            }
        } catch (e: Exception) {
            val errKind = e.javaClass.simpleName
            RcDetails(statusNote = "RC Lookup Failed ($errKind)", isSuccess = false)
        } finally {
            conn?.disconnect()
        }
    }

    fun emitWebhookAsync(webhookUrl: String, jsonPayload: String) {
        if (webhookUrl.isBlank()) return
        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                val connection = (URL(webhookUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 6000
                    readTimeout = 6000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                conn = connection
                OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(jsonPayload)
                    writer.flush()
                }
                connection.responseCode
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }
    }

    private fun parseFlexibleJson(raw: String): RcDetails {
        return try {
            val root = JSONObject(raw)
            val owner = findFirstString(
                root,
                listOf("owner_name", "ownerName", "registered_owner", "owner", "rc_owner_name", "name")
            )
            val model = findFirstString(
                root,
                listOf("maker_model", "makerModel", "vehicle_model", "model", "rc_maker_model", "vehicle_class")
            )
            val fuel = findFirstString(
                root,
                listOf("fuel_type", "fuelType", "fuel", "rc_fuel_desc")
            )
            val color = findFirstString(
                root,
                listOf("color", "vehicle_color", "rc_color", "body_color")
            )
            if (owner != null || model != null) {
                RcDetails(
                    ownerName = owner,
                    model = model,
                    fuel = fuel,
                    rcColor = color,
                    isSuccess = true
                )
            } else {
                RcDetails(statusNote = "RC response received without owner field", isSuccess = false)
            }
        } catch (_: Exception) {
            RcDetails(statusNote = "Invalid RC API JSON", isSuccess = false)
        }
    }

    private fun findFirstString(obj: JSONObject, targetKeys: List<String>): String? {
        for (key in targetKeys) {
            val v = obj.optString(key, "").trim()
            if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) return v
        }
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            when (val child = obj.opt(k)) {
                is JSONObject -> findFirstString(child, targetKeys)?.let { return it }
                is JSONArray -> {
                    for (i in 0 until child.length()) {
                        val item = child.optJSONObject(i)
                        if (item != null) findFirstString(item, targetKeys)?.let { return it }
                    }
                }
            }
        }
        return null
    }
}
