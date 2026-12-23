package com.arnav.nook.transport

import com.arnav.nook.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Talks to an ntfy server (https://ntfy.sh by default, or your own). The relay only ever sees
 * base64 ciphertext on a random-looking topic; it cannot read, forge or reorder messages
 * undetected. "Firebase: no" stops ntfy.sh from forwarding anything to Google.
 */
class NtfyClient(private val settings: SettingsStore) {

    sealed class PublishResult {
        object Ok : PublishResult()
        class RetryLater(val seconds: Long, val reason: String) : PublishResult()
    }

    /** Which ntfy server to use. [quick] gives up fast, for one that has a fallback behind it. */
    class Server(val url: String, val token: String, val quick: Boolean = false)

    class Event(val id: String, val time: Long, val message: String)

    sealed class UploadResult {
        class Ok(val url: String) : UploadResult()
        class RetryLater(val seconds: Long, val reason: String) : UploadResult()
        class Failed(val reason: String) : UploadResult()
    }

    sealed class DownloadResult {
        class Ok(val bytes: ByteArray) : DownloadResult()
        /** The relay no longer has it (ntfy.sh keeps attachments for a few hours). */
        object Gone : DownloadResult()
        class RetryLater(val seconds: Long) : DownloadResult()
    }

    private val publishClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    // ntfy sends a keepalive every ~45 s, so a 2-minute silence means the connection is dead.
    private val streamClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .pingInterval(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // Photos can take a while on mobile data.
    private val mediaClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()

    // The laptop may well be off or asleep: find out quickly and let the public relay take over.
    private val quickPublishClient = publishClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()
    private val quickMediaClient = mediaClient.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .build()

    private val random = SecureRandom()

    /** The main relay: ntfy.sh unless changed in the hidden settings. */
    private fun main() = Server(settings.relayUrl.value, settings.relayToken.value)

    /** Your own relay, or null when none is set up. */
    fun laptop(): Server? = settings.laptop.value.takeIf { it.isSet }?.let { Server(it.url, it.token, quick = true) }

    private fun Request.Builder.auth(server: Server): Request.Builder {
        if (server.token.isNotBlank()) header("Authorization", "Bearer ${server.token}")
        return this
    }

    suspend fun publish(topic: String, body: String, server: Server = main()): PublishResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("${server.url}/$topic")
            .header("Firebase", "no")
            .header("Cache", "yes")
            .auth(server)
            .post(body.toRequestBody())
            .build()
        try {
            (if (server.quick) quickPublishClient else publishClient).newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> PublishResult.Ok
                    response.code == 429 -> {
                        val wait = response.header("Retry-After")?.toLongOrNull() ?: 60
                        PublishResult.RetryLater(wait.coerceIn(5, 3600), "Relay rate limit reached")
                    }
                    else -> PublishResult.RetryLater(30, "Relay error ${response.code}")
                }
            }
        } catch (e: IOException) {
            PublishResult.RetryLater(10, "No connection")
        }
    }

    /**
     * Uploads an already-encrypted file as an ntfy attachment on a throwaway topic and returns
     * its download address. The relay stores only ciphertext under a random name.
     */
    suspend fun uploadAttachment(bytes: ByteArray, server: Server = main()): UploadResult = withContext(Dispatchers.IO) {
        val topic = "nook_m_" + ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val request = Request.Builder()
            .url("${server.url}/$topic")
            .header("Firebase", "no")
            .header("Filename", "nook.bin")
            .auth(server)
            .put(bytes.toRequestBody("application/octet-stream".toMediaType()))
            .build()
        try {
            (if (server.quick) quickMediaClient else mediaClient).newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                when {
                    response.isSuccessful -> {
                        val url = try {
                            JSONObject(body).optJSONObject("attachment")?.optString("url").orEmpty()
                        } catch (e: Exception) {
                            ""
                        }
                        if (url.startsWith("https://")) UploadResult.Ok(url)
                        else UploadResult.Failed("This relay doesn't accept photos")
                    }
                    response.code == 413 -> UploadResult.Failed("Photo too large for the relay")
                    response.code == 429 -> {
                        val wait = response.header("Retry-After")?.toLongOrNull() ?: 60
                        UploadResult.RetryLater(wait.coerceIn(5, 3600), "Relay rate limit reached")
                    }
                    response.code == 400 || response.code == 403 ->
                        UploadResult.Failed("The relay refused the photo (${response.code})")
                    else -> UploadResult.RetryLater(30, "Relay error ${response.code}")
                }
            }
        } catch (e: IOException) {
            UploadResult.RetryLater(15, "No connection")
        }
    }

    suspend fun download(url: String): DownloadResult = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://")) return@withContext DownloadResult.Gone
        val builder = Request.Builder().url(url).get()
        // Each token goes only to the server it belongs to.
        val server = listOfNotNull(laptop(), main()).firstOrNull { url.startsWith(it.url + "/") }
        if (server != null) builder.auth(server)
        try {
            (if (server?.quick == true) quickMediaClient else mediaClient).newCall(builder.build()).execute().use { response ->
                when {
                    response.isSuccessful -> {
                        val body = response.body ?: return@use DownloadResult.RetryLater(30)
                        if (body.contentLength() > MAX_DOWNLOAD) return@use DownloadResult.Gone
                        val bytes = body.bytes()
                        if (bytes.size > MAX_DOWNLOAD) DownloadResult.Gone else DownloadResult.Ok(bytes)
                    }
                    response.code == 404 || response.code == 410 -> DownloadResult.Gone
                    response.code == 429 -> DownloadResult.RetryLater(60)
                    else -> DownloadResult.RetryLater(30)
                }
            }
        } catch (e: IOException) {
            DownloadResult.RetryLater(15)
        }
    }

    /**
     * Blocks while connected, calling [onOpen] once and [onEvent] for every message, in order.
     * Returns when the server closes the stream; throws IOException on network failure.
     * since = last handled event id, or "all" for everything the relay still holds (about 12 h).
     */
    suspend fun stream(
        topic: String,
        since: String,
        server: Server = main(),
        onOpen: () -> Unit,
        onEvent: suspend (Event) -> Unit,
    ) =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("${server.url}/$topic/json?since=$since")
                .auth(server)
                .get()
                .build()
            val call = streamClient.newCall(request)
            // Cancel the blocking socket read as soon as the coroutine is cancelled, not when it finishes.
            @OptIn(InternalCoroutinesApi::class)
            val handle = currentCoroutineContext()[Job]?.invokeOnCompletion(onCancelling = true) { call.cancel() }
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Relay returned ${response.code}")
                    val source = response.body?.source() ?: throw IOException("Empty response")
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        if (line.isBlank()) continue
                        val json = try { JSONObject(line) } catch (e: Exception) { continue }
                        when (json.optString("event")) {
                            "open" -> onOpen()
                            "message" -> onEvent(
                                Event(
                                    id = json.optString("id"),
                                    time = json.optLong("time"),
                                    message = json.optString("message"),
                                )
                            )
                        }
                    }
                }
            } finally {
                handle?.dispose()
            }
        }

    companion object {
        private const val MAX_DOWNLOAD = 25L * 1024 * 1024
    }
}
