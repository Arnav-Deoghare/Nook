package com.arnav.nook.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Drawable
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.LruCache
import com.arnav.nook.crypto.KeyVault
import com.arnav.nook.crypto.MediaCrypto
import com.arnav.nook.crypto.Primitives
import androidx.core.content.FileProvider
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Photos on this phone. Every file here is encrypted with that photo's own key (kept only in the
 * encrypted database), so the media folder never holds a readable picture. Decoded pictures exist
 * only in memory while on screen.
 */
class PhotoStore(private val context: Context) {

    class Prepared(val jpeg: ByteArray, val width: Int, val height: Int, val thumb: ByteArray)

    private val dir: File get() = File(context.noBackupFilesDir, "media").also { it.mkdirs() }

    private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /**
     * Reads a picked or captured photo and re-encodes it: at most 1600 px on the long side, JPEG.
     * Re-encoding drops all metadata, including the location the camera may have stored.
     */
    suspend fun prepare(uri: Uri): Prepared = withContext(Dispatchers.IO) {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val scale = MAX_EDGE.toFloat() / max(w, h)
            if (scale < 1f) {
                decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
            }
        }
        encode(bitmap)
    }

    /** Same as [prepare], for a photo taken with Nook's own camera (it never touched a file). */
    suspend fun prepare(photo: Bitmap): Prepared = withContext(Dispatchers.Default) {
        val scale = MAX_EDGE.toFloat() / max(photo.width, photo.height)
        val sized = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                photo,
                (photo.width * scale).roundToInt().coerceAtLeast(1),
                (photo.height * scale).roundToInt().coerceAtLeast(1),
                true,
            )
        } else {
            photo
        }
        val result = encode(sized)
        if (sized !== photo) sized.recycle()
        result
    }

    private fun encode(bitmap: Bitmap): Prepared {
        val jpeg = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            out.toByteArray()
        }
        val tScale = THUMB_EDGE.toFloat() / max(bitmap.width, bitmap.height)
        val small = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * tScale).roundToInt().coerceAtLeast(1),
            (bitmap.height * tScale).roundToInt().coerceAtLeast(1),
            true,
        )
        val thumb = ByteArrayOutputStream().use { out ->
            small.compress(Bitmap.CompressFormat.JPEG, 40, out)
            out.toByteArray()
        }
        val result = Prepared(jpeg, bitmap.width, bitmap.height, thumb)
        small.recycle()
        return result
    }

    /**
     * A sticker, GIF or image from the keyboard. GIFs, WebP and PNG are sent as they are, so
     * animation and transparency survive; anything else goes through the normal photo path.
     * Returns null if it can't be read or is too large for the relay.
     */
    suspend fun prepareKeyboardImage(uri: Uri, mime: String): Prepared? = withContext(Dispatchers.IO) {
        if (mime !in KEEP_AS_IS) return@withContext try { prepare(uri) } catch (e: Exception) { null }
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        } ?: return@withContext null
        if (bytes.size > ChatRepository.maxMediaBytes()) return@withContext null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        // No blurry placeholder: a sticker's transparent edges would turn black in a tiny JPEG.
        Prepared(bytes, bounds.outWidth, bounds.outHeight, ByteArray(0))
    }

    /**
     * A keyboard image ready to draw, animated if it's a GIF or animated WebP. Not cached:
     * an animation can't be shared between two places on screen.
     */
    suspend fun drawable(m: MessageEntity): Drawable? {
        val bytes = jpeg(m) ?: return null
        return withContext(Dispatchers.Default) {
            try {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes)))
            } catch (e: Exception) {
                null
            }
        }
    }

    // ---------------------------------------------------------------- chat wallpaper

    private val wallpaperFile: File get() = File(context.noBackupFilesDir, "wallpaper.jpg")

    /**
     * Saves a photo you picked as the chat background: shrunk to 1440 px and re-encoded, so no
     * camera metadata is kept. It stays in Nook's private storage, outside the media folder.
     */
    suspend fun saveWallpaper(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = WALLPAPER_EDGE.toFloat() / max(info.size.width, info.size.height)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (info.size.width * scale).roundToInt().coerceAtLeast(1),
                        (info.size.height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
            val tmp = File(context.noBackupFilesDir, "wallpaper.tmp")
            tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            bitmap.recycle()
            tmp.renameTo(wallpaperFile)
        } catch (e: Exception) {
            false
        }
    }

    suspend fun wallpaper(): Bitmap? = withContext(Dispatchers.IO) {
        val f = wallpaperFile
        if (f.exists()) BitmapFactory.decodeFile(f.path) else null
    }

    /** A wallpaper photo the other phone chose for the chat, after checking it really is an image. */
    suspend fun saveSharedWallpaper(jpeg: ByteArray): Boolean = withContext(Dispatchers.IO) {
        if (jpeg.size > 4 * 1024 * 1024) return@withContext false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return@withContext false
        writeAtomically(wallpaperFile, jpeg)
        true
    }

    fun deleteWallpaper() {
        wallpaperFile.delete()
    }

    // ---------------------------------------------------------------- profile photos

    /** Your profile photo, and theirs as their phone sent it. Private storage, never backed up by Android. */
    val myPhotoPath: File get() = File(context.noBackupFilesDir, "me.jpg")
    val peerPhotoPath: File get() = File(context.noBackupFilesDir, "peer.jpg")

    /**
     * Saves a picked photo as your profile photo: cropped to a centred square, 512 px, re-encoded
     * as JPEG so no camera metadata (like location) is kept.
     */
    suspend fun saveMyPhoto(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = (PROFILE_EDGE * 2).toFloat() / minOf(info.size.width, info.size.height)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (info.size.width * scale).roundToInt().coerceAtLeast(1),
                        (info.size.height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
            }
            val side = minOf(bitmap.width, bitmap.height)
            val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
            val sized = Bitmap.createScaledBitmap(square, PROFILE_EDGE, PROFILE_EDGE, true)
            val bytes = ByteArrayOutputStream().use { sized.compress(Bitmap.CompressFormat.JPEG, 85, it); it.toByteArray() }
            writeAtomically(myPhotoPath, bytes)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Their photo, after checking it really is a small image. */
    suspend fun savePeerPhoto(jpeg: ByteArray): Boolean = withContext(Dispatchers.IO) {
        if (jpeg.size > 2 * 1024 * 1024) return@withContext false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth !in 1..2048 || bounds.outHeight !in 1..2048) return@withContext false
        writeAtomically(peerPhotoPath, jpeg)
        true
    }

    suspend fun profileBitmap(file: File): Bitmap? = withContext(Dispatchers.IO) {
        if (file.exists()) BitmapFactory.decodeFile(file.path) else null
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        target.delete()
        tmp.renameTo(target)
    }

    /** Where the sealed media files live; the backup copies them as they are. */
    val mediaDir: File get() = dir

    /** Your own wallpaper photo, if you picked one. */
    val wallpaperPath: File get() = wallpaperFile

    fun newFileName(): String = java.util.UUID.randomUUID().toString() + ".bin"

    /** Writes an already-encrypted file. */
    suspend fun write(name: String, sealed: ByteArray) = withContext(Dispatchers.IO) {
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(sealed)
        tmp.renameTo(File(dir, name))
    }

    suspend fun readSealed(name: String): ByteArray? = withContext(Dispatchers.IO) {
        val f = File(dir, name)
        if (f.exists()) f.readBytes() else null
    }

    fun delete(name: String?) {
        if (name == null) return
        File(dir, name).delete()
        cache.evictAll()
    }

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
        deleteWallpaper()
        myPhotoPath.delete()
        peerPhotoPath.delete()
        cache.evictAll()
    }

    /** The photo decoded for display. [full] gives the whole 1600 px image, else a lighter one for the chat list. */
    suspend fun bitmap(m: MessageEntity, full: Boolean): Bitmap? {
        val cacheKey = m.id + if (full) ":f" else ":s"
        cache.get(cacheKey)?.let { return it }
        val jpeg = jpeg(m) ?: return null
        val bmp = withContext(Dispatchers.Default) {
            val opts = BitmapFactory.Options().apply { inSampleSize = if (full) 1 else 2 }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)
        } ?: return null
        // View-once photos are never kept in the cache.
        if (!m.viewOnce) cache.put(cacheKey, bmp)
        return bmp
    }

    /**
     * A sharp square-ish picture for the Media and files grid: about [GRID_EDGE] px, so a screenful
     * of them stays light. Videos get their first frame.
     */
    suspend fun gridBitmap(m: MessageEntity): Bitmap? {
        val cacheKey = m.id + ":g"
        cache.get(cacheKey)?.let { return it }
        if (m.viewOnce) return null
        val bytes = jpeg(m) ?: return null
        val bmp = withContext(Dispatchers.Default) {
            if (m.kind == MessageEntity.KIND_VIDEO) videoFrame(bytes) else gridDecode(bytes)
        } ?: return null
        cache.put(cacheKey, bmp)
        return bmp
    }

    private fun gridDecode(jpeg: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= GRID_EDGE) sample *= 2
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun videoFrame(video: ByteArray): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(object : MediaDataSource() {
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                    if (position >= video.size) return -1
                    val n = minOf(size.toLong(), video.size - position).toInt()
                    System.arraycopy(video, position.toInt(), buffer, offset, n)
                    return n
                }
                override fun getSize(): Long = video.size.toLong()
                override fun close() {}
            })
            val frame = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            val scale = GRID_EDGE.toFloat() / minOf(frame.width, frame.height)
            if (scale >= 1f) {
                frame
            } else {
                Bitmap.createScaledBitmap(
                    frame,
                    (frame.width * scale).roundToInt().coerceAtLeast(1),
                    (frame.height * scale).roundToInt().coerceAtLeast(1),
                    true,
                ).also { if (it !== frame) frame.recycle() }
            }
        } catch (e: Exception) {
            null
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    /**
     * The file name for media with this content. Identical photos and videos get the same name, so
     * they share one file on this phone instead of being stored again. The name comes from a keyed
     * hash (secret to this phone), so it says nothing about the picture to anyone reading the folder.
     */
    fun sharedName(plain: ByteArray): String =
        SHARED_PREFIX + Primitives.hex(Primitives.hmac(sharedKey, plain)).take(40) + ".bin"

    fun exists(name: String): Boolean = File(dir, name).exists()

    /** Every shared media file here, for clearing out ones no message uses any more. */
    fun sharedFiles(): List<String> =
        dir.listFiles()?.map { it.name }?.filter { it.startsWith(SHARED_PREFIX) && it.endsWith(".bin") } ?: emptyList()

    private val sharedKey: ByteArray by lazy {
        Primitives.sha256("nook/v1/shared-media".toByteArray() + KeyVault.databasePassphrase(context))
    }

    fun thumbBitmap(bytes: ByteArray?): Bitmap? =
        bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

    private suspend fun jpeg(m: MessageEntity): ByteArray? {
        val file = m.mediaFile ?: return null
        val key = m.mediaKey ?: return null
        val sealed = readSealed(file) ?: return null
        return withContext(Dispatchers.Default) { MediaCrypto.open(key, sealed) }
    }

    /** The decrypted bytes of any media, in memory only. */
    suspend fun plainBytes(m: MessageEntity): ByteArray? = jpeg(m)

    /**
     * Saves a readable copy outside Nook: photos to Pictures/Nook, videos to Movies/Nook, voice
     * notes and files to Download/Nook. Not allowed for view-once media. That copy is not encrypted.
     */
    suspend fun saveToPhone(m: MessageEntity): Boolean {
        if (m.viewOnce) return false
        val bytes = jpeg(m) ?: return false
        return writeToPhone(m.kind, displayName(m), mimeOf(m)) { it.write(bytes) }
    }

    /** Saves a photo just taken with Nook's camera to Pictures/Nook, before (or without) sending it. */
    suspend fun saveCaptured(photo: Bitmap): Boolean =
        writeToPhone(MessageEntity.KIND_PHOTO, "Nook_${stamp(System.currentTimeMillis())}.jpg", "image/jpeg") {
            check(photo.compress(Bitmap.CompressFormat.JPEG, 95, it))
        }

    /** Same for a video just recorded with Nook's camera: the recording itself, to Movies/Nook. */
    suspend fun saveCaptured(video: Uri): Boolean =
        writeToPhone(MessageEntity.KIND_VIDEO, "Nook_${stamp(System.currentTimeMillis())}.mp4", "video/mp4") { out ->
            checkNotNull(context.contentResolver.openInputStream(video)).use { it.copyTo(out) }
        }

    /** Adds a file to the phone's own gallery or downloads. If writing fails, nothing is left behind. */
    private suspend fun writeToPhone(kind: Int, name: String, mime: String, write: (OutputStream) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            var uri: Uri? = null
            try {
                val (collection, folder) = when (kind) {
                    MessageEntity.KIND_PHOTO -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "Pictures/Nook"
                    MessageEntity.KIND_VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "Movies/Nook"
                    else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to "Download/Nook"
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                uri = checkNotNull(resolver.insert(collection, values))
                checkNotNull(resolver.openOutputStream(uri)).use(write)
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } catch (e: Exception) {
                uri?.let { try { resolver.delete(it, null, null) } catch (_: Exception) {} }
                false
            }
        }

    /**
     * Puts a short-lived readable copy in Nook's private cache and returns a link another app can
     * open (to view a file, or to share). Copies are cleared the next time Nook starts.
     */
    suspend fun openableUri(m: MessageEntity): Uri? {
        if (m.viewOnce) return null
        val bytes = jpeg(m) ?: return null
        return withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "open").also { it.mkdirs() }
            val out = File(dir, displayName(m))
            out.writeBytes(bytes)
            FileProvider.getUriForFile(context, "${context.packageName}.files", out)
        }
    }

    /** Removes readable copies made for other apps (called when Nook starts). */
    fun clearOpenCopies() {
        File(context.cacheDir, "open").listFiles()?.forEach { it.delete() }
        File(context.cacheDir, "work").listFiles()?.forEach { it.delete() }
    }

    /** Private scratch folder for recording and video processing; wiped on start. */
    fun workFile(name: String): File = File(context.cacheDir, "work").also { it.mkdirs() }.let { File(it, name) }

    fun mimeOf(m: MessageEntity): String = m.mediaMime ?: when (m.kind) {
        MessageEntity.KIND_PHOTO -> "image/jpeg"
        MessageEntity.KIND_VIDEO -> "video/mp4"
        MessageEntity.KIND_VOICE -> "audio/mp4"
        else -> "application/octet-stream"
    }

    private fun stamp(at: Long): String =
        java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date(at))

    private fun displayName(m: MessageEntity): String {
        m.mediaName?.let { return it }
        val stamp = stamp(m.sentAt)
        return when (m.kind) {
            MessageEntity.KIND_PHOTO -> "Nook_$stamp." + when (m.mediaMime) {
                "image/gif" -> "gif"
                "image/webp" -> "webp"
                "image/png" -> "png"
                else -> "jpg"
            }
            MessageEntity.KIND_VIDEO -> "Nook_$stamp.mp4"
            MessageEntity.KIND_VOICE -> "Nook_voice_$stamp.m4a"
            else -> "Nook_$stamp.bin"
        }
    }

    companion object {
        private const val MAX_EDGE = 1600
        private const val THUMB_EDGE = 24
        private const val GRID_EDGE = 360
        const val SHARED_PREFIX = "c-"
        private const val WALLPAPER_EDGE = 1440
        private const val PROFILE_EDGE = 512

        /** Formats kept byte-for-byte when they come from the keyboard. */
        val KEEP_AS_IS = setOf("image/gif", "image/webp", "image/png")
    }
}

/**
 * The sticker panel's library: every sticker and GIF that either of you sends is kept here, so it
 * stays even after the message disappears. Each phone keeps its own. Files are sealed like other
 * media, under a key derived from the database key, so a backup restores them with everything else.
 * Removed ones are remembered by hash so they don't come back from the chat.
 */
class StickerStore(private val context: Context) {
    class Saved(val name: String, val mime: String, val savedAt: Long) {
        val isGif: Boolean get() = mime == "image/gif"
    }

    val dir: File get() = File(context.noBackupFilesDir, "stickers").also { it.mkdirs() }
    private val removedFile: File get() = File(dir, REMOVED)
    private val key: ByteArray by lazy {
        Primitives.sha256("nook/v1/stickers".toByteArray() + KeyVault.databasePassphrase(context))
    }
    private val lock = Mutex()
    private val imported = HashSet<String>()
    private val previews = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    private val _changes = MutableStateFlow(0)
    /** Goes up whenever a sticker is added or removed, so the panel reloads. */
    val changes: StateFlow<Int> = _changes

    /** All saved stickers and GIFs, most recently saved or sent first. */
    suspend fun list(): List<Saved> = withContext(Dispatchers.IO) {
        dir.listFiles()
            ?.mapNotNull { f ->
                val mime = EXT_MIME[f.name.substringAfterLast('.', "")]
                if (f.isFile && mime != null) Saved(f.name, mime, f.lastModified()) else null
            }
            ?.sortedByDescending { it.savedAt }
            ?: emptyList()
    }

    /** Saves a sticker or GIF unless it's already here or was removed. Returns true if it was new. */
    suspend fun add(plain: ByteArray, mime: String): Boolean {
        val added = save(plain, mime)
        if (added) _changes.value++
        return added
    }

    /** [add] without telling the panel, so a big import can do that once. [savedAt] sets its place in the panel. */
    private suspend fun save(plain: ByteArray, mime: String, savedAt: Long = 0): Boolean = withContext(Dispatchers.IO) {
        val ext = MIME_EXT[mime] ?: return@withContext false
        if (plain.isEmpty() || plain.size > MAX_BYTES) return@withContext false
        val hash = Primitives.hex(Primitives.sha256(plain)).take(32)
        lock.withLock {
            val target = File(dir, "$hash.$ext")
            if (target.exists() || hash in removed()) {
                false
            } else {
                val tmp = File(dir, "$hash.tmp")
                tmp.writeBytes(MediaCrypto.seal(key, plain))
                if (savedAt > 0) tmp.setLastModified(savedAt)
                tmp.renameTo(target)
            }
        }
    }

    /** What an import did: stickers saved, ones already here (or removed before), and files that couldn't be read. */
    class ImportResult(val added: Int, val skipped: Int, val failed: Int)

    private val _importing = MutableStateFlow<Int?>(null)
    /** How many files a running import has gone through, or null when none is running. */
    val importing: StateFlow<Int?> = _importing

    /**
     * Copies every WebP sticker in a folder you picked (WhatsApp's sticker folder) into the panel,
     * subfolders included. Each keeps its file date, so newer ones come first. Nothing in the
     * folder is changed. Returns null if the folder can't be read or an import is already running.
     */
    suspend fun importFolder(tree: Uri): ImportResult? = withContext(Dispatchers.IO) {
        if (!_importing.compareAndSet(null, 0)) return@withContext null
        try {
            var added = 0
            var skipped = 0
            var failed = 0
            for ((uri, modified) in webpFiles(tree)) {
                val bytes = try {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } catch (e: Exception) {
                    null
                }
                when {
                    bytes == null || !isWebp(bytes) || bytes.size > MAX_BYTES -> failed++
                    save(bytes, "image/webp", modified) -> added++
                    else -> skipped++
                }
                _importing.value = added + skipped + failed
            }
            if (added > 0) _changes.value++
            ImportResult(added, skipped, failed)
        } catch (e: Exception) {
            _changes.value++ // some may have been saved before it stopped
            null
        } finally {
            _importing.value = null
        }
    }

    /** The .webp files under a picked folder, with their dates. Hidden folders (statuses) are left alone. */
    private fun webpFiles(tree: Uri): List<Pair<Uri, Long>> {
        val found = ArrayList<Pair<Uri, Long>>()
        val folders = ArrayDeque(listOf(DocumentsContract.getTreeDocumentId(tree)))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        while (folders.isNotEmpty()) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folders.removeFirst())
            context.contentResolver.query(children, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    when {
                        name.startsWith(".") -> Unit
                        c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR -> folders.addLast(id)
                        name.endsWith(".webp", ignoreCase = true) ->
                            found.add(DocumentsContract.buildDocumentUriUsingTree(tree, id) to c.getLong(3))
                    }
                }
            }
        }
        return found
    }

    private fun isWebp(b: ByteArray): Boolean =
        b.size > 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP"

    /** Saves the stickers and GIFs among these chat messages that aren't saved yet. */
    suspend fun importFrom(messages: List<MessageEntity>, photos: PhotoStore) {
        for (m in messages) {
            if (m.id in imported) continue
            val mime = m.mediaMime ?: continue
            val bytes = try { photos.plainBytes(m) } catch (e: Exception) { null } ?: continue // not downloaded yet; try again next time
            add(bytes, mime)
            imported.add(m.id)
        }
    }

    /** The decrypted sticker, in memory only. */
    suspend fun read(s: Saved): ByteArray? = withContext(Dispatchers.IO) {
        val f = File(dir, s.name)
        if (!f.exists()) return@withContext null
        try { MediaCrypto.open(key, f.readBytes()) } catch (e: Exception) { null }
    }

    /** Writes a readable copy to Nook's private cache so it can go through the normal sending path. */
    suspend fun copyForSending(s: Saved, out: File): File? {
        val bytes = read(s) ?: return null
        return withContext(Dispatchers.IO) {
            out.writeBytes(bytes)
            // Sending one moves it to the front of the panel.
            File(dir, s.name).setLastModified(System.currentTimeMillis())
            _changes.value++
            out
        }
    }

    /** A small still picture for the panel's grid (the first frame of a GIF). */
    suspend fun preview(s: Saved): Bitmap? {
        previews.get(s.name)?.let { return it }
        val bytes = read(s) ?: return null
        val bmp = withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PREVIEW_PX) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        previews.put(s.name, bmp)
        return bmp
    }

    /** Takes these (by [Saved.name]) out of the panel for good, even if they're still in the chat. */
    suspend fun remove(names: Set<String>) = withContext(Dispatchers.IO) {
        lock.withLock {
            removedFile.appendText(names.joinToString("") { it.substringBeforeLast('.') + "\n" })
            names.forEach { File(dir, it).delete() }
            writeUses(readUses().filter { it.first !in names })
        }
        names.forEach { previews.remove(it) }
        _changes.value++
    }

    /** What the panel shows. [others] holds the stickers that aren't in [recent] or [mostUsed]. */
    class Sections(val recent: List<Saved>, val mostUsed: List<Saved>, val others: List<Saved>, val gifs: List<Saved>) {
        val noStickers: Boolean get() = recent.isEmpty() && mostUsed.isEmpty() && others.isEmpty()
    }

    suspend fun sections(): Sections {
        val (gifs, stickers) = list().partition { it.isGif }
        val uses = withContext(Dispatchers.IO) { lock.withLock { readUses() } }
        val byName = stickers.associateBy { it.name }
        val recent = uses.sortedByDescending { it.second }.map { it.first }.distinct()
            .mapNotNull { byName[it] }.take(RECENT_COUNT)
        val since = System.currentTimeMillis() - MOST_USED_MS
        // Sent once isn't "most used": those would only repeat the recent ones.
        val mostUsed = uses.filter { it.second >= since }.groupBy { it.first }
            .filter { it.value.size > 1 && it.key in byName }
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, List<Pair<String, Long>>>> { it.value.size }.thenByDescending { e -> e.value.maxOf { it.second } })
            .take(MOST_USED_COUNT)
            .mapNotNull { byName[it.key] }
        val above = (recent + mostUsed).mapTo(HashSet()) { it.name }
        return Sections(recent, mostUsed, stickers.filter { it.name !in above }, gifs)
    }

    /** Notes that you just sent this sticker, for the recent and most used parts of the panel. */
    suspend fun markUsed(plain: ByteArray, mime: String) = withContext(Dispatchers.IO) {
        val ext = MIME_EXT[mime] ?: return@withContext
        val name = Primitives.hex(Primitives.sha256(plain)).take(32) + "." + ext
        val now = System.currentTimeMillis()
        lock.withLock {
            val uses = readUses() + (name to now)
            // Older sends only matter as each sticker's last one.
            val last = uses.groupBy { it.first }.mapValues { e -> e.value.maxOf { it.second } }
            writeUses(uses.filter { it.second >= now - MOST_USED_MS || it.second == last[it.first] })
        }
        _changes.value++
    }

    /** (file name, time sent) pairs. Sealed like the stickers, and in the backup with them. Call under [lock]. */
    private fun readUses(): List<Pair<String, Long>> = try {
        val f = File(dir, USES)
        if (!f.exists()) emptyList()
        else MediaCrypto.open(key, f.readBytes())!!.decodeToString().lines().mapNotNull { line ->
            val time = line.substringAfter(' ', "").toLongOrNull()
            if (time == null) null else line.substringBefore(' ') to time
        }
    } catch (e: Exception) {
        emptyList()
    }

    private fun writeUses(uses: List<Pair<String, Long>>) {
        val tmp = File(dir, "$USES.tmp")
        tmp.writeBytes(MediaCrypto.seal(key, uses.joinToString("\n") { "${it.first} ${it.second}" }.toByteArray()))
        tmp.renameTo(File(dir, USES))
    }

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
        previews.evictAll()
        imported.clear()
        _changes.value++
    }

    private fun removed(): Set<String> =
        if (removedFile.exists()) removedFile.readLines().filter { it.isNotBlank() }.toSet() else emptySet()

    companion object {
        const val REMOVED = "removed.txt"
        private const val USES = "used.bin"
        const val RECENT_COUNT = 6
        private const val MOST_USED_COUNT = 8
        private const val MOST_USED_MS = 30L * 24 * 60 * 60 * 1000
        /** Where WhatsApp keeps stickers from your chats; the folder picker opens here if it can. */
        val WHATSAPP_FOLDER: Uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers",
        )
        private const val MAX_BYTES = 15_000_000
        private const val PREVIEW_PX = 160
        private val MIME_EXT = mapOf("image/gif" to "gif", "image/webp" to "webp", "image/png" to "png")
        private val EXT_MIME = MIME_EXT.entries.associate { (k, v) -> v to k }
    }
}

/**
 * Sticker and GIF search on KLIPY (api.klipy.com). Only the sender's phone talks to KLIPY: it
 * downloads what was picked and sends it encrypted like any sticker, so the other phone never
 * contacts KLIPY. Nothing is asked for until the person searches (no trending calls), which keeps
 * a test key inside its 100 requests an hour.
 */
object Klipy {
    /** One search result. [full] and [small] are the picture to send, [preview] the grid's thumbnail. */
    class Found(val id: String, val preview: String, val full: String, val small: String, val mime: String)

    val enabled: Boolean get() = com.arnav.nook.BuildConfig.KLIPY_KEY.isNotBlank()

    private val client by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    private val previews = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** One API request. Throws if KLIPY can't be reached or says no (bad key, quota used up). */
    suspend fun search(query: String, gifs: Boolean): List<Found> = withContext(Dispatchers.IO) {
        val url = okhttp3.HttpUrl.Builder()
            .scheme("https").host("api.klipy.com")
            .addPathSegments("api/v1")
            .addPathSegment(com.arnav.nook.BuildConfig.KLIPY_KEY)
            .addPathSegment(if (gifs) "gifs" else "stickers")
            .addPathSegment("search")
            .addQueryParameter("q", query)
            .addQueryParameter("per_page", "24")
            .build()
        client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("KLIPY answered ${r.code}")
            parse(r.body?.string() ?: "", gifs)
        }
    }

    /** GIFs are sent as GIFs; stickers as WebP, which keeps their see-through edges and animation. */
    fun parse(json: String, gifs: Boolean): List<Found> {
        val items = org.json.JSONObject(json).optJSONObject("data")?.optJSONArray("data") ?: return emptyList()
        val ext = if (gifs) "gif" else "webp"
        return (0 until items.length()).mapNotNull { i ->
            val o = items.optJSONObject(i) ?: return@mapNotNull null
            if (o.optString("type") == "ad") return@mapNotNull null
            val file = o.optJSONObject("file") ?: return@mapNotNull null
            fun url(size: String, format: String) =
                file.optJSONObject(size)?.optJSONObject(format)?.optString("url")?.takeIf { it.startsWith("https://") }
            val full = url("md", ext) ?: url("sm", ext) ?: return@mapNotNull null
            Found(
                id = o.optString("slug").ifBlank { full },
                preview = url("xs", "webp") ?: url("sm", "webp") ?: url("xs", ext) ?: full,
                full = full,
                small = url("sm", ext) ?: full,
                mime = "image/$ext",
            )
        }
    }

    /** The grid's still thumbnail (first frame), kept in memory only. */
    suspend fun preview(f: Found): Bitmap? {
        previews.get(f.preview)?.let { return it }
        val bytes = fetch(f.preview, 2L * 1024 * 1024) ?: return null
        val bmp = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } ?: return null
        previews.put(f.preview, bmp)
        return bmp
    }

    /** Downloads the picture to send into [out]; falls back to the smaller size if the bigger one is too large. */
    suspend fun download(f: Found, out: File, maxBytes: Long): Boolean {
        val bytes = fetch(f.full, maxBytes) ?: fetch(f.small, maxBytes) ?: return false
        withContext(Dispatchers.IO) { out.writeBytes(bytes) }
        return true
    }

    private suspend fun fetch(url: String, maxBytes: Long): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
                val body = r.body
                if (!r.isSuccessful || body == null || body.contentLength() > maxBytes) return@runCatching null
                body.bytes().takeIf { it.size <= maxBytes }
            }
        }.getOrNull()
    }
}
