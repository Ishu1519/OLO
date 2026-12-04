package com.qux.olo.core.oled

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A deterministic 128×64 monochrome framebuffer.
 *
 * The in-memory representation is a BooleanArray (row-major, 8,192 pixels). The
 * SSD1306 wire format is the exact 1,024-byte vertical page layout used by the
 * ESP-12 firmware: index = x + (y / 8) * 128, bit = y % 8.
 */
class OledFramebuffer(
    val width: Int = WIDTH,
    val height: Int = HEIGHT,
) {
    companion object {
        const val WIDTH = 128
        const val HEIGHT = 64
        const val FRAME_BYTES = 1024
        const val PIXEL_COUNT = WIDTH * HEIGHT

        /** Packs a row-major Boolean frame into the exact SSD1306 page layout. */
        fun pack(frame: BooleanArray): ByteArray {
            require(frame.size == PIXEL_COUNT) { "Expected $PIXEL_COUNT pixels, got ${frame.size}" }
            val out = ByteArray(FRAME_BYTES)
            var i = 0
            for (y in 0 until HEIGHT) {
                val page = (y / 8) * WIDTH
                val bit = 1 shl (y % 8)
                for (x in 0 until WIDTH) {
                    if (frame[i++]) out[x + page] = (out[x + page].toInt() or bit).toByte()
                }
            }
            return out
        }

        /** Unpacks an SSD1306 page buffer into a row-major Boolean frame. */
        fun unpack(bytes: ByteArray): BooleanArray {
            require(bytes.size >= FRAME_BYTES) { "Expected at least $FRAME_BYTES bytes, got ${bytes.size}" }
            val out = BooleanArray(PIXEL_COUNT)
            var i = 0
            for (y in 0 until HEIGHT) {
                val page = (y / 8) * WIDTH
                val bit = 1 shl (y % 8)
                for (x in 0 until WIDTH) {
                    out[i++] = (bytes[x + page].toInt() and bit) != 0
                }
            }
            return out
        }
    }

    val pixels = BooleanArray(width * height)

    fun clear() {
        pixels.fill(false)
    }

    fun setPixel(x: Int, y: Int, on: Boolean = true) {
        if (x in 0 until width && y in 0 until height) {
            pixels[y * width + x] = on
        }
    }

    fun getPixel(x: Int, y: Int): Boolean =
        if (x in 0 until width && y in 0 until height) pixels[y * width + x] else false

    fun togglePixel(x: Int, y: Int) {
        if (x in 0 until width && y in 0 until height) {
            val i = y * width + x
            pixels[i] = !pixels[i]
        }
    }

    fun drawLine(x0: Int, y0: Int, x1: Int, y1: Int, on: Boolean = true) {
        var x = x0
        var y = y0
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy
        while (true) {
            setPixel(x, y, on)
            if (x == x1 && y == y1) break
            val e2 = 2 * err
            if (e2 >= dy) {
                err += dy
                x += sx
            }
            if (e2 <= dx) {
                err += dx
                y += sy
            }
        }
    }

    fun drawRect(x: Int, y: Int, w: Int, h: Int, on: Boolean = true) {
        if (w <= 0 || h <= 0) return
        fillRect(x, y, w, 1, on)
        fillRect(x, y + h - 1, w, 1, on)
        fillRect(x, y, 1, h, on)
        fillRect(x + w - 1, y, 1, h, on)
    }

    fun fillRect(x: Int, y: Int, w: Int, h: Int, on: Boolean = true) {
        if (w <= 0 || h <= 0) return
        val x0 = max(0, x)
        val y0 = max(0, y)
        val x1 = min(width, x + w)
        val y1 = min(height, y + h)
        if (x0 >= x1 || y0 >= y1) return
        for (yy in y0 until y1) {
            val row = yy * width
            for (xx in x0 until x1) pixels[row + xx] = on
        }
    }

    fun drawCircle(cx: Int, cy: Int, radius: Int, on: Boolean = true, filled: Boolean = false) {
        if (radius <= 0) {
            setPixel(cx, cy, on)
            return
        }
        var x = radius
        var y = 0
        var err = 1 - radius
        while (x >= y) {
            if (filled) {
                fillRect(cx - x, cy + y, 2 * x + 1, 1, on)
                fillRect(cx - x, cy - y, 2 * x + 1, 1, on)
                fillRect(cx - y, cy + x, 2 * y + 1, 1, on)
                fillRect(cx - y, cy - x, 2 * y + 1, 1, on)
            } else {
                setPixel(cx + x, cy + y, on)
                setPixel(cx - x, cy + y, on)
                setPixel(cx + x, cy - y, on)
                setPixel(cx - x, cy - y, on)
                setPixel(cx + y, cy + x, on)
                setPixel(cx - y, cy + x, on)
                setPixel(cx + y, cy - x, on)
                setPixel(cx - y, cy - x, on)
            }
            y++
            if (err < 0) {
                err += 2 * y + 1
            } else {
                x--
                err += 2 * (y - x) + 1
            }
        }
    }

    /** Draws a row-major bitmap. Bit 0 of each row is the left-most pixel. */
    fun drawBitmap(x: Int, y: Int, w: Int, h: Int, rows: IntArray, on: Boolean = true) {
        for (row in 0 until h) {
            val bits = rows.getOrElse(row) { 0 }
            for (col in 0 until w) {
                if ((bits ushr col) and 1 != 0) setPixel(x + col, y + row, on)
            }
        }
    }

    fun drawPixels(x: Int, y: Int, w: Int, h: Int, data: BooleanArray, on: Boolean = true) {
        for (row in 0 until h) {
            for (col in 0 until w) {
                val i = row * w + col
                if (i in data.indices && data[i]) setPixel(x + col, y + row, on)
            }
        }
    }

    fun invertAll() {
        for (i in pixels.indices) pixels[i] = !pixels[i]
    }

    fun invertRect(x: Int, y: Int, w: Int, h: Int) {
        val x0 = max(0, x)
        val y0 = max(0, y)
        val x1 = min(width, x + w)
        val y1 = min(height, y + h)
        for (yy in y0 until y1) {
            for (xx in x0 until x1) togglePixel(xx, yy)
        }
    }

    /** Shifts every lit pixel, used for burn-in protection and slide transitions. */
    fun shiftPixels(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        val source = pixels.copyOf()
        pixels.fill(false)
        for (y in 0 until height) {
            val destY = y + dy
            if (destY !in 0 until height) continue
            for (x in 0 until width) {
                if (!source[y * width + x]) continue
                val destX = x + dx
                if (destX in 0 until width) pixels[destY * width + destX] = true
            }
        }
    }

    fun blit(source: OledFramebuffer, dx: Int = 0, dy: Int = 0) {
        for (y in 0 until source.height) {
            val ty = y + dy
            if (ty !in 0 until height) continue
            for (x in 0 until source.width) {
                if (!source.pixels[y * source.width + x]) continue
                val tx = x + dx
                if (tx in 0 until width) pixels[ty * width + tx] = true
            }
        }
    }

    fun or(other: OledFramebuffer) {
        for (i in pixels.indices) if (other.pixels[i]) pixels[i] = true
    }

    fun copy(): OledFramebuffer {
        val out = OledFramebuffer(width, height)
        pixels.copyInto(out.pixels)
        return out
    }

    fun litCount(): Int = pixels.count { it }

    /** Exact 1,024-byte SSD1306 page buffer. */
    fun toSsd1306Bytes(): ByteArray = pack(pixels)

    fun fromSsd1306Bytes(bytes: ByteArray) {
        val unpacked = unpack(bytes)
        unpacked.copyInto(pixels)
    }

    fun toBooleanArray(): BooleanArray = pixels.copyOf()
}
