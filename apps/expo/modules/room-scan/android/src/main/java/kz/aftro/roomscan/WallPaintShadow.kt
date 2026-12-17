package kz.aftro.roomscan


/** Single worker, GL row order. R8 code 128 represents neutral illumination. */
internal class WallPaintShadow(private val w: Int, private val h: Int) {
  val map = ByteArray(w * h) { 128.toByte() }
  private val stride = w + 1
  private val sums = IntArray(stride * (h + 1))
  private val counts = IntArray(sums.size)
  private val hist = IntArray(256)
  private val radius = maxOf(1, maxOf(w, h) / 32)
  private val left = IntArray(w) { maxOf(0, it - radius) }
  private val right = IntArray(w) { minOf(w, it + radius + 1) }

  // Private snapshot owned by the shadow worker until its upload completes.
  val luma = IntArray(w*h)
  val mask = ByteArray(w*h)
  fun process(material: Boolean = false) {
    hist.fill(0)
    // Masked integral images keep adjacent furniture from darkening wall edges.
    var p = 0
    for (y in 1..h) {
      var sum = 0
      var count = 0
      var index = y * stride
      repeat(w) {
        if ((mask[p].toInt() and 255) >= 64) {
          val l = luma[p]
          hist[l]++
          sum += l
          count++
        }
        p++
        index++
        sums[index] = sums[index - stride] + sum
        counts[index] = counts[index - stride] + count
      }
    }
    var remaining = counts.last() / 2
    if (counts.last() == 0) {
      map.fill(128.toByte())
      return
    }
    var median = 0
    while (remaining >= hist[median]) remaining -= hist[median++]
    // Compress the lighting ratio to keep the chosen paint dominant in deep shadows.
    val gain = if (material) 128f / maxOf(1, median) else 128f * .55f / maxOf(48, median)
    val low = if (material) 32 else 80
    val high = if (material) 255 else 160
    p = 0
    for (y in 0 until h) {
      val t = maxOf(0, y - radius) * stride
      val b = minOf(h, y + radius + 1) * stride
      for (x in 0 until w) {
        val l = left[x]
        val r = right[x]
        val n = counts[b+r] - counts[b+l] - counts[t+r] + counts[t+l]
        val sum = sums[b+r] - sums[b+l] - sums[t+r] + sums[t+l]
        val code = if (n == 0) 128 else
          (128.5f + gain * (sum.toFloat() / n - median)).toInt().coerceIn(low, high)
        map[p++] = code.toByte()
      }
    }
  }

  companion object {
    const val GLSL = """
      vec3 denseColor(vec3 rgb, vec3 tint, float detail, float shadow) {
        float light = .5 * (min(min(rgb.r,rgb.g),rgb.b) + max(max(rgb.r,rgb.g),rgb.b));
        vec3 base = tint * (shadow * (255.0 / 128.0));
        return clamp(base * (1.0 + detail * (light - .5) * .6), 0.0, 1.0);
      }
    """
  }
}
