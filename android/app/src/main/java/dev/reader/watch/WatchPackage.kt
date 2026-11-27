package dev.reader.watch

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Файл приложения для часов (.wp2app): заголовок 64 байта, образ, таблица перемещений.
 * Заголовок (little endian): "WP2A", abi, kind, abi_minor, имя[24], version@32, размер образа@36,
 * entry@40, число перемещений@44, crc32(образ + таблица)@48, crc32(первые 52 байта заголовка)@52.
 * Формат взят из src/wp2apps/package.py в cmf-watch-sdk; результат проверен его же разбором.
 *
 * Здесь в готовый photohd.wp2app записывается фото: в образе приложения лежит заготовка
 * "PHDTMPL0" + заполнитель ровно под размер фото, мы заменяем её фото и пересчитываем суммы.
 */
object WatchPackage {
    private const val HEADER = 64
    private val TPL_MAGIC = "PHDTMPL0".toByteArray(Charsets.US_ASCII)

    /** Есть ли в файле место под фото. */
    fun hasPhotoSlot(pkg: ByteArray): Boolean = runCatching { locate(pkg) }.isSuccess

    private fun locate(pkg: ByteArray): Triple<Int, Int, Int> {
        require(pkg.size >= HEADER && String(pkg, 0, 4, Charsets.US_ASCII) == "WP2A") { "Это не файл приложения .wp2app" }
        val bb = ByteBuffer.wrap(pkg).order(ByteOrder.LITTLE_ENDIAN)
        val size = bb.getInt(36)
        val count = bb.getInt(44)
        require(size > 0 && count >= 0 && HEADER.toLong() + size + 4L * count <= pkg.size) { "Файл повреждён" }
        val end = HEADER + size
        val at = indexOf(pkg, TPL_MAGIC, HEADER, end)
        require(at >= 0) { "В этом файле нет места под фото: нужен photohd.wp2app" }
        require(indexOf(pkg, TPL_MAGIC, at + 1, end) < 0) { "Заготовка под фото встречается дважды" }
        return Triple(size, count, at)
    }

    fun patch(template: ByteArray, name: String, version: Int, payload: ByteArray): ByteArray {
        val (size, count, at) = locate(template)
        require(at + payload.size <= HEADER + size) { "Фото не помещается в приложение" }
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        require(nameBytes.size in 1..23) { "Название: от 1 до 23 байт (латиницей короче)" }

        val out = template.copyOf()
        payload.copyInto(out, at)
        out.fill(0, 8, 32)
        nameBytes.copyInto(out, 8)
        val bb = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(32, version)
        val body = CRC32().apply { update(out, HEADER, size + 4 * count) }
        bb.putInt(48, body.value.toInt())
        val head = CRC32().apply { update(out, 0, 52) }
        bb.putInt(52, head.value.toInt())
        return out
    }

    private fun indexOf(hay: ByteArray, needle: ByteArray, from: Int, to: Int): Int {
        for (i in from..(to - needle.size)) {
            var same = true
            for (j in needle.indices) {
                if (hay[i + j] != needle[j]) {
                    same = false
                    break
                }
            }
            if (same) return i
        }
        return -1
    }
}
