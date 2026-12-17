package kz.aftro.roomscan

import kotlin.math.roundToInt

/** Both draws use this same center crop. Analysis pixels are already display-oriented. */
internal class WallPaintGeometry(
  cameraW: Int, cameraH: Int, val width: Int, val height: Int,
  sensor: Int, displayDegrees: Int, longSide: Int = 320
) {
  val rotation = (sensor - displayDegrees + 360) % 360
  private val swapped = rotation % 180 != 0
  private val orientedW = if (swapped) cameraH else cameraW
  private val orientedH = if (swapped) cameraW else cameraH
  val scale = maxOf(width.toFloat()/orientedW, height.toFloat()/orientedH)
  val cropX = width / (orientedW * scale)
  val cropY = height / (orientedH * scale)
  val analysisW = (longSide.toFloat() * width / maxOf(width, height)).roundToInt().coerceAtLeast(1)
  val analysisH = (longSide.toFloat() * height / maxOf(width, height)).roundToInt().coerceAtLeast(1)

  // Screen fractions, top-left origin -> analysis texels, bottom-left origin.
  fun analysis(x: Float, y: Float) =
    (x * analysisW).toInt().coerceIn(0, analysisW - 1) to
      ((1f - y) * analysisH).toInt().coerceIn(0, analysisH - 1)

  fun screen(i: Int, j: Int) = (i+.5f)/analysisW to 1f-(j+.5f)/analysisH

  val crop: String get() {
    val w = orientedW * cropX
    val h = orientedH * cropY
    val x = (orientedW-w)/2
    val y = (orientedH-h)/2
    return "[$x,$y,${x+w},${y+h}]"
  }

  // Retain the producer crop, canonicalize its axis permutation and GL Y flip.
  // Camera2 can already include sensor rotation in the SurfaceTexture transform.
  fun normalize(m: FloatArray) {
    val x = m[12] + minOf(0f,m[0]) + minOf(0f,m[4])
    val y = m[13] + maxOf(0f,m[1]) + maxOf(0f,m[5])
    m[0] = kotlin.math.abs(m[0]) + kotlin.math.abs(m[4])
    m[5] = -kotlin.math.abs(m[1]) - kotlin.math.abs(m[5])
    m[1] = 0f
    m[4] = 0f
    m[12] = x
    m[13] = y
  }

  // Column-major screen UV -> camera UV, before SurfaceTexture's producer transform.
  fun matrix(): FloatArray {
    val cos = when (rotation) { 0 -> 1f; 180 -> -1f; else -> 0f }
    val sin = when (rotation) { 90 -> 1f; 270 -> -1f; else -> 0f }
    val a = cos * cropX
    val b = sin * cropX
    val c = -sin * cropY
    val d = cos * cropY
    return floatArrayOf(a,b,0f,0f, c,d,0f,0f, 0f,0f,1f,0f,
      (1-a-c)/2, (1-b-d)/2, 0f,1f)
  }
}

// Keep deadlines on a 10 Hz clock. A late frame does not move the next deadline.
internal class PaintBudget {
  private var next = -1L
  val dropped = java.util.concurrent.atomic.AtomicInteger()
  fun accept(now: Long, busy: Boolean): Boolean {
    if (next < 0L) next = now
    if (now < next) return false
    val missed = (now-next) / 100_000_000L
    if (missed > 0) dropped.addAndGet(missed.toInt())
    next += (missed + 1) * 100_000_000L
    if (busy) dropped.incrementAndGet()
    return !busy
  }
}

internal class PaintResolution {
  private val sizes = intArrayOf(320, 240, 192)
  private var index = 0
  private var slow = 0
  private var fast = 0
  val side get() = sizes[index]

  // One sample per active second. Require a longer recovery to avoid oscillations.
  fun update(avgMs: Double, thermal: Int): Boolean {
    slow = if (avgMs > 50 || (avgMs > 40 && thermal >= 2)) slow+1 else 0
    fast = if (avgMs < 30 && thermal < 2) fast+1 else 0
    when {
      slow >= 2 && index < sizes.lastIndex -> index++
      fast >= 6 && index > 0 -> index--
      else -> return false
    }
    slow = 0
    fast = 0
    return true
  }
}
