package kz.aftro.roomscan

/** Closing and connected components of the inverse mask. Scratch memory shared by the layers. */
internal class PaintHoles(private val w: Int, private val h: Int) {
  private val marks = IntArray(w*h)
  private val stack = IntArray(w*h)
  private val holes = IntArray(w*h)
  private var stamp = 0

  fun fill(ids: IntArray, excluded: BooleanArray, light: FloatArray, fraction: Float) {
    val epoch = ++stamp
    var area = 0
    var count = 0
    // Restricted 3x3 closing. Stage changes so they cannot propagate across an object.
    for (i in ids.indices) {
      if (ids[i] != 0) { area++; continue }
      if (excluded[i] || i < w || i >= ids.size-w || i%w == 0 || i%w == w-1) continue
      val side = ids[i-1] != 0 && ids[i+1] != 0
      val vertical = ids[i-w] != 0 && ids[i+w] != 0
      if (!side && !vertical) continue
      val neighbor = if (side) i-1 else i-w
      if (light[i] >= light[neighbor]-24f) holes[count++] = i
    }
    for (k in 0 until count) {
      val i = holes[k]
      ids[i] = if (ids[i-1] != 0) ids[i-1] else ids[i-w]
    }
    val limit = (area * fraction.coerceIn(0f,.25f)).toInt()
    if (limit < 1) return

    // Flood border-connected runs first. In the second pass only enclosed holes remain.
    for (pass in 0..1) {
      val length = if (pass == 0) 2*(w+h) else ids.size
      for (p in 0 until length) {
        val seed = when {
          pass == 1 -> p
          p < w -> p
          p < 2*w -> ids.size - 2*w + p
          p < 2*w+h -> (p-2*w)*w
          else -> (p-2*w-h)*w + w-1
        }
        if (ids[seed] != 0 || marks[seed] == epoch) continue
        var tail = 1
        stack[0] = seed
        var n = 0
        var keep = pass == 1
        var model = 0
        var darkest = 100f
        var perimeter = 0f
        var sides = 0
        while (tail > 0) {
          val i = stack[--tail]
          if (marks[i] == epoch) continue
          val row = i - i%w
          var left = i
          while (left > row && ids[left-1] == 0 && marks[left-1] != epoch) left--
          var up = false
          var down = false
          var j = left
          while (j < row+w && ids[j] == 0 && marks[j] != epoch) {
            marks[j] = epoch
            if (keep) {
              if (excluded[j] || n >= limit) keep = false
              else {
                holes[n++] = j
                darkest = minOf(darkest, light[j])
                if (ids[j-1] != 0) { model = ids[j-1]; perimeter += light[j-1]; sides++ }
              }
            }
            val above = j+w < ids.size && ids[j+w] == 0 && marks[j+w] != epoch
            val below = j >= w && ids[j-w] == 0 && marks[j-w] != epoch
            if (above && !up) stack[tail++] = j+w
            if (below && !down) stack[tail++] = j-w
            up = above
            down = below
            j++
          }
        }
        // Protect very dark objects even if they fall just below the size cutoff.
        if (keep && model != 0 && darkest + 42f >= perimeter / sides) {
          for (k in 0 until n) ids[holes[k]] = model
        }
      }
    }
  }
}
