package kz.aftro.roomscan

import java.nio.ByteBuffer

fun main() {
  val w = 96
  val h = 80
  fun analyze(name: String, tilt: Float = 0f, pixel: (Int, Int) -> Int): WallPaintRegion {
    val image = ByteBuffer.allocateDirect(w*h*4)
    for (y in 0 until h) for (x in 0 until w) {
      val v = pixel(x,y).toByte()
      image.put(v).put(v).put(v).put(255.toByte())
    }
    val region = WallPaintRegion(w,h)
    region.tiltDown = tilt
    region.add(w/2, 3*h/4)
    repeat(10) { region.process(image) }
    check((w*h/2 until w*h).count { region.mask[it].toInt() != 0 } > .95*w*h/2) { name }
    return region
  }
  for (tilt in listOf(0f, 1f)) {
    // ±10 gray values are below the original Lab step threshold. Alternating
    // samples cancel under Sobel. The local variance must stop the flood.
    val region = analyze("textured floor", tilt) { x,y ->
      if (y >= h/2) 170 else if (x%2 == 0) 160 else 180
    }
    check((0 until w*h/2).none { region.mask[it].toInt() != 0 })
    val small = WallPaintRegion(w/2,h/2)
    small.inherit(region)
    check(small.seedCount == 1)
    check(small.mask.last().toInt() != 0 && small.mask.first().toInt() == 0)
  }
  println("PASS similar-mean textured floor and resampling")
  val noisy = analyze("seed texture") { x,_ -> if (x%2 == 0) 164 else 176 }
  check(noisy.areaPercent > 98f)
  val wall = analyze("isolated defect") { x,y ->
    when {
      y < h/2 -> 75
      x == 20 && y == 51 -> 182
      x in 65..69 && y in 50..56 -> 30
      else -> 170
    }
  }
  check((wall.mask[51*w+20].toInt() and 255) > 240)
  check(wall.mask[54*w+65].toInt() == 0)
  check((wall.mask[54*w+64].toInt() and 255) > 140)
  check((0 until w*h/2).none { wall.mask[it].toInt() != 0 })
  println("PASS adaptive seed texture, hole closure and color-limited edge growth")
}
