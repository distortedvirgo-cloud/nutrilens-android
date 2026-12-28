package com.nutrilens.app.data

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Файлы передаются потоком. Пути из архива никогда не используются как пути назначения. */
internal object BackupArchive {
    private const val MANIFEST = "nutrilens.json"
    private const val MAX_JSON = 32 * 1024 * 1024
    private const val MAX_IMAGE = 64 * 1024 * 1024
    private val mediaName = Regex("media/[0-9]+[.]jpg")

    fun write(data: BackupData, filesDir: File, output: OutputStream) {
        val sources = linkedMapOf<File, String>()
        val allowed = listOf("photos", "chat_images", "recipes").map { File(filesDir, it).canonicalFile }
        val manifest = data.mapFiles { path ->
            val file = File(path).canonicalFile
            // Старые версии могли оставить в БД ссылку на уже удалённое фото.
            if (!file.isFile || allowed.none { file.toPath().startsWith(it.toPath()) }) null
            else sources.getOrPut(file) { "media/${sources.size}.jpg" }
        }
        val bytes = BackupCodec.encode(manifest).toByteArray()
        require(bytes.size <= MAX_JSON) { "Слишком большой объём текстовых данных" }
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(bytes)
            zip.closeEntry()
            // JPEG уже сжаты. Повторное сжатие только расходует батарею.
            zip.setLevel(0)
            for ((file, name) in sources) {
                val size = file.length()
                require(size in 1..MAX_IMAGE.toLong()) { "Не удалось прочитать фотографию" }
                zip.putNextEntry(ZipEntry(name))
                file.inputStream().use { check(it.copyTo(zip) == size) }
                zip.closeEntry()
            }
        }
    }

    private fun ZipFile.readChecked(entry: ZipEntry, output: OutputStream, limit: Int) {
        require(entry.size in 1..limit.toLong())
        CheckedInputStream(getInputStream(entry), CRC32()).use { input ->
            input.copyLimited(output, limit.toLong())
            require(input.checksum.value == entry.crc) { "Повреждён файл в архиве" }
        }
    }

    fun InputStream.copyLimited(output: OutputStream, limit: Long) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            total += read
            require(total <= limit) { "Файл слишком большой" }
            output.write(buffer, 0, read)
        }
    }

    fun read(file: File, staging: File): BackupData {
        val zip = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
        if (!zip) {
            require(file.length() in 1..MAX_JSON.toLong()) { "Некорректный размер JSON" }
            val imported = mutableSetOf<String>()
            val data = BackupCodec.decode(file.readText()) { encoded ->
                val bytes = Base64.getMimeDecoder().decode(encoded.substringAfter("base64,"))
                require(bytes.isNotEmpty())
                val image = File(staging, "${UUID.randomUUID()}.jpg")
                image.writeBytes(bytes)
                imported += image.absolutePath
                image.absolutePath
            }
            // Старый JSON мог содержать абсолютные пути с другого устройства.
            return data.mapFiles { it.takeIf(imported::contains) }
        }
        return ZipFile(file).use { archive ->
            val entry = requireNotNull(archive.getEntry(MANIFEST)) { "В архиве отсутствует дневник NutriLens" }
            val bytes = java.io.ByteArrayOutputStream()
            archive.readChecked(entry, bytes, MAX_JSON)
            val snapshot = BackupCodec.decode(bytes.toString("UTF-8"))
            val unpacked = mutableMapOf<String, String>()
            snapshot.mapFiles { relative ->
                require(mediaName.matches(relative)) { "Неверная ссылка на фотографию" }
                unpacked.getOrPut(relative) {
                    val media = requireNotNull(archive.getEntry(relative)) { "В архиве отсутствует фотография" }
                    val image = File(staging, "${UUID.randomUUID()}.jpg")
                    require(media.size <= staging.usableSpace - 16L * 1024 * 1024) { "Недостаточно места для восстановления" }
                    image.outputStream().use { archive.readChecked(media, it, MAX_IMAGE) }
                    image.absolutePath
                }
            }
        }
    }
}
