package kz.aftro.roomscan

import kotlin.math.abs
import kotlin.math.hypot

fun main() {
  val budget = PaintBudget()
  check(budget.accept(0,false))
  check(!budget.accept(51_000_000,false))
  check(budget.accept(120_000_000,false))
  check(budget.accept(200_000_000,false))
  check(!budget.accept(300_000_000,true))
  check(budget.accept(500_000_000,false) && budget.dropped.get()==2)
  val scale = PaintResolution()
  check(!scale.update(75.0,0))
  check(scale.update(55.0,0) && scale.side==240)
  check(!scale.update(41.0,2))
  check(scale.update(45.0,2) && scale.side==192)
  repeat(10) { check(!scale.update(22.0,3)) }
  repeat(5) { check(!scale.update(23.0,1)) }
  check(scale.update(22.0,1) && scale.side==240)
  repeat(6) { scale.update(25.0,-1) }
  check(scale.side==320)
  println("PASS fixed deadlines and adaptive resolution")
  for (cw in listOf(1280,960)) for (turn in 0..3) {
    val w = if (turn % 2 == 0) 1080 else 2340
    val h = if (w == 1080) 2340 else 1080
    val g = WallPaintGeometry(cw, 720, w, h, 90, turn*90)
    val m = g.matrix()
    fun camera(u: Float, v: Float) =
      (m[0]*u + m[4]*v + m[12]) to (m[1]*u + m[5]*v + m[13])
    val corner = camera(0f, 1f)
    val margin = (1f - 1080f*cw/(2340*720))/2
    val expected = listOf(0f to margin, 0f to 1-margin, 1f to 1-margin, 1f to margin)[turn]
    check(abs(corner.first-expected.first)<.0001 && abs(corner.second-expected.second)<.0001)
    val dx = hypot(m[0]*cw,m[1]*720)/w
    val dy = hypot(m[4]*cw,m[5]*720)/h
    check(abs(dx-dy)<.00001)
    for ((x,y) in listOf(0f to 0f, .13f to .74f, .5f to .5f, 1f to 1f)) {
      val (i,j) = g.analysis(x,y)
      val sample = camera((i+.5f)/g.analysisW,(j+.5f)/g.analysisH)
      val tap = camera(x,1-y)
      check(abs(sample.first-tap.first)<.004 && abs(sample.second-tap.second)<.004)
    }
    check(camera(.5f,.5f).let { abs(it.first-.5f)<.00001 && abs(it.second-.5f)<.00001 })
    for (i in listOf(0,g.analysisW/2,g.analysisW-1)) for (j in listOf(0,g.analysisH/2,g.analysisH-1)) {
      val (u,v) = g.screen(i,j)
      check(g.analysis(u,v)==(i to j))
    }
    val producer = WallPaintGeometry(cw,720,if(turn%2==0)720 else cw,if(turn%2==0)cw else 720,90,turn*90).matrix()
    g.normalize(producer)
    check(producer[0]==1f && producer[5]==-1f && producer[12]==0f && producer[13]==1f)
    println("PASS $cw display ${turn*90}")
  }
}
