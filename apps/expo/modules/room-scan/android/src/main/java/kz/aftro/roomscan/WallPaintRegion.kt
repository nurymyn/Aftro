package kz.aftro.roomscan

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sqrt

/** RGBA input and single-channel output share the GL bottom-left origin. Worker thread only. */
internal class WallPaintRegion(val width: Int, val height: Int) {
  private val size = width * height
  private val light = FloatArray(size)
  private val rgbaBytes = ByteArray(size * 4)
  val luma = IntArray(size)
  val timings = LongArray(9) // nanoseconds, in WallPaintMetrics label order
  var tiltDown = 0f
  private val variance = FloatArray(size)
  private val a = FloatArray(size)
  private val b = FloatArray(size)
  private val edge = BooleanArray(size)
  private val old = FloatArray(size)
  private val scratch = ByteArray(size)
  private var hasOld = false
  var shiftX = 0
    private set
  var shiftY = 0
    private set
  private val models = mutableListOf<Model>()
  val modelCount get() = models.size
  private val visited = IntArray(size)
  private val queue = IntArray(size)
  private val edits = PaintEdits(width,height)
  private val seeds = edits.walls
  private val floor = PaintFloor(width,height,light,a,b,variance)
  private val holes = PaintHoles(width,height)
  private val blocked = BooleanArray(size)
  private val floorBlocked = BooleanArray(size)
  private val floorIds = IntArray(size)
  val line get() = floor.line
  var holeFraction = .03f
  private var cachedFrames = 0
  private var stable = false
  private var decay = 40
  private var cachedTilt = -1f
  private var dirty = true
  private val linear = FloatArray(256) {
    val v = it / 255.0
    (if (v <= .04045) v / 12.92 else Math.pow((v + .055) / 1.055, 2.4)).toFloat()
  }
  private val labCurve = FloatArray(4097) {
    val t = it / 4096.0
    (if (t > .008856) Math.cbrt(t) else 7.787 * t + 16.0 / 116).toFloat()
  }
  val mask = ByteArray(size)
  val floorMask = ByteArray(size)
  val wallSeeds get() = seeds.size
  val floorSeeds get() = edits.floors.size
  val seedCount get() = wallSeeds + floorSeeds
  var wallPct = 0f
    private set
  var floorPct = 0f
    private set
  val areaPercent get() = wallPct + floorPct
  var lastLayer: PaintMode? = null
    private set
  var pointNumber = 0
    private set

  fun add(x: Int, y: Int, mode: PaintMode = PaintMode.WALL) {
    if (x !in 0 until width || y !in 0 until height) return
    val i = y*width+x
    pointNumber = 0
    lastLayer = when {
      mode != PaintMode.ERASE -> mode
      mask[i].toInt() != 0 -> PaintMode.WALL
      floorMask[i].toInt() != 0 -> PaintMode.FLOOR
      else -> null
    }
    val layer = lastLayer ?: return
    var replacement = -1
    if (mode == PaintMode.ERASE) {
      val positive = if (layer == PaintMode.WALL) seeds else edits.floors
      if (positive.singleOrNull() == i) {
        val coverage = if (layer == PaintMode.WALL) mask else floorMask
        val radius = maxOf(3,minOf(width,height)/7)
        var best = Float.MAX_VALUE
        for (j in coverage.indices) {
          if (coverage[j].toInt()==0 || edge[j]) continue
          val dx = j%width-x
          val dy = j/width-y
          val d = dx*dx+dy*dy
          if (d <= radius*radius) continue
          val cost = distance(i,j) + .002f*d
          if (cost < best) { best = cost; replacement = j }
        }
      }
    }
    pointNumber = edits.add(i,layer,mode == PaintMode.ERASE,light[i],a[i],b[i],replacement)
    dirty = true
  }

  fun rememberFinish(restore: () -> Unit) = edits.remember(restore)

  fun undo() {
    if (edits.undo()) invalidate(null)
  }

  fun reset(layer: PaintMode? = null) {
    edits.clear(layer)
    invalidate(layer)
  }

  private fun invalidate(layer: PaintMode?) {
    if (layer != PaintMode.FLOOR) {
      mask.fill(0)
      visited.fill(0)
      models.clear()
      wallPct = 0f
    }
    if (layer != PaintMode.WALL) {
      floorMask.fill(0)
      floorIds.fill(0)
      floorPct = 0f
    }
    dirty = true
    hasOld = false
    shiftX = 0
    shiftY = 0
    line.fill(-1)
    timings.fill(0)
  }

  fun inherit(previous: WallPaintRegion) {
    invalidate(null)
    edits.inherit(previous.edits)
    holeFraction = previous.holeFraction
    for (y in 0 until height) {
      val row = ((y + .5f) * previous.height / height).toInt() * previous.width
      for (x in 0 until width) {
        val i = row + ((x+.5f) * previous.width / width).toInt()
        mask[y*width+x] = previous.mask[i]
        floorMask[y*width+x] = previous.floorMask[i]
      }
    }
    wallPct = previous.wallPct
    floorPct = previous.floorPct
  }

  fun process(rgba: ByteBuffer) {
    if (seedCount == 0) {
      if (dirty) invalidate(null)
      dirty = false
      return
    }
    val start = System.nanoTime()
    val position = rgba.position()
    rgba.position(0)
    rgba.get(rgbaBytes)
    rgba.position(position)
    for (i in 0 until size) {
      val red = rgbaBytes[i * 4].toInt() and 255
      val green = rgbaBytes[i * 4 + 1].toInt() and 255
      val bl = rgbaBytes[i * 4 + 2].toInt() and 255
      luma[i] = (minOf(red,green,bl) + maxOf(red,green,bl)) ushr 1
      val r = linear[red]
      val g = linear[green]
      val blue = linear[bl]
      // Linear sRGB to XYZ normalized to the D65 white point, then CIE Lab.
      val x = curve(.43395f * r + .37621f * g + .18984f * blue)
      val y = curve(.21267f * r + .71515f * g + .07218f * blue)
      val z = curve(.01776f * r + .10948f * g + .87276f * blue)
      light[i] = 116 * y - 16
      a[i] = 500 * (x - y)
      b[i] = 200 * (y - z)
    }
    val converted = System.nanoTime()
    align()
    val aligned = System.nanoTime()
    val refresh = dirty || !stable || cachedFrames >= 2 || abs(tiltDown-cachedTilt) > .1f
    if (refresh) {
      updateEdges()
      cachedFrames = 0
      cachedTilt = tiltDown
    } else cachedFrames++
    val edges = System.nanoTime()
    edits.exclude(blocked,floorBlocked,light,a,b)
    floor.prepare(seeds,edits.floors,tiltDown,refresh)
    dirty = false
    for (x in 0 until width) {
      val y = line[x]
      if (y < 0) continue
      for (row in 0 until y) blocked[row*width+x] = true
      for (row in y until height) floorBlocked[row*width+x] = true
    }
    val prepared = System.nanoTime()
    grow()
    val grown = System.nanoTime()
    floor.grow(edits.floors,floorBlocked,floorIds)
    val floorGrown = System.nanoTime()
    if (wallSeeds > 0) holes.fill(visited,blocked,light,holeFraction)
    val repaired = System.nanoTime()
    if (floorSeeds > 0) holes.fill(floorIds,floorBlocked,light,holeFraction)
    val floorRepaired = System.nanoTime()
    combine()
    timings[0] = converted - start
    timings[1] = aligned - converted
    timings[2] = edges - aligned
    timings[3] = grown - prepared
    timings[4] = System.nanoTime() - floorRepaired
    timings[5] = floorGrown - grown
    timings[6] = repaired - floorGrown
    timings[7] = floorRepaired - repaired
    timings[8] = prepared - edges
  }

  private fun updateEdges() {
    var sharp = 0
    // In GL the bottom of the image is y=0. Tilt only biases the threshold.
    val base = 40f - 4f * tiltDown.coerceIn(0f, 1f)
    for (y in 0 until height) {
      val row = y*width
      val prev = maxOf(0,row-width)
      val next = minOf(size-width,row+width)
      val threshold = if (y < height/2) base else 52f
      for (x in 0 until width) {
        val i = row+x
        val l = maxOf(0,x-1)
        val r = minOf(width-1,x+1)
        val tl = light[prev+l]
        val tc = light[prev+x]
        val tr = light[prev+r]
        val ml = light[row+l]
        val mc = light[i]
        val mr = light[row+r]
        val bl = light[next+l]
        val bc = light[next+x]
        val br = light[next+r]
        val gx = tr-tl + 2*(mr-ml) + br-bl
        val gy = bl-tl + 2*(bc-tc) + br-tr
        val gradient = abs(gx) + abs(gy)
        edge[i] = gradient > threshold
        if (gradient > 20f) sharp++
        // Same nine samples as Sobel, including high-frequency patterns
        // whose opposed gradients cancel one another.
        val mean = (tl+tc+tr+ml+mc+mr+bl+bc+br) / 9f
        variance[i] = (tl*tl+tc*tc+tr*tr+ml*ml+mc*mc+mr*mr+bl*bl+bc*bc+br*br)/9f - mean*mean
      }
    }
    decay = if (sharp > size / 200) 14 else 40
  }

  private fun smooth(previous: Int, target: Int): Int {
    val v = if (target == 0) previous*(100-decay)/100 else (previous*6+target*4+5)/10
    return if (abs(target-v) <= 1) target else v
  }

  private fun combine() {
    var wallSum = 0
    var floorSum = 0
    for (i in 0 until size) {
      val id = visited[i]
      var wall = if (blocked[i] || wallSeeds == 0) 0 else if (id != 0) 255 else closeGap(i)
      var ground = if (!floorBlocked[i] && floorIds[i] != 0) 255 else 0
      if (ground != 0 && wall != 0) {
        val m = if (id > 0) models[id-1] else null
        val score = if (m == null) 1f else m.delta(i)/(m.limit*m.limit) +
          .15f * variance[i]/m.texture
        if (score <= floor.score(i)) ground = 0 else wall = 0
      }
      // A winning layer or an exclusion immediately clears any stale opposing alpha.
      val wa = if (blocked[i] || ground > 0 || wallSeeds == 0) 0 else smooth(mask[i].toInt() and 255,wall)
      val fa = if (floorBlocked[i] || wall > 0 || floorSeeds == 0) 0 else smooth(floorMask[i].toInt() and 255,ground)
      mask[i] = wa.toByte()
      floorMask[i] = fa.toByte()
      wallSum += wa
      floorSum += fa
    }
    wallPct = wallSum * 100f / (255 * size)
    floorPct = floorSum * 100f / (255 * size)
  }

  // Restricted one-pixel closing. Always read the original growth result so
  // edge extension never propagates. Bridge isolated holes, not dark objects.
  private fun closeGap(i: Int): Int {
    if (i < width || i >= size-width) return 0
    val x = i % width
    if (x == 0 || x == width-1) return 0
    val up = visited[i+width]
    val down = visited[i-width]
    val left = visited[i-1]
    val right = visited[i+1]
    if (up == 0 && down == 0 && left == 0 && right == 0) return 0
    val neighbor = when {
      up != 0 -> i+width
      down != 0 -> i-width
      left != 0 -> i-1
      else -> i+1
    }
    val m = models[visited[neighbor]-1]
    val enclosed = up != 0 && up == down && left == up && right == up
    if (enclosed && m.delta(i) < 144f) return 255
    if (!edge[i] || distance(i,neighbor) > 9f || m.delta(i) > 100f) return 0
    return 192
  }

  private fun curve(t: Float) = labCurve[(t * 4096 + .5f).toInt().coerceIn(0, 4096)]

  private fun distance(i: Int, j: Int): Float {
    val dl = light[i] - light[j]
    val da = a[i] - a[j]
    val db = b[i] - b[j]
    return dl * dl + da * da + db * db
  }

  private val samples = if (minOf(width,height) < 48) IntArray(0) else IntArray(128) {
    // Deterministic staggered grid, inset for the ±8 pixel search window.
    ((it * 37) % (width-16) + 8) + (8 + it * (height-16)/128) * width
  }

  // Sparse SAD on an interior block. Reject ambiguous shifts and weak improvements.
  private fun align() {
    shiftX = 0
    shiftY = 0
    stable = false
    if (hasOld && samples.isNotEmpty()) {
      var best = Float.MAX_VALUE
      var second = best
      var baseline = 0f
      var peak = 0f
      for (i in samples) {
        val diff = abs(old[i]-light[i])
        baseline += diff
        peak = maxOf(peak,diff)
      }
      var dx = 0
      var dy = 0
      val count = samples.size
      stable = baseline < .6f*count && peak < 3f
      if (!stable && baseline < 32f*count) for (y in -5..5) for (x in -5..5) {
        var error = 0f
        val offset = y * width + x
        for (i in samples) {
          error += abs(old[i] - light[i+offset])
          if (error >= second) break
        }
        if (error < best) {
          second = best
          best = error
          dx = x
          dy = y
        } else if (error < second) second = error
      }
      if (best < count * 6 && best < .75f * baseline && second - best > count * .25f) {
        shiftX = dx
        shiftY = dy
        if (wallSeeds > 0) translate(mask,dx,dy)
        if (floorSeeds > 0) translate(floorMask,dx,dy)
      }
    }
    light.copyInto(old)
    hasOld = true
  }

  private fun translate(layer: ByteArray,dx:Int,dy:Int) {
        scratch.fill(0)
        val left = maxOf(0, -dx)
        val right = width - maxOf(0, dx)
        for (y in maxOf(0,-dy) until minOf(height,height-dy)) {
          layer.copyInto(scratch, (y+dy)*width+left+dx, y*width+left, y*width+right)
        }
        scratch.copyInto(layer)
  }

  private inner class Model {
    var l = 0f
    var u = 0f
    var v = 0f
    var n = 0
    var sum = 0f
    var limit = 0f
    var step2 = 0f
    var texture = 0f

    fun delta(i: Int): Float {
      val dl = light[i]-l
      val da = a[i]-u
      val db = b[i]-v
      return dl*dl + da*da + db*db
    }

    fun include(i: Int) {
      // Welford sum of squared Lab deviations.
      n++
      texture += minOf(12f,variance[i])
      sum += delta(i) * (n-1) / n
      l += (light[i]-l)/n
      u += (a[i]-u)/n
      v += (b[i]-v)/n
    }

    fun finish() {
      val noise = sqrt(sum/n)
      texture = minOf(24f, 4f + 2.5f * texture / n)
      limit = minOf(30f, 18f + 2*noise)
      val step = minOf(14f, 9f + noise)
      step2 = step*step
    }
  }

  private fun grow() {
    models.clear()
    visited.fill(0)
    var head = 0
    var tail = 0
    for (seed in seeds) {
      if (edge[seed] || blocked[seed] || visited[seed] != 0) continue
      var id = models.indexOfFirst { it.delta(seed) <= 100f }
      if (id < 0) {
        id = models.size
        models.add(Model())
      }
      val model = models[id]
      val sx = seed % width
      val sy = seed / width
      for (y in maxOf(0, sy-2)..minOf(height-1, sy+2)) {
        for (x in maxOf(0, sx-2)..minOf(width-1, sx+2)) {
          val i = y * width + x
          if (distance(seed,i) <= 144f) model.include(i)
        }
      }
      visited[seed] = id+1
      queue[tail++] = seed
    }
    models.forEach { it.finish() }
    while (head < tail) {
      val i = queue[head++]
      val id = visited[i]
      val model = models[id-1]
      val x = i % width
      for (direction in 0..3) {
        val j = when (direction) {
          0 -> if (x > 0) i - 1 else continue
          1 -> if (x < width - 1) i + 1 else continue
          2 -> i - width
          else -> i + width
        }
        if (j !in 0 until size || visited[j] != 0 || blocked[j] || edge[j] || variance[j] > model.texture) continue
        val limit = model.limit + if ((mask[j].toInt() and 255) > 100) 4f else 0f
        val step = if (j < size/2 && direction >= 2) model.step2 * .65f else model.step2
        if (distance(i, j) > step || model.delta(j) > limit * limit) continue
        visited[j] = id
        queue[tail++] = j
      }
    }
  }
}
