package kz.aftro.roomscan

/** UI thread only. Capture the selected layer before posting a tap to GL. */
internal class PaintTapState(saved: String? = null) {
  var mode = when (saved) {
    "FLOOR" -> PaintMode.FLOOR
    "ERASER", "ERASE" -> PaintMode.ERASE
    else -> PaintMode.WALL
  }
    private set

  val label get() = if (mode == PaintMode.ERASE) "ERASER" else mode.name

  fun select(target: PaintMode = mode.next()): String {
    val before = label
    mode = target
    return "action=mode from=$before to=$label"
  }

  fun <T> settings(wall: T, floor: T) = if (mode == PaintMode.FLOOR) floor else wall

  fun previewTap(enqueue: (PaintMode) -> Unit) = enqueue(mode)
}
