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

internal fun containsRoomPoint(corners: List<FloorPoint>, point: FloorPoint, padding: Float): Boolean {
  val offset = point - corners[0]
  val along = corners[1] - corners[0]
  val across = corners[3] - corners[0]
  val width = along.length()
  val depth = across.length()
  return offset.dot(along) / width in -padding..(width + padding)
    && offset.dot(across) / depth in -padding..(depth + padding)
}

private fun supportsEdge(wall: WallSpan, start: FloorPoint, end: FloorPoint): Boolean {
  val edge = end - start
  val length = edge.length()
  val axis = edge * (1f / length)
  val a = (wall.start - start).dot(axis)
  val b = (wall.end - start).dot(axis)
  val low = minOf(a, b)
  val high = maxOf(a, b)
  val overlap = minOf(length, high) - maxOf(0f, low)
  val missingAtEnd = minOf(1.35f, maxOf(0.6f, length * 0.30f))
  return overlap >= 0.55f * length && low <= missingAtEnd && high >= length - missingAtEnd
}

// Extrapolate unobserved corners only when four walls support the same rectangle.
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
    if (!supportsEdge(back.second, corners[0], corners[1]) || !supportsEdge(right.second, corners[1], corners[2])
      || !supportsEdge(front.second, corners[2], corners[3]) || !supportsEdge(left.second, corners[3], corners[0])) continue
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
