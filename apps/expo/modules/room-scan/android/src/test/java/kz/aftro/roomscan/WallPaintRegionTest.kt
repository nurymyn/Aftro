package kz.aftro.roomscan

import java.nio.ByteBuffer
import kotlin.random.Random

// Standalone JVM tests, runnable with the Kotlin compiler bundled with Gradle.
fun main() {
  val w = 96
  val h = 64
  fun test(name: String, split: Boolean = false, pixel: (Int, Int) -> Int) {
    val image = ByteBuffer.allocate(w * h * 4)
    for (y in 0 until h) for (x in 0 until w) {
      val rgb = pixel(x, y)
      image.put((rgb shr 16).toByte()).put((rgb shr 8).toByte())
        .put(rgb.toByte()).put(255.toByte())
    }
    val region = WallPaintRegion(w, h)
    region.add(w / 2, h / 4)
    region.process(image)
    check(region.areaPercent in 1f..41f)
    repeat(12) { region.process(image) }
    val start = if (split) w * h / 2 else w * h
    check((0 until start).count { region.mask[it] != 0.toByte() } >= start * .95) { name }
    if (split) {
      check((start until w * h).all { region.mask[it] == 0.toByte() }) { "Leak: $name" }
      region.add(w / 2, 3 * h / 4)
      repeat(12) { region.process(image) }
      check(region.areaPercent > 95f)
    }
    region.reset()
    region.process(image)
    check(region.seedCount == 0 && region.mask.all { it == 0.toByte() })
    println("PASS $name")
  }
  test("uniform") { _, _ -> 0xbcbcbc }
  test("gradient") { x, _ -> (145 + x * 65 / w) * 0x010101 }
  test("floor", true) { _, y -> if (y < h/2) 0xcccccc else 0x825526 }
  test("similar lightness", true) { _, y -> if (y < h/2) 0x999999 else 0xcd8755 }
  val random = Random(55)
  test("noise", true) { _, y ->
    (if (y < h/2) 0xbcbcbc else 0x705028) + random.nextInt(-4, 5) * 0x010101
  }
}
