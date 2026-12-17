package kz.aftro.roomscan

enum class PaintMode {
  WALL, FLOOR, ERASE;
  fun next() = when (this) { WALL -> FLOOR; FLOOR -> ERASE; ERASE -> WALL }
}

// Normalized positions survive changes to the analysis resolution.
internal class PaintEdits(private val w: Int, private val h: Int) {
  private data class Point(val x: Float, val y: Float, val layer: PaintMode, val erase: Boolean,
                           val l: Float, val a: Float, val b: Float)
  private var points = emptyList<Point>()
  private data class Step(val before: List<Point>, val restoreFinish: (() -> Unit)?)
  private val history = ArrayDeque<Step>()
  val walls = mutableListOf<Int>()
  val floors = mutableListOf<Int>()
  private val negatives = mutableListOf<Point>()
  private fun index(p: Point) = (p.y*h).toInt()*w + (p.x*w).toInt()

  private fun rebuild() {
    walls.clear()
    floors.clear()
    negatives.clear()
    for (p in points) {
      if (p.erase) negatives.add(p)
      else (if (p.layer == PaintMode.WALL) walls else floors).add(index(p))
    }
  }

  fun inherit(other: PaintEdits) {
    points = other.points
    history.clear()
    history.addAll(other.history)
    rebuild()
  }

  fun remember(restoreFinish: (() -> Unit)?) {
    if (history.size == 100) history.removeFirst()
    history.addLast(Step(points, restoreFinish))
  }

  private fun change(next: List<Point>) {
    if (next == points) return
    remember(null)
    points = next
    rebuild()
  }

  fun clear(layer: PaintMode?) = change(points.filter { layer != null && it.layer != layer })
  fun undo(): Boolean {
    if (history.isEmpty()) return false
    val step = history.removeLast()
    if (step.restoreFinish != null) {
      step.restoreFinish.invoke()
      return false
    }
    points = step.before
    rebuild()
    return true
  }

  fun add(i: Int, layer: PaintMode, erase: Boolean, l: Float, a: Float, b: Float,
          replacement: Int = -1): Int {
    val p = Point((i%w+.5f)/w, (i/w+.5f)/h, layer, erase, l, a, b)
    val next = points.filterNot {
      index(it)==i && (it.layer==layer || !erase)
    }.toMutableList()
    // Preserve a single positive seed when the eraser lands exactly on it.
    if (replacement >= 0) {
      next.add(p.copy(x=(replacement%w+.5f)/w,y=(replacement/w+.5f)/h,erase=false))
    }
    change(next + p)
    return points.count { it.layer==layer && it.erase==erase }
  }

  // A similar negative example is local. It cannot erase a whole uniform wall.
  fun exclude(wall: BooleanArray, floor: BooleanArray, l: FloatArray, a: FloatArray, b: FloatArray) {
    wall.fill(false)
    floor.fill(false)
    val radius = maxOf(3, minOf(w,h)/7)
    for (p in negatives) {
      val flags = if (p.layer == PaintMode.WALL) wall else floor
      val i = index(p)
      val x = i%w
      val y = i/w
      for (v in maxOf(0,y-radius)..minOf(h-1,y+radius)) {
        for (u in maxOf(0,x-radius)..minOf(w-1,x+radius)) {
          val j = v*w+u
          val d = (u-x)*(u-x)+(v-y)*(v-y)
          if (d > radius*radius) continue
          val dl = l[j]-p.l
          val da = a[j]-p.a
          val db = b[j]-p.b
          if (d <= 2 || dl*dl+da*da+db*db < 144f) flags[j] = true
        }
      }
    }
    for (i in walls) wall[i] = false
    for (i in floors) floor[i] = false
  }
}
