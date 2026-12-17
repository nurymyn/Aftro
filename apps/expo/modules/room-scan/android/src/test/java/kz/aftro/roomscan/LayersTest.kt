package kz.aftro.roomscan

import java.nio.ByteBuffer
import kotlin.math.abs

fun main() {
  val w = 112
  val h = 100
  val seam = 44
  fun image(sample: (Int,Int) -> Int): ByteBuffer {
    val frame = ByteBuffer.allocateDirect(w*h*4)
    for (y in 0 until h) for (x in 0 until w) {
      val c = sample(x,y).toByte()
      frame.put(c).put(c).put(c).put(-1)
    }
    return frame
  }
  fun exclusive(r: WallPaintRegion) {
    check(r.mask.indices.none { r.mask[it].toInt() != 0 && r.floorMask[it].toInt() != 0 })
  }
  for (base in listOf(135,170)) {
    val scene = image { x,y ->
      when {
        y >= seam -> 170
        x in 20..26 && y in 14..21 -> 248
        x in 49..53 && y in 9..13 -> 90
        else -> base + (if ((x/8)%2==0) 17 else -17) + (if (x%2==0) 6 else -6)
      }
    }
    val r = WallPaintRegion(w,h)
    r.add(10,80)
    r.add(33,26,PaintMode.FLOOR)
    repeat(12) { r.process(scene); exclusive(r) }
    val split = w*seam
    val floorCount = (0 until split).count { r.floorMask[it].toInt()!=0 }
    val wallCount = (split until w*h).count { r.mask[it].toInt()!=0 }
    println("base=$base floor=$floorCount/$split wall=$wallCount/${w*h-split} seam=${r.line.toSet()}")
    check((0 until split).none { r.mask[it].toInt()!=0 })
    check((split until w*h).none { r.floorMask[it].toInt()!=0 })
    check(floorCount >= .99*split && wallCount > .96*(w*h-split))
    check(r.floorMask[17*w+22].toInt()!=0 && r.floorMask[10*w+50].toInt()!=0)
    val pct = r.floorPct
    r.add(70,20,PaintMode.ERASE)
    check(r.lastLayer == PaintMode.FLOOR)
    r.process(scene)
    check(r.floorPct < pct && r.floorMask[20*w+70].toInt()==0)
    r.undo()
    repeat(12) { r.process(scene) }
    check(abs(r.floorPct-pct)<.2f)
    var restored = false
    r.rememberFinish { restored = true }
    r.undo()
    check(restored && r.wallSeeds==1 && r.floorSeeds==1)
    r.add(33,26,PaintMode.ERASE)
    r.process(scene)
    check(r.floorSeeds==1 && r.floorMask[26*w+33].toInt()==0 && r.floorPct>0f)
    r.undo()
    repeat(12) { r.process(scene) }
    r.reset(PaintMode.WALL)
    r.process(scene)
    check(r.wallPct==0f && r.floorSeeds==1)
    r.undo()
    check(r.wallSeeds==1)
    r.reset()
    check(r.seedCount==0)
  }
  check(PaintMode.WALL.next() == PaintMode.FLOOR && PaintMode.FLOOR.next() == PaintMode.ERASE &&
    PaintMode.ERASE.next() == PaintMode.WALL)
  val paper = image { x,y ->
    when {
      x in 19..25 && y in 20..30 -> 110
      x in 64..90 && y in 30..70 -> 100
      x in 12..18 && y < 12 -> 112
      else -> 180
    }
  }
  val r = WallPaintRegion(w,h)
  r.add(41,80)
  r.process(paper)
  val first = r.mask.copyOf()
  repeat(2) { r.process(paper) }
  check(r.shiftX == 0 && r.shiftY == 0)
  check(first.indices.all { (first[it].toInt()!=0) == (r.mask[it].toInt()!=0) })
  check(r.mask[24*w+21].toInt()!=0)
  check(r.mask[45*w+75].toInt()==0)
  check(r.mask[4*w+16].toInt()==0)
  // Compare cached edges with forced fresh edges on the same frame.
  val fresh = WallPaintRegion(w,h)
  fresh.add(41,80)
  repeat(3) {
    fresh.tiltDown = if (it%2==0) 0f else .12f
    fresh.process(paper)
  }
  check(r.mask.contentEquals(fresh.mask))
  val uniform = image { _,_ -> 160 }
  r.add(45,5,PaintMode.FLOOR)
  repeat(12) { r.process(uniform); exclusive(r) }
  println("PASS layers, modes, eraser, undo, holes, glare, stationary cache")
}
