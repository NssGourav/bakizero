package dev.bakizero.app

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

/** Sends only what one request needs: the recording or sentence, and first names. Never balances or history. */
class Server(private val base: String) {
    suspend fun listen(wav: ByteArray, roommates: List<String>): Reading {
        val edge = "bakizero-${UUID.randomUUID()}"
        val names = JsonArray(roommates.map(::JsonPrimitive)).toString()
        val head = "--$edge\r\nContent-Disposition: form-data; name=\"roommates\"\r\n\r\n$names\r\n" +
            "--$edge\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n"
        val body = head.toByteArray() + wav + "\r\n--$edge--\r\n".toByteArray()
        return Reading.parse(post("/v1/listen", "multipart/form-data; boundary=$edge", body).decodeToString())
    }

    suspend fun understand(text: String, roommates: List<String>): Reading {
        val body = buildJsonObject { put("text", text); putJsonArray("roommates") { roommates.forEach { add(it) } } }
        return Reading.parse(post("/v1/understand", JSON, body.toString().toByteArray()).decodeToString())
    }

    suspend fun say(text: String, hindi: Boolean): ByteArray {
        val body = buildJsonObject { put("text", text); put("language", if (hindi) "hi-IN" else "en-IN") }
        return post("/v1/say", JSON, body.toString().toByteArray())
    }

    private suspend fun post(path: String, type: String, body: ByteArray): ByteArray = withContext(Dispatchers.IO) {
        val connection = URL(base + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8_000
            connection.readTimeout = 70_000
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
