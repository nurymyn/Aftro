package kz.aftro.roomscan

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round

internal data class PlanPoint(val x: Double, val z: Double) {
  operator fun minus(p: PlanPoint) = PlanPoint(x - p.x, z - p.z)
  fun length() = hypot(x, z)
  fun dot(p: PlanPoint) = x * p.x + z * p.z
  fun cross(p: PlanPoint) = x * p.z - z * p.x
}

internal data class FloorPlan(val outline: List<PlanPoint>, val width: Double, val length: Double)

// Transform from the shared anchor frame, preserving tap order and therefore opening edge indices.
internal fun floorPlan(world: List<PlanPoint>, close: Boolean): FloorPlan? {
  if (world.size !in (if (close) 3 else 2)..32) return null
  val origin = world.first()
  val axis = world[1] - origin
  val span = axis.length()
  if (!span.isFinite() || span == 0.0) return null
  fun metres(value: Double) = round(value * 1000) / 1000
  val points = world.map {
    val v = it - origin
    PlanPoint(metres(axis.dot(v) / span), metres(axis.cross(v) / span))
  }
  if (points.any { it.x !in -20.0..20.0 || it.z !in -20.0..20.0 }) return null
  val width = metres(points.maxOf { it.x } - points.minOf { it.x })
  val length = metres(points.maxOf { it.z } - points.minOf { it.z })
  if (width > 20 || length > 20) return null
  val edges = if (close) points.size else points.lastIndex
  var twiceArea = 0.0
  for (i in 0 until edges) {
    val a = points[i]
    val b = points[(i + 1) % points.size]
    if ((b - a).length() < 0.24) return null
    twiceArea += a.cross(b)
    if (i > 0 || close) {
      val previous = points[if (i == 0) points.lastIndex else i - 1] - a
      if (abs(previous.cross(b - a)) < 1e-9 && previous.dot(b - a) > 0) return null
    }
    for (j in 0 until i - 1) {
      if (close && i == points.lastIndex && j == 0) continue
      if (intersects(a, b, points[j], points[j + 1])) return null
    }
  }
  if (close && (width < 0.8 || length < 0.8 || abs(twiceArea) / 2 !in 0.63..(width * length + 0.22))) return null
  return FloorPlan(points, width, length)
}

private fun intersects(a: PlanPoint, b: PlanPoint, c: PlanPoint, d: PlanPoint): Boolean {
  fun overlap(p: Double, q: Double, r: Double, s: Double) =
    maxOf(minOf(p, q), minOf(r, s)) <= minOf(maxOf(p, q), maxOf(r, s))
  fun side(p: PlanPoint, q: PlanPoint, r: PlanPoint) = round((q - p).cross(r - p) * 1e6)
  return overlap(a.x, b.x, c.x, d.x) && overlap(a.z, b.z, c.z, d.z) &&
    side(a, b, c) * side(a, b, d) <= 0 && side(c, d, a) * side(c, d, b) <= 0
}
