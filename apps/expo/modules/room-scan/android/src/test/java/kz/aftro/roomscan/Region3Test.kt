package kz.aftro.roomscan

import java.nio.ByteBuffer
import kotlin.random.Random

fun main() {
  val w = 96
  val h = 64
  val region = WallPaintRegion(w,h)
  val noise = Random(55)
  val pixels = IntArray(w*h) { if (it%w < 48) 180 else 60 }
  fun frame(dx: Int = 0, dy: Int = 0): ByteBuffer {
    val data = ByteBuffer.allocate(w*h*4)
    for (y in 0 until h) for (x in 0 until w) {
      val v = pixels[((y-dy+h)%h)*w + (x-dx+w)%w].toByte()
      data.put(v).put(v).put(v).put(255.toByte())
    }
    return data
  }
  region.add(13,14)
  region.add(34,30)
  val still = frame()
  repeat(12) { region.process(still) }
  check(region.modelCount == 1)
  check(region.mask.indices.none { it%w >= 48 && region.mask[it].toInt() != 0 })
  region.add(71,40)
  region.process(still)
  check(region.modelCount == 2)
  println("PASS merged models and boundary")
  region.reset()
  for (i in pixels.indices) pixels[i] += noise.nextInt(-4,5)
  region.add(13,14)
  val textured = frame()
  repeat(12) { region.process(textured) }
  region.process(frame(4,-3))
  check(region.shiftX == 4 && region.shiftY == -3)
  check((region.mask[30*w+49].toInt() and 255) > 220)
  println("PASS translated mask")
}
