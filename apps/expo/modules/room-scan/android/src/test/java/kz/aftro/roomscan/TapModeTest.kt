package kz.aftro.roomscan

fun main() {
  val state = PaintTapState()
  val region = WallPaintRegion(64,64)
  val wall = intArrayOf(1)
  val floor = intArrayOf(2)
  check(state.select() == "action=mode from=WALL to=FLOOR")
  check(PaintTapState(state.label).mode == PaintMode.FLOOR)
  state.settings(wall, floor)[0] = 3
  check(wall[0] == 1 && floor[0] == 3)
  lateinit var queued: () -> Unit
  state.previewTap { mode -> queued = { region.add(12,10,mode) } }
  check(state.select() == "action=mode from=FLOOR to=ERASER")
  queued()
  check(region.floorSeeds == 1 && region.wallSeeds == 0)
  check(state.select() == "action=mode from=ERASER to=WALL")
  state.previewTap { region.add(12,50,it) }
  state.select(PaintMode.FLOOR)
  region.reset(state.mode)
  check(region.floorSeeds == 0 && region.wallSeeds == 1)
  region.undo()
  check(region.floorSeeds == 1 && region.wallSeeds == 1)
  region.undo()
  check(region.floorSeeds == 1 && region.wallSeeds == 0)
  println("PASS mode cycle, saved layer, queued FLOOR tap, palette, reset and undo")
}
