package kz.aftro.roomscan

import android.graphics.Bitmap
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import com.google.ar.core.Camera
import com.google.ar.core.Coordinates2d
import com.google.ar.core.LightEstimate
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.hypot

/** One finish as RGB values in 0..1. Without a palette the room is shown as it is. */
internal class LivePalette(val wall: FloatArray, val floor: FloatArray, val ceiling: FloatArray?)

internal enum class LiveHint { MOVE, SEARCH, SCAN, COMPLETE }

internal data class LiveStatus(val hint: LiveHint, val walls: Int = 0, val floor: Boolean = false)

/** Owned by the GL thread. Each miss represents one check, never one rendered frame. */
private class LiveDetection {
  private var floorMisses = 0
  private var boundsMisses = 0
  var floorFound = false
    private set
  var roomBounds: List<FloorPoint>? = null
    private set
  private data class WallCount(val time: Long, val count: Int)
  private val recentWalls = ArrayDeque<WallCount>()
  val recordedPeak: Int get() = recentWalls.firstOrNull()?.count ?: 0
  private var shown = LiveStatus(LiveHint.MOVE)
  private var candidate = shown
  private var candidateSince = 0L

  fun checkFloor(found: Boolean) {
    if (found) {
      floorFound = true
      floorMisses = 0
    } else if (floorFound && ++floorMisses >= MISSES_TO_CLEAR) {
      floorFound = false
    }
  }

  fun checkBounds(points: List<FloorPoint>?) {
    if (points != null) {
      roomBounds = points
      boundsMisses = 0
    } else if (roomBounds != null && ++boundsMisses >= MISSES_TO_CLEAR) {
      roomBounds = null
    }
  }

  fun observeWalls(now: Long, count: Int) {
    // A newer, larger sample outlasts every smaller one behind it.
    while (recentWalls.isNotEmpty() && recentWalls.last().count <= count) recentWalls.removeLast()
    if (count > 0) recentWalls.addLast(WallCount(now, count))
  }

  fun wallPeak(now: Long): Int {
    while (recentWalls.isNotEmpty() && now - recentWalls.first().time >= 3_000_000_000L) {
      recentWalls.removeFirst()
    }
    return recentWalls.firstOrNull()?.count ?: 0
  }

  fun changedStatus(now: Long, tracking: Boolean, walls: Int): LiveStatus? {
    val hint = when {
      !tracking -> LiveHint.MOVE
      walls == 0 && !floorFound -> LiveHint.SEARCH
      roomBounds == null -> LiveHint.SCAN
      else -> LiveHint.COMPLETE
    }
    val count = if (hint == LiveHint.COMPLETE) walls else 0
    val floor = hint == LiveHint.COMPLETE && floorFound
    if (candidate.hint != hint || candidate.walls != count || candidate.floor != floor) {
      candidate = LiveStatus(hint, count, floor)
      candidateSince = now
    }
    if (candidate == shown || now - candidateSince < 1_000_000_000L) return null
    shown = candidate
    return shown
  }

  private companion object {
    const val MISSES_TO_CLEAR = 5
  }
}

private class Timing {
  var calls = 0
  var nanos = 0L

  fun add(elapsed: Long) {
    nanos += elapsed
    calls++
  }

  fun averageMs() = nanos / 1_000_000.0 / calls.coerceAtLeast(1)
}

private class FrameStats(private val resumedAt: Long) {
  var lastDiagnostic: Long? = null
  var lastClassifiedAt = 0L
  private val milestones = HashSet<String>()
  private val states = HashMap<String, Any>()

  fun event(message: String) {
    val seconds = (System.nanoTime() - resumedAt) / 1e9
    Log.d("AftroPerf", String.format(Locale.US, "t=%.3fs %s", seconds, message))
  }

  fun first(name: String) {
    if (milestones.add(name)) event("first=$name")
  }

  fun state(name: String, value: Any) {
    val previous = states.put(name, value)
    if (previous != value) event("state=$name from=${previous ?: "initial"} to=$value")
  }

  private var start = 0L
  private val draw = Timing()
  val classify = Timing()
  val fan = Timing()
  private val bounds = Timing()

  fun recordBounds(nanos: Long) = synchronized(bounds) { bounds.add(nanos) }

  fun finish(frameStart: Long) {
    val now = System.nanoTime()
    if (start == 0L) start = frameStart
    draw.add(now - frameStart)
    val elapsed = now - start
    if (elapsed < 2_000_000_000L) return
    start = now
    val (boundsMs, boundsN) = synchronized(bounds) {
      val sample = bounds.averageMs() to bounds.calls
      bounds.calls = 0
      bounds.nanos = 0L
      sample
    }
    Log.d("AftroPerf", String.format(Locale.US,
      "t=%.3fs fps=%.1f onDrawFrameMs=%.3f frames=%d classifyMs=%.3f classifyN=%d " +
        "fanMs=%.3f fanN=%d boundsMs=%.3f boundsN=%d",
      (now - resumedAt) / 1e9, draw.calls * 1e9 / elapsed, draw.averageMs(), draw.calls,
      classify.averageMs(), classify.calls,
      fan.averageMs(), fan.calls, boundsMs, boundsN))
    for (timer in listOf(draw, classify, fan)) {
      timer.calls = 0
      timer.nanos = 0L
    }
  }
}

private inline fun <T> Timing?.measure(block: () -> T): T {
  if (this == null) return block()
  val start = System.nanoTime()
  val result = block()
  add(System.nanoTime() - start)
  return result
}

/**
 * Draws the ARCore camera image and repaints detected walls, floor and ceiling.
 * Each painted pixel keeps the brightness of the real surface behind it,
 * so lamps, daylight and shadows stay visible on the new finish.
 */
internal class LiveCameraRenderer(
  private val debug: Boolean,
  private val rotation: () -> Int,
  private val onStatus: (LiveStatus) -> Unit,
  private val onPhoto: (Bitmap?) -> Unit,
  private val onError: () -> Unit,
) : GLSurfaceView.Renderer {
  @Volatile private var session: Session? = null
  @Volatile var palette: LivePalette? = null
  @Volatile var comparing = false
  @Volatile private var photoRequested = false
  private var textureSession: Session? = null
  private var stats: FrameStats? = null
  private var texture = 0
  private var background = 0
  private var backgroundPosition = 0
  private var backgroundTexCoord = 0
  private var surface = 0
  private var surfacePosition = 0
  private var backgroundCamera = -1
  private var surfaceCamera = -1
  private var viewProjectionUniform = -1
  private var viewportUniform = -1
  private var uvCornersUniform = -1
  private var brightnessUniform = -1
  private var paint = -1
  private var planks = -1
  private var width = 0
  private var height = 0
  private var displayedRotation = -1
  private var uvReady = false
  private val quad = floats(8).apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }
  private val uv = floats(8)
  private val uvCorners = FloatArray(8)
  private var vertices = floats(3 * 128)
  private val meshes = HashMap<Plane, PlaneMesh>()
  private var lastPlaneUpdate = 0L
  private val local = FloatArray(3)
  private val world = FloatArray(3)
  private val view = FloatArray(16)
  private val projection = FloatArray(16)
  private val viewProjection = FloatArray(16)
  private var lastCheckTime: Long? = null
  private var detection = LiveDetection()
  private var classified: Surfaces? = null
  private var lastClassifyTime = 0L
  // Each calculation has its own slot. A late result cannot enter a new scan.
  private class BoundsResult {
    var points: List<FloorPoint>? = null
    @Volatile var ready = false
  }

  private val boundsExecutor = Executors.newSingleThreadExecutor()
  private val computingBounds = AtomicBoolean(false)
  private var pendingBounds: BoundsResult? = null
  private var failed = false

  fun resume(active: Session) {
    val start = if (debug) System.nanoTime() else 0L
    active.resume()
    stats = if (debug) FrameStats(start) else null
    stats?.event("resume")
    stats?.state("hint", LiveStatus(LiveHint.MOVE))
    detection = LiveDetection()
    pendingBounds = null
    lastCheckTime = null
    session = active
  }

  // Called after GLSurfaceView.onPause has stopped the GL thread.
  fun detach() {
    session = null
    textureSession = null
    stats = null
  }

  fun release() {
    boundsExecutor.shutdownNow()
  }

  fun requestPhoto() {
    photoRequested = true
  }

  override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
    try {
      // Buffer names belong to the previous EGL context.
      meshes.clear()
      val textures = IntArray(1)
      glGenTextures(1, textures, 0)
      texture = textures[0]
      glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture)
      glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
      glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
      glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
      glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
      background = program(BACKGROUND_VERTEX, BACKGROUND_FRAGMENT)
      backgroundPosition = glGetAttribLocation(background, "position")
      backgroundTexCoord = glGetAttribLocation(background, "texCoord")
      surface = program(SURFACE_VERTEX, SURFACE_FRAGMENT)
      surfacePosition = glGetAttribLocation(surface, "position")
      backgroundCamera = glGetUniformLocation(background, "camera")
      surfaceCamera = glGetUniformLocation(surface, "camera")
      viewProjectionUniform = glGetUniformLocation(surface, "viewProjection")
      viewportUniform = glGetUniformLocation(surface, "viewport")
      uvCornersUniform = glGetUniformLocation(surface, "uvCorners")
      brightnessUniform = glGetUniformLocation(surface, "brightness")
      paint = glGetUniformLocation(surface, "paint")
      planks = glGetUniformLocation(surface, "planks")
      textureSession = null
      uvReady = false
      displayedRotation = -1
    } catch (_: Exception) {
      reportFailure()
    }
  }

  override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
    this.width = width
    this.height = height
    displayedRotation = -1
    glViewport(0, 0, width, height)
  }

  override fun onDrawFrame(gl: GL10?) {
    val frameStart = if (debug) System.nanoTime() else 0L
    glDepthMask(true)
    glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
    val active = session ?: return
    if (width == 0 || height == 0 || failed) return
    try {
      if (textureSession !== active) {
        active.setCameraTextureName(texture)
        textureSession = active
        clearMeshes()
        lastPlaneUpdate = 0L
        classified = null
        displayedRotation = -1
        uvReady = false
      }
      val currentRotation = rotation()
      if (displayedRotation != currentRotation) {
        active.setDisplayGeometry(currentRotation, width, height)
        displayedRotation = currentRotation
      }
      val frame = active.update()
      if (frame.timestamp == 0L) {
        if (debug) logPlanes(active, frame.camera, null, System.nanoTime(), "noFrame")
        return
      }
      if (!uvReady || frame.hasDisplayGeometryChanged()) {
        quad.rewind()
        uv.rewind()
        frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad,
          Coordinates2d.TEXTURE_NORMALIZED, uv)
        uv.rewind()
        uv.get(uvCorners)
        uvReady = true
      }
      drawBackground()
      val camera = frame.camera
      val tracking = camera.trackingState == TrackingState.TRACKING
      val now = System.nanoTime()
      stats?.state("tracking", tracking)
      val result = pendingBounds
      if (result != null && result.ready) {
        pendingBounds = null
        acceptBounds(result.points)
      }
      if (tracking) {
        // Keep invalidations even while showing the unpainted camera or comparing finishes.
        if (frame.timestamp != lastPlaneUpdate) {
          lastPlaneUpdate = frame.timestamp
          if (meshes.isNotEmpty()) {
            for (plane in frame.getUpdatedTrackables(Plane::class.java)) meshes[plane]?.dirty = true
          }
        }
        camera.getViewMatrix(view, 0)
        camera.getProjectionMatrix(projection, 0, 0.05f, 60f)
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
        val estimate = frame.lightEstimate
        val brightness = if (estimate.state == LightEstimate.State.VALID) estimate.pixelIntensity else 0.5f
        val cached = classified
        val surfaces = if (cached == null || frame.timestamp - lastClassifyTime >= 100_000_000L) {
          lastClassifyTime = frame.timestamp
          stats?.classify.measure { classify(active, camera.pose.ty()) }.also {
            classified = it
            stats?.lastClassifiedAt = now
            discardMissingMeshes(it)
            detection.observeWalls(now, it.walls)
            if (it.hasTrackedPlane) stats?.first("plane")
            if (it.floors > 0) stats?.first("floor")
            if (it.walls > 0) stats?.first("wall")
          }
        } else cached
        val colors = palette
        if (colors != null && !comparing) drawSurfaces(surfaces, colors, brightness, detection.roomBounds)
      } else {
        clearMeshes()
        classified = null
      }
      val previousCheck = lastCheckTime
      if (previousCheck == null || now - previousCheck >= 400_000_000L) {
        lastCheckTime = now
        updateBounds(classified)
      }
      val peak = detection.wallPeak(now)
      stats?.state("wallPeak", peak)
      stats?.let { metrics ->
        when {
          !tracking -> logPlanes(active, camera, null, now, "noTracking")
          metrics.lastClassifiedAt == now -> logPlanes(active, camera, classified, now, "classified")
          now - metrics.lastClassifiedAt > 200_000_000L -> logPlanes(active, camera, null, now, "cached")
        }
      }
      detection.changedStatus(now, tracking, peak)?.let { status ->
        stats?.state("hint", status)
        onStatus(status)
      }
      if (photoRequested) {
        photoRequested = false
        onPhoto(capture())
      }
      stats?.finish(frameStart)
    } catch (_: Exception) {
      reportFailure()
    }
  }

  private enum class Kind { WALL, FLOOR, CEILING }

  private data class PlaneSample(val type: Plane.Type, val x: Float, val z: Float, val dy: Float, val result: String)

  // Read the same ARCore frame as classify, outside its timer. Never change the cached decision.
  private fun logPlanes(active: Session, camera: Camera, surfaces: Surfaces?, now: Long, mode: String) {
    val metrics = stats ?: return
    val previous = metrics.lastDiagnostic
    if (previous != null && now - previous < 1_000_000_000L) return
    metrics.lastDiagnostic = now
    try {
      val cameraY = camera.pose.ty()
      val raw = active.getAllTrackables(Plane::class.java)
      val accepted = surfaces?.planes?.toMap().orEmpty()
      val floorY = surfaces?.floor?.centerPose?.ty()
      val types = Plane.Type.values().associateWith { 0 }.toMutableMap()
      val states = TrackingState.values().associateWith { 0 }.toMutableMap()
      val rejected = mutableMapOf<String, Int>()
      val wallChecks = mutableMapOf<String, Int>()
      var subsumed = 0
      val samples = raw.map { plane ->
        val type = plane.type
        val state = plane.trackingState
        val merged = plane.subsumedBy != null
        types[type] = types.getValue(type) + 1
        states[state] = states.getValue(state) + 1
        if (merged) subsumed++
        val x = plane.extentX
        val z = plane.extentZ
        val y = plane.centerPose.ty()
        val kind = accepted[plane]
        val result = when {
          surfaces == null -> mode
          kind != null -> kind.name
          state != TrackingState.TRACKING -> state.name
          merged -> "subsumed"
          type == Plane.Type.VERTICAL -> "wallArea"
          type == Plane.Type.HORIZONTAL_DOWNWARD_FACING -> "ceilingHeight"
          floorY != null -> "floorBand"
          x * z < 0.3f -> "floorArea"
          else -> "floorHeight"
        }
        if (surfaces != null && kind == null) rejected[result] = (rejected[result] ?: 0) + 1
        if (kind == Kind.WALL) {
          val check = if (floorY == null) "noFloor" else wallDiagnostic(plane, floorY)
          wallChecks[check] = (wallChecks[check] ?: 0) + 1
        }
        PlaneSample(type, x, z, y - cameraY, result)
      }
      val largest = samples.sortedByDescending { it.x * it.z }.take(6).joinToString(";") {
        String.format(Locale.US, "%s(%.3f,%.3f,%+.3f,%s)", it.type, it.x, it.z, it.dy, it.result)
      }
      val ceilings = accepted.values.count { it == Kind.CEILING }
      val peak = detection.recordedPeak
      val cacheInfo = if (mode == "cached") {
        " ageMs=${(now - metrics.lastClassifiedAt) / 1_000_000L} cachedFloors=${classified?.floors} cachedWalls=${classified?.walls}"
      } else ""
      metrics.event("diag camera=${camera.trackingState} failure=${camera.trackingFailureReason} " +
        "cameraY=$cameraY raw=${raw.size} types=$types states=$states subsumed=$subsumed " +
        "mode=$mode$cacheInfo floors=${surfaces?.floors ?: 0} walls=${surfaces?.walls ?: 0} ceilings=$ceilings " +
        "dropped=${rejected.values.sum()} reasons=$rejected wallChecks=$wallChecks " +
        "floorFound=${detection.floorFound} wallsFound=${peak > 0} peak=$peak " +
        "closed=${detection.roomBounds != null} top=[$largest]")
    } catch (error: Exception) {
      metrics.event("diag mode=$mode error=${error.javaClass.simpleName}")
    }
  }

  // Mirror trackedWall's checks for diagnostics only. These are not classify rejections.
  private fun wallDiagnostic(plane: Plane, floorY: Float): String {
    val pose = plane.centerPose
    val normal = pose.getTransformedAxis(1, 1f)
    val length = hypot(normal[0], normal[2])
    if (length < 0.8f) return "normal"
    val dx = normal[2] / length
    val dz = -normal[0] / length
    val polygon = plane.polygon.duplicate().apply { rewind() }
    val point = FloatArray(6)
    var lo = Float.POSITIVE_INFINITY
    var hi = Float.NEGATIVE_INFINITY
    var bottom = Float.POSITIVE_INFINITY
    var top = Float.NEGATIVE_INFINITY
    while (polygon.remaining() >= 2) {
      point[0] = polygon.get()
      point[2] = polygon.get()
      pose.rotateVector(point, 0, point, 3)
      val span = dx * point[3] + dz * point[5]
      lo = minOf(lo, span)
      hi = maxOf(hi, span)
      bottom = minOf(bottom, pose.ty() + point[4])
      top = maxOf(top, pose.ty() + point[4])
    }
    return when {
      hi - lo < 0.6f -> "width"
      top - bottom < 0.7f -> "height"
      top <= floorY + 1.15f -> "top"
      bottom >= floorY + 0.65f -> "bottom"
      else -> "ok"
    }
  }

  private fun acceptBounds(points: List<FloorPoint>?) {
    detection.checkBounds(points)
    if (points != null) stats?.first("bounds")
    stats?.state("boundsCheck", points != null)
    stats?.state("closed", detection.roomBounds != null)
  }

  private fun updateBounds(surfaces: Surfaces?) {
    val floor = surfaces?.floor?.takeIf { it.isTracked() }
    detection.checkFloor(floor != null)
    stats?.state("floorCheck", floor != null)
    stats?.state("floorFound", detection.floorFound)
    if (floor == null) {
      pendingBounds = null
      acceptBounds(null)
      return
    }
    // A skipped check while the worker is busy is not a failed check.
    if (pendingBounds != null || computingBounds.get()) return
    val pose = floor.centerPose
    val floorY = pose.ty()
    val inside = FloorPoint(pose.tx(), pose.tz())
    val walls = surfaces.planes.mapNotNull { (plane, kind) ->
      if (kind != Kind.WALL || !plane.isTracked()) return@mapNotNull null
      trackedWall(plane)?.takeIf { it.top > floorY + 1.15f && it.bottom < floorY + 0.65f }
    }
    val result = BoundsResult()
    pendingBounds = result
    val metrics = stats
    // Only the GL thread submits work. The worker receives immutable geometry, never ARCore objects.
    computingBounds.set(true)
    boundsExecutor.execute {
      try {
        val start = if (metrics != null) System.nanoTime() else 0L
        result.points = liveRoomBounds(walls, inside)
        metrics?.recordBounds(System.nanoTime() - start)
        result.ready = true
      } finally {
        computingBounds.set(false)
      }
    }
  }

  private class Surfaces(
    val planes: List<Pair<Plane, Kind>>,
    val hasTrackedPlane: Boolean,
    val walls: Int,
    val floors: Int,
    val floor: Plane?,
    val ceiling: Plane?,
  )

  private fun Plane.isTracked() = trackingState == TrackingState.TRACKING && subsumedBy == null

  /** Decide which tracked planes are walls, the floor or the ceiling; tables and shelves are skipped. */
  private fun classify(active: Session, cameraY: Float): Surfaces {
    val planes = active.getAllTrackables(Plane::class.java).filter { it.isTracked() }
    // The floor is the lowest large upward-facing plane, well below a hand-held phone.
    val floorY = planes.filter {
      it.type == Plane.Type.HORIZONTAL_UPWARD_FACING && it.extentX * it.extentZ >= 0.3f &&
        it.centerPose.ty() < cameraY - 0.8f
    }.minOfOrNull { it.centerPose.ty() }
    var walls = 0
    var floors = 0
    var floor: Plane? = null
    var ceiling: Plane? = null
    var floorArea = -1f
    var ceilingArea = -1f
    val surfaces = planes.mapNotNull { plane ->
      val y = plane.centerPose.ty()
      val kind = when (plane.type) {
        Plane.Type.VERTICAL -> if (plane.extentX * plane.extentZ >= 0.2f) Kind.WALL else null
        Plane.Type.HORIZONTAL_UPWARD_FACING -> if (floorY != null && y < floorY + 0.12f) Kind.FLOOR else null
        Plane.Type.HORIZONTAL_DOWNWARD_FACING -> if (y > cameraY + 0.4f) Kind.CEILING else null
      }
      when (kind) {
        Kind.WALL -> walls++
        Kind.FLOOR -> {
          floors++
          val area = plane.extentX * plane.extentZ
          if (area > floorArea) {
            floor = plane
            floorArea = area
          }
        }
        Kind.CEILING -> {
          val area = plane.extentX * plane.extentZ
          if (area > ceilingArea) {
            ceiling = plane
            ceilingArea = area
          }
        }
        null -> return@mapNotNull null
      }
      plane to kind
    }
    return Surfaces(surfaces, planes.isNotEmpty(), walls, floors, floor, ceiling)
  }

  private fun drawBackground() {
    glDisable(GL_DEPTH_TEST)
    glDepthMask(false)
    glDisable(GL_BLEND)
    glUseProgram(background)
    glActiveTexture(GL_TEXTURE0)
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture)
    glUniform1i(backgroundCamera, 0)
    quad.rewind()
    uv.rewind()
    glVertexAttribPointer(backgroundPosition, 2, GL_FLOAT, false, 0, quad)
    glVertexAttribPointer(backgroundTexCoord, 2, GL_FLOAT, false, 0, uv)
    glEnableVertexAttribArray(backgroundPosition)
    glEnableVertexAttribArray(backgroundTexCoord)
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    glDisableVertexAttribArray(backgroundPosition)
    glDisableVertexAttribArray(backgroundTexCoord)
  }

  private fun drawSurfaces(
    surfaces: Surfaces, colors: LivePalette, brightness: Float, bounds: List<FloorPoint>?,
  ) {
    glEnable(GL_DEPTH_TEST)
    glDepthFunc(GL_LEQUAL)
    glDepthMask(true)
    glEnable(GL_BLEND)
    // Blend the color but keep the frame opaque so photos come out without transparency.
    glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE)
    glUseProgram(surface)
    glActiveTexture(GL_TEXTURE0)
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture)
    glUniform1i(surfaceCamera, 0)
    glUniformMatrix4fv(viewProjectionUniform, 1, false, viewProjection, 0)
    glUniform2f(viewportUniform, width.toFloat(), height.toFloat())
    glUniform2fv(uvCornersUniform, 4, uvCorners, 0)
    glUniform1f(brightnessUniform, brightness.coerceIn(0.15f, 0.9f))
    val fullFloor = if (bounds != null) surfaces.floor?.takeIf { it.isTracked() } else null
    val fullCeiling = fullFloor?.let { floor ->
      surfaces.ceiling?.takeIf { it.isTracked() && it.centerPose.ty() - floor.centerPose.ty() in 1.8f..6f }
    }
    glEnableVertexAttribArray(surfacePosition)
    for ((plane, kind) in surfaces.planes) {
      if (!plane.isTracked()) continue
      val color = when (kind) {
        Kind.WALL -> colors.wall
        Kind.FLOOR -> colors.floor
        Kind.CEILING -> colors.ceiling ?: continue
      }
      val continuous = when (kind) {
        Kind.FLOOR -> fullFloor
        Kind.CEILING -> fullCeiling
        Kind.WALL -> null
      }
      if (continuous != null && plane !== continuous) continue
      val count = bindMesh(plane, if (continuous != null) bounds else null)
      if (count < 3) continue
      glUniform3f(paint, color[0], color[1], color[2])
      glUniform1f(planks, if (kind == Kind.FLOOR) 1f else 0f)
      glVertexAttribPointer(surfacePosition, 3, GL_FLOAT, false, 0, 0)
      glDrawArrays(GL_TRIANGLE_FAN, 0, count)
    }
    glDisableVertexAttribArray(surfacePosition)
    glBindBuffer(GL_ARRAY_BUFFER, 0)
    glDisable(GL_BLEND)
    glDisable(GL_DEPTH_TEST)
  }

  private class PlaneMesh {
    val buffer = IntArray(1).also { glGenBuffers(1, it, 0) }
    var capacityBytes = 0
    var count = 0
    var dirty = true
    var outline: List<FloorPoint>? = null
    var elevation = 0f

    fun delete() = glDeleteBuffers(1, buffer, 0)
  }

  private fun clearMeshes() {
    for (mesh in meshes.values) mesh.delete()
    meshes.clear()
  }

  private fun discardMissingMeshes(surfaces: Surfaces) {
    if (meshes.isEmpty()) return
    val visible = surfaces.planes.mapTo(HashSet()) { it.first }
    val entries = meshes.entries.iterator()
    while (entries.hasNext()) {
      val entry = entries.next()
      if (entry.key !in visible) {
        entry.value.delete()
        entries.remove()
      }
    }
  }

  private fun bindMesh(plane: Plane, outline: List<FloorPoint>?): Int {
    val mesh = meshes.getOrPut(plane) { PlaneMesh() }
    glBindBuffer(GL_ARRAY_BUFFER, mesh.buffer[0])
    if (outline != null) {
      val elevation = plane.centerPose.ty()
      if (mesh.outline == outline && mesh.elevation == elevation) return mesh.count
      mesh.count = boundaryFan(outline, elevation)
      mesh.elevation = elevation
    } else {
      if (!mesh.dirty && mesh.outline == null) return mesh.count
      mesh.count = stats?.fan.measure { fan(plane) }
    }
    mesh.outline = outline
    mesh.dirty = false
    if (mesh.count < 3) return 0
    val bytes = mesh.count * 3 * Float.SIZE_BYTES
    if (bytes > mesh.capacityBytes) {
      mesh.capacityBytes = bytes * 2
      glBufferData(GL_ARRAY_BUFFER, mesh.capacityBytes, null, GL_DYNAMIC_DRAW)
    }
    glBufferSubData(GL_ARRAY_BUFFER, 0, bytes, vertices)
    return mesh.count
  }

  private fun boundaryFan(bounds: List<FloorPoint>, height: Float): Int {
    vertices.clear()
    for (corner in bounds) vertices.put(corner.x).put(height).put(corner.z)
    vertices.flip()
    return bounds.size
  }

  /** Fill [vertices] with the plane polygon in world space as a triangle fan; returns the vertex count. */
  private fun fan(plane: Plane): Int {
    val polygon = plane.polygon.apply { rewind() }
    val points = polygon.remaining() / 2
    if (points < 3) return 0
    val count = points + 2
    if (vertices.capacity() < count * 3) vertices = floats(count * 3 * 2)
    vertices.clear()
    val pose = plane.centerPose
    local[0] = 0f; local[1] = 0f; local[2] = 0f
    pose.transformPoint(local, 0, world, 0)
    vertices.put(world)
    val firstX = polygon.get(0)
    val firstZ = polygon.get(1)
    while (polygon.remaining() >= 2) {
      local[0] = polygon.get(); local[1] = 0f; local[2] = polygon.get()
      pose.transformPoint(local, 0, world, 0)
      vertices.put(world)
    }
    local[0] = firstX; local[1] = 0f; local[2] = firstZ
    pose.transformPoint(local, 0, world, 0)
    vertices.put(world)
    vertices.flip()
    return count
  }

  private fun capture(): Bitmap? = try {
    val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
    glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
    pixels.rewind()
    val upsideDown = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    upsideDown.copyPixelsFromBuffer(pixels)
    val flip = android.graphics.Matrix().apply { preScale(1f, -1f) }
    Bitmap.createBitmap(upsideDown, 0, 0, width, height, flip, false).also { upsideDown.recycle() }
  } catch (_: Throwable) {
    null
  }

  private fun reportFailure() {
    if (failed) return
    failed = true
    onError()
  }

  private fun program(vertexSource: String, fragmentSource: String): Int {
    val vertex = shader(GL_VERTEX_SHADER, vertexSource)
    val fragment = shader(GL_FRAGMENT_SHADER, fragmentSource)
    val id = glCreateProgram()
    glAttachShader(id, vertex)
    glAttachShader(id, fragment)
    glLinkProgram(id)
    val linked = IntArray(1)
    glGetProgramiv(id, GL_LINK_STATUS, linked, 0)
    check(linked[0] != 0)
    glDeleteShader(vertex)
    glDeleteShader(fragment)
    return id
  }

  private fun shader(type: Int, source: String): Int {
    val id = glCreateShader(type)
    glShaderSource(id, source)
    glCompileShader(id)
    val compiled = IntArray(1)
    glGetShaderiv(id, GL_COMPILE_STATUS, compiled, 0)
    check(compiled[0] != 0)
    return id
  }

  private fun floats(count: Int): FloatBuffer =
    ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

  private companion object {
    val BACKGROUND_VERTEX = """
      attribute vec2 position;
      attribute vec2 texCoord;
      varying vec2 cameraUv;
      void main() { cameraUv = texCoord; gl_Position = vec4(position, 0.0, 1.0); }
    """.trimIndent()

    val BACKGROUND_FRAGMENT = """
      #extension GL_OES_EGL_image_external : require
      precision mediump float;
      varying vec2 cameraUv;
      uniform samplerExternalOES camera;
      void main() { gl_FragColor = texture2D(camera, cameraUv); }
    """.trimIndent()

    val SURFACE_VERTEX = """
      uniform mat4 viewProjection;
      attribute vec3 position;
      varying vec3 world;
      void main() { world = position; gl_Position = viewProjection * vec4(position, 1.0); }
    """.trimIndent()

    // uvCorners maps the screen corners (bottom-left, bottom-right, top-left, top-right) to camera texture
    // coordinates, so each painted pixel can read the real surface behind it.
    val SURFACE_FRAGMENT = """
      #extension GL_OES_EGL_image_external : require
      #ifdef GL_FRAGMENT_PRECISION_HIGH
      precision highp float;
      #else
      precision mediump float;
      #endif
      uniform samplerExternalOES camera;
      uniform vec2 viewport;
      uniform vec2 uvCorners[4];
      uniform vec3 paint;
      uniform float planks;
      uniform float brightness;
      varying vec3 world;

      float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

      void main() {
        vec2 screen = gl_FragCoord.xy / viewport;
        vec2 uv = mix(mix(uvCorners[0], uvCorners[1], screen.x), mix(uvCorners[2], uvCorners[3], screen.x), screen.y);
        vec3 real = texture2D(camera, uv).rgb;
        float light = dot(real, vec3(0.299, 0.587, 0.114));
        float shade = clamp(0.3 + 0.75 * light / brightness, 0.4, 1.3);
        vec3 color = paint;
        if (planks > 0.5) {
          float across = world.z / 0.19;
          float row = floor(across);
          float along = world.x / 1.2 + hash(vec2(row, 3.0));
          float board = floor(along);
          float tone = 0.88 + 0.24 * hash(vec2(row, board));
          float grain = 0.95 + 0.05 * sin(world.x * 40.0 + hash(vec2(board, row)) * 6.2831 + 3.0 * sin(world.z * 60.0));
          float seam = min(min(fract(across), 1.0 - fract(across)) * 0.19, min(fract(along), 1.0 - fract(along)) * 1.2);
          color = paint * tone * grain * mix(0.6, 1.0, smoothstep(0.0015, 0.004, seam));
        }
        gl_FragColor = vec4(color * shade, 0.92);
      }
    """.trimIndent()
  }
}
