package kz.aftro.roomscan

import android.graphics.Bitmap
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.google.ar.core.Coordinates2d
import com.google.ar.core.LightEstimate
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** One finish as RGB values in 0..1. Without a palette the room is shown as it is. */
internal class LivePalette(val wall: FloatArray, val floor: FloatArray, val ceiling: FloatArray?)

internal data class LiveStatus(val tracking: Boolean, val walls: Int, val floors: Int, val fullFloor: Boolean)

/**
 * Draws the ARCore camera image and repaints detected walls, floor and ceiling.
 * Each painted pixel keeps the brightness of the real surface behind it,
 * so lamps, daylight and shadows stay visible on the new finish.
 */
internal class LiveCameraRenderer(
  private val rotation: () -> Int,
  private val onStatus: (LiveStatus) -> Unit,
  private val onPhoto: (Bitmap?) -> Unit,
  private val onError: () -> Unit,
) : GLSurfaceView.Renderer {
  @Volatile var session: Session? = null
  @Volatile var palette: LivePalette? = null
  @Volatile var comparing = false
  @Volatile private var photoRequested = false
  private var textureSession: Session? = null
  private var texture = 0
  private var background = 0
  private var backgroundPosition = 0
  private var backgroundTexCoord = 0
  private var surface = 0
  private var surfacePosition = 0
  private var width = 0
  private var height = 0
  private var displayedRotation = -1
  private var uvReady = false
  private val quad = floats(8).apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }
  private val uv = floats(8)
  private val uvCorners = FloatArray(8)
  private var vertices = floats(3 * 128)
  private val local = FloatArray(3)
  private val world = FloatArray(3)
  private val view = FloatArray(16)
  private val projection = FloatArray(16)
  private val viewProjection = FloatArray(16)
  private var lastStatusTime = 0L
  private var lastStatus: LiveStatus? = null
  private data class Coverage(val corners: List<FloorPoint>, val floorY: Float, val ceilingY: Float?)
  private var coverage: Coverage? = null
  private var highestCameraY: Float? = null
  private var failed = false

  fun requestPhoto() {
    photoRequested = true
  }

  override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
    try {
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
    glDepthMask(true)
    glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
    val active = session ?: return
    if (width == 0 || height == 0 || failed) return
    try {
      if (textureSession !== active) {
        active.setCameraTextureName(texture)
        textureSession = active
        coverage = null
        highestCameraY = null
      }
      val currentRotation = rotation()
      if (displayedRotation != currentRotation) {
        active.setDisplayGeometry(currentRotation, width, height)
        displayedRotation = currentRotation
      }
      val frame = active.update()
      if (frame.timestamp == 0L) return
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
      var walls = 0
      var floors = 0
      if (tracking) {
        camera.getViewMatrix(view, 0)
        camera.getProjectionMatrix(projection, 0, 0.05f, 60f)
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
        val estimate = frame.lightEstimate
        val brightness = if (estimate.state == LightEstimate.State.VALID) estimate.pixelIntensity else 0.5f
        val cameraY = camera.pose.ty()
        val referenceY = maxOf(highestCameraY ?: cameraY, cameraY)
        highestCameraY = referenceY
        val position = FloorPoint(camera.pose.tx(), camera.pose.tz())
        val previous = coverage
        if (previous != null && !containsRoomPoint(previous.corners, position, 0.5f)) coverage = null
        val surfaces = classify(active, cameraY, referenceY)
        walls = surfaces.count { it.second === Kind.WALL }
        floors = surfaces.count { it.second === Kind.FLOOR }
        if (frame.timestamp - lastStatusTime >= 400_000_000) updateCoverage(surfaces, position)
        val colors = palette
        if (colors != null && !comparing) drawSurfaces(surfaces, colors, brightness)
      }
      if (photoRequested) {
        photoRequested = false
        onPhoto(capture())
      }
      if (frame.timestamp - lastStatusTime >= 400_000_000) {
        lastStatusTime = frame.timestamp
        val status = LiveStatus(tracking, walls, if (coverage != null) maxOf(1, floors) else floors, tracking && coverage != null)
        if (status != lastStatus) {
          lastStatus = status
          onStatus(status)
        }
      }
    } catch (_: Exception) {
      reportFailure()
    }
  }

  private enum class Kind { WALL, FLOOR, CEILING }

  private fun largest(surfaces: List<Pair<Plane, Kind>>, kind: Kind): Plane? =
    surfaces.filter { it.second === kind }.maxByOrNull { it.first.extentX * it.first.extentZ }?.first

  private fun updateCoverage(surfaces: List<Pair<Plane, Kind>>, position: FloorPoint) {
    val floor = largest(surfaces, Kind.FLOOR)?.centerPose ?: return
    val seenWalls = surfaces.mapNotNull { (plane, kind) -> if (kind === Kind.WALL) trackedWall(plane) else null }
      .filter { wall -> wall.top > floor.ty() + 1.15f && wall.bottom < floor.ty() + 0.65f }
    val corners = liveRoomBounds(seenWalls, position)
      ?: liveRoomBounds(seenWalls, FloorPoint(floor.tx(), floor.tz()))
      ?: return
    if (!containsRoomPoint(corners, position, 0.5f)) return
    val ceilingY = largest(surfaces, Kind.CEILING)?.centerPose?.ty()
      ?.takeIf { it - floor.ty() in 1.8f..6f }
    val previousCeiling = coverage?.takeIf { kotlin.math.abs(it.floorY - floor.ty()) < 0.15f }?.ceilingY
    coverage = Coverage(corners, floor.ty(), ceilingY ?: previousCeiling)
  }

  /** Decide which tracked planes are walls, the floor or the ceiling; tables and shelves are skipped. */
  private fun classify(active: Session, cameraY: Float, referenceY: Float): List<Pair<Plane, Kind>> {
    val planes = active.getAllTrackables(Plane::class.java).filter {
      it.subsumedBy == null && it.trackingState == TrackingState.TRACKING
    }
    // The floor is the lowest large upward-facing plane, well below a hand-held phone.
    val floorY = planes.filter {
      it.type == Plane.Type.HORIZONTAL_UPWARD_FACING && it.extentX * it.extentZ >= 0.3f &&
        it.centerPose.ty() < referenceY - 0.8f
    }.minOfOrNull { it.centerPose.ty() }
    return planes.mapNotNull { plane ->
      val y = plane.centerPose.ty()
      val kind = when (plane.type) {
        Plane.Type.VERTICAL -> if (plane.extentX * plane.extentZ >= 0.2f) Kind.WALL else null
        Plane.Type.HORIZONTAL_UPWARD_FACING -> if (floorY != null && y < floorY + 0.12f) Kind.FLOOR else null
        Plane.Type.HORIZONTAL_DOWNWARD_FACING -> if (y > cameraY + 0.4f) Kind.CEILING else null
      }
      kind?.let { plane to it }
    }
  }

  private fun drawBackground() {
    glDisable(GL_DEPTH_TEST)
    glDepthMask(false)
    glDisable(GL_BLEND)
    glUseProgram(background)
    glActiveTexture(GL_TEXTURE0)
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture)
    glUniform1i(glGetUniformLocation(background, "camera"), 0)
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

  private fun drawSurfaces(surfaces: List<Pair<Plane, Kind>>, colors: LivePalette, brightness: Float) {
    glEnable(GL_DEPTH_TEST)
    glDepthFunc(GL_LEQUAL)
    glDepthMask(true)
    glEnable(GL_BLEND)
    // Blend the color but keep the frame opaque so photos come out without transparency.
    glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE)
    glUseProgram(surface)
    glActiveTexture(GL_TEXTURE0)
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture)
    glUniform1i(glGetUniformLocation(surface, "camera"), 0)
    glUniformMatrix4fv(glGetUniformLocation(surface, "viewProjection"), 1, false, viewProjection, 0)
    glUniform2f(glGetUniformLocation(surface, "viewport"), width.toFloat(), height.toFloat())
    glUniform2fv(glGetUniformLocation(surface, "uvCorners"), 4, uvCorners, 0)
    glUniform1f(glGetUniformLocation(surface, "brightness"), brightness.coerceIn(0.15f, 0.9f))
    val paint = glGetUniformLocation(surface, "paint")
    val planks = glGetUniformLocation(surface, "planks")
    fun draw(kind: Kind, color: FloatArray, count: Int) {
      if (count < 3) return
      glUniform3f(paint, color[0], color[1], color[2])
      glUniform1f(planks, if (kind == Kind.FLOOR) 1f else 0f)
      vertices.rewind()
      glVertexAttribPointer(surfacePosition, 3, GL_FLOAT, false, 0, vertices)
      glEnableVertexAttribArray(surfacePosition)
      glDrawArrays(GL_TRIANGLE_FAN, 0, count)
      glDisableVertexAttribArray(surfacePosition)
    }
    val room = coverage
    for ((plane, kind) in surfaces) {
      val color = when (kind) {
        Kind.WALL -> colors.wall
        Kind.FLOOR -> if (room == null) colors.floor else continue
        Kind.CEILING -> if (room?.ceilingY == null) colors.ceiling ?: continue else continue
      }
      draw(kind, color, fan(plane))
    }
    if (room != null) {
      draw(Kind.FLOOR, colors.floor, boundaryFan(room.corners, room.floorY))
      if (room.ceilingY != null && colors.ceiling != null) {
        draw(Kind.CEILING, colors.ceiling, boundaryFan(room.corners, room.ceilingY))
      }
    }
    glDisable(GL_BLEND)
    glDisable(GL_DEPTH_TEST)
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
