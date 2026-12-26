package dev.bakizero.app

import dev.bakizero.ledger.FoundPayments
import dev.bakizero.ledger.Reading
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** A message from the server that can be shown as it is. */
class ServerException(message: String) : IOException(message)

/**
 * Sends only what one request needs: the recording or sentence, first names, and the open bill titles while asking about a payment.
 * A screenshot or statement is sent only when the user shares it. Balances and history are never sent.
 */
class Server(private val base: String) {
    /** [bills] and [askedInHindi] are given only while asking about one payment. */
    suspend fun listen(wav: ByteArray, roommates: List<String>, bills: List<String>? = null, askedInHindi: Boolean? = null): Reading {
        val fields = listOfNotNull("roommates" to roommates.asJson(), bills?.let { "bills" to it.asJson() }, askedInHindi?.let { "language" to code(it) }).toMap()
        return Reading.parse(upload("/v1/listen", fields, "audio", "speech.wav", wav).decodeToString())
    }

    suspend fun payments(file: ByteArray): FoundPayments =
        FoundPayments.parse(upload("/v1/payments", emptyMap(), "file", "payment", file, waitMs = 110_000).decodeToString())

    private fun code(hindi: Boolean) = if (hindi) "hi-IN" else "en-IN"

    private fun List<String>.asJson() = JsonArray(map(::JsonPrimitive)).toString()

    private suspend fun upload(path: String, fields: Map<String, String>, name: String, filename: String, file: ByteArray, waitMs: Int = 70_000): ByteArray {
        val edge = "bakizero-${UUID.randomUUID()}"
        val head = fields.map { (key, value) -> "--$edge\r\nContent-Disposition: form-data; name=\"$key\"\r\n\r\n$value\r\n" }.joinToString("") +
            "--$edge\r\nContent-Disposition: form-data; name=\"$name\"; filename=\"$filename\"\r\nContent-Type: application/octet-stream\r\n\r\n"
        return post(path, "multipart/form-data; boundary=$edge", head.toByteArray() + file + "\r\n--$edge--\r\n".toByteArray(), waitMs)
    }

    suspend fun understand(text: String, roommates: List<String>): Reading {
        val body = buildJsonObject { put("text", text); putJsonArray("roommates") { roommates.forEach { add(it) } } }
        return Reading.parse(post("/v1/understand", JSON, body.toString().toByteArray()).decodeToString())
    }

    suspend fun say(text: String, hindi: Boolean): ByteArray {
        val body = buildJsonObject { put("text", text); put("language", code(hindi)) }
        return post("/v1/say", JSON, body.toString().toByteArray())
    }

    private suspend fun post(path: String, type: String, body: ByteArray, waitMs: Int = 70_000): ByteArray = withContext(Dispatchers.IO) {
        val connection = URL(base + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8_000
            connection.readTimeout = waitMs
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", type)
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            if (connection.responseCode == 200) return@withContext connection.inputStream.use { it.readBytes() }
            val error = connection.errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
            val message = runCatching { (Json.parseToJsonElement(error) as JsonObject)["error"]?.jsonPrimitive?.content }.getOrNull()
            throw ServerException(message ?: "Something went wrong. Please try again.")
        } finally {
            connection.disconnect()
        }
    }

    private companion object { const val JSON = "application/json" }
}
