package kz.aftro.roomscan

import kotlin.math.abs
import kotlin.math.sqrt

private fun near(actual: Float, expected: Float) {
  check(abs(actual - expected) < .0001f) { "$actual != $expected" }
}

// CPU reference for the fragment shader, using the actual column-major GL uniform.
private fun WallPaintProjection.floorHit(
  x: Float, y: Float, height: Float = 1.4f, scale: Float = 1f
): Pair<Float, Float>? {
  fun ray(i: Int) = rays[i] * x + rays[i + 3] * y + rays[i + 6]
  val down = -ray(2)
  if (down <= .06f) return null
  return ray(0) * height / (down * scale) to ray(1) * height / (down * scale)
}

fun main() {
  val p = WallPaintProjection(1280, 720, 8f, 6f, 4f)
  val flat = floatArrayOf(1f,0f,0f, 0f,1f,0f, 0f,0f,1f)
  val right = listOf(1f to 0f, 0f to -1f, -1f to 0f, 0f to 1f)
  for (sensor in listOf(90, 270)) {
    p.configure(WallPaintGeometry(1280,720,720,1280,sensor,0), 0)
    p.update(flat, false)
    p.update(flat, true)
    for (turn in 0..3) {
      val display = turn * 90
      val portrait = turn % 2 == 0
      val w = if (portrait) 720 else 1280
      val h = if (portrait) 1280 else 720
      p.configure(WallPaintGeometry(1280,720,w,h,sensor,display), display)
      p.update(flat, true)
      val (east, north) = right[turn]
      val side = checkNotNull(p.floorHit(1f, 0f, 1f))
      val top = checkNotNull(p.floorHit(0f, 1f, 1f))
      near(side.first, east * w / 1280f)
      near(side.second, north * w / 1280f)
      near(top.first, -north * h / 1280f)
      near(top.second, east * h / 1280f)
      near(if (portrait) p.fovY else p.fovX, 90f)
    }
  }
  p.configure(WallPaintGeometry(1280,720,540,1280,90,0), 0)
  p.update(flat, false)
  near(checkNotNull(p.floorHit(1f, 0f, 1f)).first, 540f / 1280)
  val s = sqrt(.5f)
  val north45 = floatArrayOf(1f,0f,0f, 0f,s,-s, 0f,s,s)
  p.update(north45, true)
  near(checkNotNull(p.floorHit(0f,0f)).second, 1.4f)
  near(checkNotNull(p.floorHit(0f,0f,1.2f)).second / 1.2f, 1f)
  near(checkNotNull(p.floorHit(0f,0f,1.2f,2f)).second / 1.2f, .5f)
  val oneWidth = .19f * s / (540f / 1280f)
  near(checkNotNull(p.floorHit(oneWidth,0f,1f)).first / .19f, 1f)
  check(p.floorHit(0f,1f) == null)
  check(p.floorHit(0f,.99f) == null)
  check(checkNotNull(p.floorHit(0f,.9f)).second.isFinite())
  val east45 = floatArrayOf(0f,s,-s, -1f,0f,0f, 0f,s,s)
  p.update(east45, true)
  near(checkNotNull(p.floorHit(0f,0f)).first, 1.4f)
  near(checkNotNull(p.floorHit(0f,0f)).second, 0f)
  p.update(east45, false)
  p.update(east45, true)
  near(checkNotNull(p.floorHit(0f,0f)).second, 1.4f)
  println("PASS floor rays, height, scale, horizon, display rotation, crop and heading lock")
}
