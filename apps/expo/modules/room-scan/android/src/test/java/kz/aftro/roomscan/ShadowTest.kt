package kz.aftro.roomscan

import kotlin.math.abs

fun main() {
  val w = 96
  val h = 64
  val shadow = WallPaintShadow(w, h)
  val mask = ByteArray(w*h) { if (it % w < 80) -1 else 0 }
  mask.copyInto(shadow.mask)
  fun fill(source: (Int) -> Int) {
    for (i in mask.indices) shadow.luma[i] = source(i % w)
    shadow.process()
  }
  // JVM reference for denseColor at density=1; actual GLSL needs a device.
  fun dense(light: Float, tint: Float, detail: Float, x: Int): Float {
    val illumination = (shadow.map[x].toInt() and 255) / 128f
    return (tint * illumination * (1f + detail * (light - .5f) * .6f)).coerceIn(0f, 1f)
  }
  for (l in listOf(25, 128, 235)) {
    fill { if (it < 80) l else 0 }
    for (tint in listOf(.2f, .6f, .9f)) {
      check(dense(l/255f, tint, 0f, 79) == tint)
      check(abs(dense(l/255f, tint, .15f, 79) - tint) < .05f)
    }
  }
  fill { if (it < 20) 80 else 160 }
  check(dense(.3f, .8f, 0f, 10) < dense(.6f, .8f, 0f, 50))
  println("PASS dense color and masked shadows")
}
