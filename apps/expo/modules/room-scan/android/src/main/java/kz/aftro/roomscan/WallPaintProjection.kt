package kz.aftro.roomscan

import kotlin.math.atan
import kotlin.math.hypot

/** Converts screen NDC (GL, Y up) to floor-relative rays, without camera translation. */
internal class WallPaintProjection(
  cameraW: Int, cameraH: Int, physicalW: Float, physicalH: Float, focal: Float
) {
  // The stream crops the active sensor to its aspect ratio before the view's center crop.
  private val halfAnglePerPixel = minOf(physicalW / cameraW, physicalH / cameraH) / (2f * focal)
  private val sensorX = cameraW * halfAnglePerPixel
  private val sensorY = cameraH * halfAnglePerPixel
  private var rightX = 0f
  private var rightY = 0f
  private var upX = 0f
  private var upY = 0f
  private var locked = false
  private var alongEast = 0f
  private var alongNorth = 1f
  val rays = FloatArray(9)
  var fovX = 0f
    private set
  var fovY = 0f
    private set

  fun configure(g: WallPaintGeometry, displayDegrees: Int) {
    val swapped = g.rotation % 180 != 0
    val x = (if (swapped) sensorY else sensorX) * g.cropX
    val y = (if (swapped) sensorX else sensorY) * g.cropY
    fovX = Math.toDegrees(2.0 * atan(x)).toFloat()
    fovY = Math.toDegrees(2.0 * atan(y)).toFloat()
    // Sensor axes are already accounted for by the preview. Rotation vectors
    // use the natural device axes even when the display rotates.
    val cos = when (displayDegrees) { 0 -> 1f; 180 -> -1f; else -> 0f }
    val sin = when (displayDegrees) { 90 -> 1f; 270 -> -1f; else -> 0f }
    rightX = x * cos
    rightY = -x * sin
    upX = y * sin
    upY = y * cos
  }

  fun update(rotation: FloatArray, lock: Boolean) {
    if (!locked || !lock) {
      var east = -rotation[2]
      var north = -rotation[5]
      // At nadir the optical axis has no heading. Use the top of the screen.
      if (hypot(east, north) < .05f) {
        east = upX * rotation[0] + upY * rotation[1]
        north = upX * rotation[3] + upY * rotation[4]
      }
      val length = hypot(east, north)
      if (length > 0f) {
        alongEast = east / length
        alongNorth = north / length
      }
    }
    locked = lock
    column(0, rotation, rightX, rightY, 0f)
    column(3, rotation, upX, upY, 0f)
    column(6, rotation, 0f, 0f, -1f)
  }

  private fun column(i: Int, r: FloatArray, x: Float, y: Float, z: Float) {
    val east = r[0] * x + r[1] * y + r[2] * z
    val north = r[3] * x + r[4] * y + r[5] * z
    rays[i] = east * alongNorth - north * alongEast
    rays[i + 1] = east * alongEast + north * alongNorth
    rays[i + 2] = r[6] * x + r[7] * y + r[8] * z
  }
}
