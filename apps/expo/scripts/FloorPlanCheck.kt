package kz.aftro.roomscan

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// Run with FloorPlan.kt on the JVM. No Android runtime or test libraries needed.
fun main() {
  fun point(x: Number, z: Number) = PlanPoint(x.toDouble(), z.toDouble())
  val rectangle = listOf(point(8, 2), point(8, 6), point(5, 6), point(5, 2))
  val plan = checkNotNull(floorPlan(rectangle, true))
  check(plan.width == 4.0 && plan.length == 3.0)
  check(plan.outline == listOf(point(0, 0), point(4, 0), point(4, 3), point(0, 3)))
  val lShape = listOf(point(0, 0), point(5, 0), point(5, 2), point(2, 2), point(2, 4), point(0, 4))
  val l = checkNotNull(floorPlan(lShape, true))
  check(l.outline == lShape && l.width == 5.0 && l.length == 4.0)
  check(floorPlan(lShape.reversed(), true) != null)
  check(floorPlan(rectangle.take(2), true) == null)
  check(floorPlan(listOf(point(0, 0), point(0.239, 0)), false) == null)
  check(floorPlan(listOf(point(0, 0), point(0.24, 0)), false) != null)
  check(floorPlan(listOf(point(0, 0), point(21, 0)), false) == null)
  check(floorPlan(listOf(point(0, 0), point(2, 0), point(1, 0)), false) == null)
  check(floorPlan(listOf(point(0, 0), point(1, 0), point(0, 1)), true) == null)
  check(floorPlan(listOf(point(0, 0), point(0.7, 0), point(0, 5)), true) == null)
  check(floorPlan(listOf(point(0, 0), point(4, 0), point(4, 3), point(2, -1)), false) == null)
  val closingCrosses = listOf(point(0, 0), point(4, 0), point(0, 3), point(4, 3))
  check(floorPlan(closingCrosses, false) != null && floorPlan(closingCrosses, true) == null)
  fun polygon(n: Int) = List(n) { point(3 * cos(it * 2 * PI / n), 3 * sin(it * 2 * PI / n)) }
  check(floorPlan(polygon(32), true) != null && floorPlan(polygon(33), true) == null)
  println("Floor plan checks passed")
}
