package kz.aftro.roomscan

import kotlin.math.abs
import kotlin.math.sqrt

/** Analysis-worker state. GL row zero is the bottom of the preview. */
internal class PaintFloor(
  val w: Int, val h: Int,
  val light: FloatArray, val a: FloatArray, val b: FloatArray,
  val variance: FloatArray
) {
  val line = IntArray(w) { -1 } // first wall row, or no reliable barrier
  private val stride = maxOf(4, w / 16)
  private val strips = (w + stride - 1) / stride
  private val path = IntArray(strips * h)
  private val energy = FloatArray(strips * h)
  private val seam = IntArray(strips)
  private val mean = FloatArray(w*h)
  private val spread = FloatArray(w*h)
  private val sums = FloatArray(w)
  private val squares = FloatArray(w)
  private val queue = IntArray(w*h)
  private val models = mutableListOf<Model>()
  private var hasLine = false
  private var tilt = 0f

  fun prepare(wallSeeds: List<Int>, floorSeeds: List<Int>, tiltDown: Float, refresh: Boolean) {
    models.clear()
    if (refresh) {
      line.fill(-1)
      hasLine = false
    }
    tilt = tiltDown.coerceIn(0f,1f)
    if (wallSeeds.isEmpty() && floorSeeds.isEmpty()) return
    if (refresh && h >= 9 && w >= 8) findBoundary(wallSeeds, floorSeeds)
    if (floorSeeds.isEmpty()) return
    windows()
    for (seed in floorSeeds) {
      val x = seed % w
      val y = seed / w
      var u = 0f
      var v = 0f
      var n = 0
      for (row in maxOf(0,y-3)..minOf(h-1,y+3)) {
        for (col in maxOf(0,x-3)..minOf(w-1,x+3)) {
          u += a[row*w+col]
          v += b[row*w+col]
          n++
        }
      }
      val m = Model(mean[seed], u/n, v/n, spread[seed])
      if (models.none { it.distance(seed) < .035f }) models.add(m)
    }
  }

  // Trace a continuous seam through vertical strips. A sharp transition into a
  // smooth upper patch wins over repeated grain edges inside the floor.
  private fun findBoundary(walls: List<Int>, floors: List<Int>) {
    val maxStep = stride / 2
    for (s in 0 until strips) {
      val left = s*stride
      val right = minOf(w, left+stride)
      val base = s*h
      var lo = 4
      var hi = h-4
      for (i in walls) if (i%w in left until right) hi = minOf(hi, i/w)
      for (i in floors) if (i%w in left until right) lo = maxOf(lo, i/w+1)
      for (y in 4..h-4) {
        val k = base+y
        if (y !in lo..hi) {
          energy[k] = Float.NEGATIVE_INFINITY
          continue
        }
        var evidence = 0f
        var count = 0
        for (x in left until right step maxOf(1,stride/5)) {
          val i = y*w+x
          val below = i-w
          val gradient = abs(light[i]-light[below]) +
            .6f*(abs(a[i]-a[below])+abs(b[i]-b[below]))
          val lower = minOf(36f, variance[i-3*w])
          val upper = minOf(36f, variance[i+2*w])
          evidence += minOf(18f, gradient) + .25f*lower - .5f*upper
          count++
        }
        var value = evidence/count
        // Position only breaks near-ties; it cannot manufacture a boundary.
        value -= .8f*abs(y.toFloat()/h - (.35f+.3f*tilt))
        if (s > 0) {
          var best = Float.NEGATIVE_INFINITY
          var from = y
          for (p in maxOf(4,y-maxStep)..minOf(h-4,y+maxStep)) {
            val candidate = energy[base-h+p] - 1.2f*abs(y-p)
            if (candidate > best) {
              best = candidate
              from = p
            }
          }
          value += best
          path[k] = from
        }
        energy[k] = value
      }
    }
    val last = (strips-1)*h
    var best = 4
    for (y in 5..h-4) if (energy[last+y] > energy[last+best]) best = y
    if (energy[last+best] < 4f*strips) return
    for (s in strips-1 downTo 0) {
      seam[s] = best
      best = path[s*h+best]
    }
    // A strong but short horizontal feature (e.g. furniture) must not cut
    // the entire frame. Demand local evidence along at least half the seam.
    var supported = 0
    for (s in 0 until strips) {
      val k = s*h+seam[s]
      val before = if (s == 0) 0f else energy[k-h-seam[s]+seam[s-1]]
      if (energy[k]-before > 2f) supported++
    }
    if (supported*2 < strips) return
    for (x in 0 until w) {
      val pos = maxOf(0,x-stride/2)
      val s = pos/stride
      val next = minOf(s+1,strips-1)
      line[x] = (seam[s]*(stride-pos%stride) + seam[next]*(pos%stride) + stride/2)/stride
    }
    if (walls.any { it/w < line[it%w] } || floors.any { it/w >= line[it%w] }) {
      line.fill(-1)
      return
    }
    hasLine = true
  }

  // Rolling 7x7 L* moments, clipped at image borders. O(width * height).
  private fun windows() {
    sums.fill(0f)
    squares.fill(0f)
    for (y in -3 until h) {
      val add = (y+3)*w
      val remove = (y-4)*w
      for (x in 0 until w) {
        val v = if (y+3 < h) light[add+x] else 0f
        val old = if (y >= 4) light[remove+x] else 0f
        sums[x] += v-old
        squares[x] += v*v-old*old
      }
      if (y < 0) continue
      val rows = minOf(h,y+4)-maxOf(0,y-3)
      var sum = 0f
      var square = 0f
      for (x in -3 until w) {
        if (x+3 < w) {
          sum += sums[x+3]
          square += squares[x+3]
        }
        if (x >= 4) {
          sum -= sums[x-4]
          square -= squares[x-4]
        }
        if (x < 0) continue
        val n = rows*(minOf(w,x+4)-maxOf(0,x-3))
        val m = sum/n
        val i = y*w+x
        mean[i] = m
        spread[i] = sqrt(maxOf(0f, square/n-m*m))
      }
    }
  }

  private inner class Model(val l: Float, val u: Float, val v: Float, val sigma: Float) {
    // Permit a larger brightness range than chroma range across wood boards.
    private val range = minOf(43f, 32f+sigma)
    private val textureRange = 22f+sigma
    fun distance(i: Int): Float {
      val dl = (mean[i]-l)/range
      val du = a[i]-u
      val dv = b[i]-v
      val dt = (spread[i]-sigma)/textureRange
      return dl*dl + (du*du+dv*dv)/400f + dt*dt
    }
  }

  fun score(i: Int): Float {
    var best = Float.POSITIVE_INFINITY
    for (m in models.indices) {
      val model = models[m]
      var d = model.distance(i)
      if (!hasLine && model.sigma > 2.5f && spread[i] < 1f) d += .9f
      if (d < best) best = d
    }
    return best + .08f*(i/w.toFloat()/h-.5f-.25f*tilt)
  }

  fun grow(seeds: List<Int>, blocked: BooleanArray, selected: IntArray) {
    selected.fill(0)
    if (models.isEmpty()) return
    var head = 0
    var tail = 0
    for (i in seeds) {
      if (blocked[i] || selected[i] != 0) continue
      queue[tail++] = i
      selected[i] = 1
    }
    while (head < tail) {
      val i = queue[head++]
      val x = i%w
      for (direction in 0..3) {
        val j = when (direction) {
          0 -> if (x > 0) i-1 else continue
          1 -> if (x < w-1) i+1 else continue
          2 -> i-w
          else -> i+w
        }
        if (j !in selected.indices || blocked[j] || selected[j] != 0) continue
        if (hasLine && j/w >= line[j%w]) continue
        if (abs(light[i]-light[j]) > 43f || score(j) > 1f) continue
        selected[j] = 1
        queue[tail++] = j
      }
    }
  }
}
