package kz.aftro.roomscan

import com.google.ar.core.Plane
import kotlin.math.hypot

internal fun trackedWall(plane: Plane): WallSpan? {
  if (plane.type != Plane.Type.VERTICAL) return null
  val pose = plane.centerPose
  val normal = pose.getTransformedAxis(1, 1f)
  val length = hypot(normal[0], normal[2])
  if (length < 0.8f) return null
  val dx = normal[2] / length
  val dz = -normal[0] / length
  val polygon = plane.polygon.apply { rewind() }
  var lo = Float.POSITIVE_INFINITY
  var hi = Float.NEGATIVE_INFINITY
  var bottom = Float.POSITIVE_INFINITY
  var top = Float.NEGATIVE_INFINITY
  // Local xyz followed by rotated xyz. Keep the two ranges disjoint.
  val point = FloatArray(6)
  while (polygon.remaining() >= 2) {
    point[0] = polygon.get()
    point[2] = polygon.get()
    pose.rotateVector(point, 0, point, 3)
    val span = dx * point[3] + dz * point[5]
    lo = minOf(lo, span)
    hi = maxOf(hi, span)
    val y = pose.ty() + point[4]
    bottom = minOf(bottom, y)
    top = maxOf(top, y)
  }
  if (hi - lo < 0.6f || top - bottom < 0.7f) return null
  return WallSpan(FloorPoint(pose.tx() + dx * lo, pose.tz() + dz * lo),
    FloorPoint(pose.tx() + dx * hi, pose.tz() + dz * hi), bottom, top)
}
