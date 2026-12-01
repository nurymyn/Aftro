package kz.aftro.roomscan

import kotlin.math.abs
import kotlin.math.hypot

internal data class FloorPoint(val x: Float, val z: Float) {
  operator fun plus(other: FloorPoint) = FloorPoint(x + other.x, z + other.z)
  operator fun minus(other: FloorPoint) = FloorPoint(x - other.x, z - other.z)
  operator fun times(scale: Float) = FloorPoint(x * scale, z * scale)
  fun dot(other: FloorPoint) = x * other.x + z * other.z
  fun length() = hypot(x, z)
}

internal data class WallSpan(val start: FloorPoint, val end: FloorPoint,
                            val bottom: Float, val top: Float)

// Complete only a rectangle supported by four observed, connected walls.
internal fun liveRoomBounds(walls: List<WallSpan>, inside: FloorPoint): List<FloorPoint>? {
  for (reference in walls) {
    val direction = reference.end - reference.start
    val x = direction * (1f / direction.length())
    val z = FloorPoint(-x.z, x.x)
    val sides = listOf(x, z).map { axis ->
      val tangent = FloorPoint(-axis.z, axis.x)
      val center = inside.dot(axis)
      val candidates = walls.filter { wall ->
        val segment = wall.end - wall.start
        abs(segment.dot(tangent)) >= 0.985f * segment.length()
      }.map { wall -> (wall.start + wall.end).dot(axis) * 0.5f to wall }
      val near = candidates.filter { it.first < center - 0.2f }.maxByOrNull { it.first }
      val far = candidates.filter { it.first > center + 0.2f }.minByOrNull { it.first }
      if (near == null || far == null || far.first - near.first !in 0.8f..20f) return@map null
      near to far
    }
    val (left, right) = sides[0] ?: continue
    val (back, front) = sides[1] ?: continue
    val corners = listOf(x * left.first + z * back.first, x * right.first + z * back.first,
      x * right.first + z * front.first, x * left.first + z * front.first)
    fun reaches(wall: WallSpan, a: FloorPoint, b: FloorPoint): Boolean =
      ((wall.start - a).length() <= 0.6f && (wall.end - b).length() <= 0.6f)
        || ((wall.end - a).length() <= 0.6f && (wall.start - b).length() <= 0.6f)
    if (!reaches(back.second, corners[0], corners[1]) || !reaches(right.second, corners[1], corners[2])
      || !reaches(front.second, corners[2], corners[3]) || !reaches(left.second, corners[3], corners[0])) continue
    val hasInteriorWall = walls.any { wall ->
      val middle = (wall.start + wall.end) * 0.5f
      (wall.end - wall.start).length() > 1.1f
        && middle.dot(x) > left.first + 0.35f && middle.dot(x) < right.first - 0.35f
        && middle.dot(z) > back.first + 0.35f && middle.dot(z) < front.first - 0.35f
    }
    if (!hasInteriorWall) return corners
  }
  return null
}
