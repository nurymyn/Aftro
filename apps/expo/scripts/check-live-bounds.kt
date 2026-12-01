package kz.aftro.roomscan

private fun wall(x1: Float, z1: Float, x2: Float, z2: Float) =
  WallSpan(FloorPoint(x1, z1), FloorPoint(x2, z2), 0f, 2.5f)

fun main() {
  val center = FloorPoint(2f, 1.5f)
  val partialWalls = listOf(
    wall(0.8f, 0f, 3.2f, 0f),
    wall(4f, 0.65f, 4f, 2.35f),
    wall(3.2f, 3f, 0.8f, 3f),
    wall(0f, 2.35f, 0f, 0.65f),
  )
  val room = checkNotNull(liveRoomBounds(partialWalls, center))
  check((room[1] - room[0]).length() in 3.99f..4.01f)
  check((room[3] - room[0]).length() in 2.99f..3.01f)
  check(containsRoomPoint(room, FloorPoint(-0.2f, 1.5f), 0.5f))
  check(!containsRoomPoint(room, FloorPoint(-0.6f, 1.5f), 0.5f))
  check(liveRoomBounds(partialWalls.dropLast(1), center) == null)
  check(liveRoomBounds(partialWalls.dropLast(1) + wall(0f, 1.1f, 0f, 1.9f), center) == null)
  check(liveRoomBounds(partialWalls + wall(0.7f, 0.9f, 3.3f, 0.9f), center) == null)
  println("Live Camera room bounds checks passed")
}
