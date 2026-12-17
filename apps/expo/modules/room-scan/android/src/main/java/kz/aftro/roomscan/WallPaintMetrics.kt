package kz.aftro.roomscan

import android.opengl.GLES30 as G
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import java.util.Locale
import kotlin.math.ceil

/** One producer per series. Snapshot only once a second, without waiting for the GPU. */
internal class PaintTimes {
  private val data = LongArray(180)
  private var count = 0

  @Synchronized fun add(ns: Long) {
    if (count < data.size) data[count++] = ns
  }

  fun summary(): String {
    val values = synchronized(this) { data.copyOf(count).also { count = 0 } }
    if (values.isEmpty()) return "na"
    values.sort()
    return String.format(Locale.US, "%.2f/%.2f", values.average()/1e6,
      values[ceil(.9*values.size).toInt()-1]/1e6)
  }
}

// GL thread, one outstanding timer. Never read an unavailable or disjoint result.
internal class PaintGpuTimer(private val samples: PaintTimes) {
  private val elapsed = 0x88BF // GL_TIME_ELAPSED_EXT
  private val disjoint = 0x8FBB // GL_GPU_DISJOINT_EXT
  private val result = IntArray(1)
  private var query = 0
  private var pending = false
  private var active = false

  fun create() {
    query = 0
    pending = false
    if (G.glGetString(G.GL_EXTENSIONS)?.split(' ')?.contains("GL_EXT_disjoint_timer_query") != true) return
    G.glGetQueryiv(elapsed, 0x8864, result, 0) // GL_QUERY_COUNTER_BITS_EXT
    if (result[0] <= 0) return
    G.glGenQueries(1,result,0)
    query = result[0]
  }

  private var pendingMaterial: PaintTimes? = null

  fun begin(material: PaintTimes? = null) {
    if (query == 0) return
    if (pending) {
      G.glGetQueryObjectuiv(query,G.GL_QUERY_RESULT_AVAILABLE,result,0)
      if (result[0] == 0) return
      G.glGetQueryObjectuiv(query,G.GL_QUERY_RESULT,result,0)
      val ns = result[0]
      G.glGetIntegerv(disjoint,result,0)
      if (result[0] == 0 && ns > 0) {
        samples.add(ns.toLong())
        pendingMaterial?.add(ns.toLong())
      }
      pending = false
    }
    pendingMaterial = material
    G.glBeginQuery(elapsed, query)
    active = true
  }

  fun end() {
    if (!active) return
    G.glEndQuery(elapsed)
    active = false
    pending = true
  }
}

internal class WallPaintMetrics(private val power: PowerManager?) {
  private val labels = listOf("lab", "shift", "sharpTexture", "wallGrow", "smooth",
    "floorGrow", "wallFill", "floorFill", "floorPrep")
  private val stages = Array(labels.size) { PaintTimes() }
  val prep = PaintTimes()
  val draw = PaintTimes()
  val gpu = PaintTimes()
  val upload = PaintTimes()
  val readback = PaintTimes()
  private var previous = 0f
  private var previousWall = 0f
  private var previousFloor = 0f
  private var jump = 0f
  private var wallJump = 0f
  private var floorJump = 0f
  private var since = 0L
  private val times = mutableListOf<Double>()
  private val policy = PaintResolution()
  @Volatile private var lastBudget: PaintBudget? = null
  private var previousSkipped = 0

  private fun thermal() = if (Build.VERSION.SDK_INT >= 29) power?.currentThermalStatus ?: -1 else -1

  private class Measurement(
    val start: Long,
    val thermalStart: Int,
    val skippedStart: Int
  ) {
    val frames = ArrayList<Double>(1201)
    val bothLayers = ArrayList<Double>(1201)
    var switches = 0
  }

  private val main = Handler(Looper.getMainLooper())
  private var measurement: Measurement? = null
  private val finish = Runnable { finishMeasurement(true) }

  // Use elapsed time even if the camera stalls. Frame samples belong to the
  // interval in which their analysis completed. Never average per-second p90s.
  fun startMeasurement(budget: PaintBudget? = lastBudget) {
    if (budget != null) lastBudget = budget
    val initial = thermal()
    synchronized(this) {
      if (measurement != null) return
      measurement = Measurement(System.nanoTime(), initial, budget?.dropped?.get() ?: 0)
    }
    main.postDelayed(finish, 120_000L)
    Log.d("AftroPaint", "measurement=start seconds=120 thermal=$initial")
  }

  @Synchronized fun switched() {
    measurement?.let { it.switches++ }
  }

  fun close() {
    main.removeCallbacks(finish)
    finishMeasurement(false)
  }

  private fun finishMeasurement(completed: Boolean) {
    val trial = synchronized(this) {
      val current = measurement ?: return
      measurement = null
      current
    }
    val duration = (System.nanoTime() - trial.start) / 1e9
    val status = if (completed) "complete" else "interrupted"
    val skipped = (lastBudget?.dropped?.get() ?: 0) - trial.skippedStart
    val samples = trial.frames
    samples.sort()
    trial.bothLayers.sort()
    val average = if (samples.isEmpty()) "na" else String.format(Locale.US, "%.2f", samples.average())
    fun percentile(values: List<Double>, q: Double): String =
      if (values.isEmpty()) "na" else String.format(Locale.US, "%.2f", values[ceil(q*values.size).toInt()-1])
    Log.d("AftroPaint", String.format(Locale.US,
      "measurement=%s seconds=%.2f frames=%d avgMs=%s p90Ms=%s p99Ms=%s over100=%d " +
        "skipped=%d thermalStart=%d thermalEnd=%d switches=%d both2to5Frames=%d both2to5P90Ms=%s",
      status, duration, samples.size, average, percentile(samples, .90), percentile(samples, .99),
      samples.count { it > 100.0 }, skipped, trial.thermalStart, thermal(), trial.switches,
      trial.bothLayers.size, percentile(trial.bothLayers, .90)))
  }

  // Analysis worker only. Timings are milliseconds, each pair is mean/p90.
  fun record(region: WallPaintRegion, start: Long, elapsedNs: Long, geo: WallPaintGeometry,
             cameraFps: Float, preview: String, budget: PaintBudget, tilt: Float): Int? {
    lastBudget = budget
    val duration = elapsedNs / 1e6
    val now = System.nanoTime()
    synchronized(this) {
      measurement?.let {
        if (now - it.start in 0L until 120_000_000_000L) {
          it.frames.add(duration)
          if (region.wallSeeds in 2..5 && region.floorSeeds in 2..5) it.bothLayers.add(duration)
        }
      }
    }
    jump += kotlin.math.abs(region.areaPercent - previous)
    wallJump += kotlin.math.abs(region.wallPct - previousWall)
    floorJump += kotlin.math.abs(region.floorPct - previousFloor)
    previous = region.areaPercent
    previousWall = region.wallPct
    previousFloor = region.floorPct
    if (since == 0L) since = start
    times.add(duration)
    if (region.seedCount > 0) {
      for (i in stages.indices) {
        if (region.timings[i] > 0L) stages[i].add(region.timings[i])
      }
    }
    val elapsed = (now - since) / 1e9
    if (elapsed < 1) return null
    val thermal = thermal()
    times.sort()
    val average = times.average()
    val p90 = times[ceil(times.size * .9).toInt()-1]
    // Keep dropped monotonic so starting a measurement mid-window doesn't
    // include skipped frames from before the button press.
    val cumulative = budget.dropped.get()
    val skipped = cumulative - previousSkipped
    previousSkipped = cumulative
    val parts = labels.indices.joinToString(" ") { "${labels[it]}=${stages[it].summary()}" }
    val timing = "avg/p90Ms $parts prep=${prep.summary()} upload=${upload.summary()} " +
      "drawCpu=${draw.summary()} drawGpu=${gpu.summary()} readback=${readback.summary()}"
    Log.d("AftroPaint", String.format(Locale.US,
      "avgMs=%.2f p90Ms=%.2f hz=%.2f seeds=%d maskPct=%.2f skipped=%d jumpPct=%.2f " +
        "models=%d rotation=${geo.rotation} preview=$preview view=${geo.width}x${geo.height} " +
        "analysis=${region.width}x${region.height} cameraFps=%.1f thermal=$thermal tiltDown=%.2f " +
        "over100=%d wallSeeds=%d wallMaskPct=%.2f wallJumpPct=%.2f " +
        "floorSeeds=%d floorMaskPct=%.2f floorJumpPct=%.2f $timing",
      average, p90, times.size / elapsed, region.seedCount, region.areaPercent, skipped, jump/times.size,
      region.modelCount, cameraFps, tilt, times.count { it > 100.0 },
      region.wallSeeds, region.wallPct, wallJump/times.size,
      region.floorSeeds, region.floorPct, floorJump/times.size))
    jump = 0f
    wallJump = 0f
    floorJump = 0f
    times.clear()
    since = now
    // A single spike cannot force a resize. The existing policy requires
    // two slow windows or six cool, fast windows for recovery.
    val pressure = if (p90 > 50.0) p90 else average
    if (region.seedCount == 0 || !policy.update(pressure, thermal)) return null
    Log.d("AftroPaint","resizeRequest=${policy.side} avgMs=$average p90Ms=$p90 thermal=$thermal")
    return policy.side
  }
}
