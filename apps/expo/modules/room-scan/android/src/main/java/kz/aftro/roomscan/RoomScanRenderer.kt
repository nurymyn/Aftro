package kz.aftro.roomscan

import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.*
import android.opengl.GLSurfaceView
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

internal class RoomScanRenderer(
  private val rotation: () -> Int,
  private val corners: CornerScan?,
  private val onWalls: (Int) -> Unit,
  private val onError: () -> Unit,
) : GLSurfaceView.Renderer {
  @Volatile var session: Session? = null
  private var textureSession: Session? = null
  private var texture = 0
  private var program = 0
  private var position = 0
  private var texCoord = 0
  private var width = 0
  private var height = 0
  private var displayedRotation = -1
  private var uvReady = false
  private val quad = floats(8).apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); rewind() }
  private val uv = floats(8)
  private var origin: FloatArray? = null
  private var wallCount = -1
  private var lastCountTime = 0L
  private var failed = false
  // Access only on the GL thread. A hit must use the displayed frame before the next update.
  private var displayedFrame: Frame? = null

  fun scanResumed() = corners?.resumeMetrics()

  fun tap(x: Float, y: Float) {
    val frame = displayedFrame
    val active = session
    if (frame == null || active == null) {
      corners?.skipped(x to y, "noFrame")
      return
    }
    corners?.update(active, frame, x to y)
  }

  fun undo() = corners?.undo()

  fun pause() {
    displayedFrame = null
    corners?.pause()
    session = null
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
      val vertex = shader(GL_VERTEX_SHADER, """
        attribute vec2 position;
        attribute vec2 texCoord;
        varying vec2 cameraUv;
        void main() { cameraUv = texCoord; gl_Position = vec4(position, 0.0, 1.0); }
      """.trimIndent())
      val fragment = shader(GL_FRAGMENT_SHADER, """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        varying vec2 cameraUv;
        uniform samplerExternalOES camera;
        void main() { gl_FragColor = texture2D(camera, cameraUv); }
      """.trimIndent())
      program = glCreateProgram()
      glAttachShader(program, vertex)
      glAttachShader(program, fragment)
      glLinkProgram(program)
      val linked = IntArray(1)
      glGetProgramiv(program, GL_LINK_STATUS, linked, 0)
      check(linked[0] != 0)
      glDeleteShader(vertex)
      glDeleteShader(fragment)
      position = glGetAttribLocation(program, "position")
      texCoord = glGetAttribLocation(program, "texCoord")
      glUseProgram(program)
      glUniform1i(glGetUniformLocation(program, "camera"), 0)
      textureSession = null
      uvReady = false
      displayedRotation = -1
    } catch (_: Exception) {
      reportFailure()
    }
  }

  override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
    displayedFrame = null
    this.width = width
    this.height = height
    displayedRotation = -1
    glViewport(0, 0, width, height)
  }

  override fun onDrawFrame(gl: GL10?) {
    glClear(GL_COLOR_BUFFER_BIT)
    val active = session ?: return
    if (width == 0 || height == 0 || failed) return
    try {
      if (textureSession !== active) {
        active.setCameraTextureName(texture)
        textureSession = active
      }
      val currentRotation = rotation()
      if (displayedRotation != currentRotation) {
        active.setDisplayGeometry(currentRotation, width, height)
        displayedRotation = currentRotation
      }
      displayedFrame = null
      val frame = active.update()
      if (frame.timestamp == 0L) return
      if (!uvReady || frame.hasDisplayGeometryChanged()) {
        quad.rewind()
        uv.rewind()
        frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad,
          Coordinates2d.TEXTURE_NORMALIZED, uv)
        uvReady = true
      }
      glUseProgram(program)
      glActiveTexture(GL_TEXTURE0)
      glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture)
      quad.rewind()
      uv.rewind()
      glVertexAttribPointer(position, 2, GL_FLOAT, false, 0, quad)
      glVertexAttribPointer(texCoord, 2, GL_FLOAT, false, 0, uv)
      glEnableVertexAttribArray(position)
      glEnableVertexAttribArray(texCoord)
      glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
      if (corners != null) {
        corners.update(active, frame, null)
        displayedFrame = frame
        return
      }
      if (frame.camera.trackingState == TrackingState.TRACKING) origin = frame.camera.pose.translation
      if (frame.timestamp - lastCountTime >= 350_000_000) {
        lastCountTime = frame.timestamp
        val count = if (origin == null) 0 else planes(active).count { wall(it) != null }
        if (count != wallCount) { wallCount = count; onWalls(count) }
      }
    } catch (_: Exception) {
      reportFailure()
    }
  }

  fun scan(): JSONObject? {
    if (corners != null) return corners.finish()
    val active = session ?: return null
    val camera = origin ?: return null
    val planes = planes(active)
    val walls = planes.mapNotNull(::wall).take(32)
    if (walls.size < 3) return null
    val floor = planes.filter { it.type == Plane.Type.HORIZONTAL_UPWARD_FACING && it.centerPose.ty() < camera[1] - 0.45f }
      .maxByOrNull { it.extentX * it.extentZ }?.centerPose?.ty()
    val ceiling = planes.filter { it.type == Plane.Type.HORIZONTAL_DOWNWARD_FACING && it.centerPose.ty() > camera[1] + 0.25f }
      .maxByOrNull { it.extentX * it.extentZ }?.centerPose?.ty()
    return JSONObject().put("engine", "arcore").put("walls", JSONArray(walls))
      .put("origin", JSONObject().put("x", camera[0].toDouble()).put("z", camera[2].toDouble()))
      .put("floor", floor?.toDouble()).put("ceiling", ceiling?.toDouble())
  }

  private fun planes(active: Session) = active.getAllTrackables(Plane::class.java).filter {
    it.subsumedBy == null && it.trackingState == TrackingState.TRACKING
  }

  private fun wall(plane: Plane): JSONObject? {
    val wall = trackedWall(plane) ?: return null
    return JSONObject()
      .put("x1", wall.start.x.toDouble()).put("z1", wall.start.z.toDouble())
      .put("x2", wall.end.x.toDouble()).put("z2", wall.end.z.toDouble())
      .put("bottom", wall.bottom.toDouble()).put("top", wall.top.toDouble())
  }

  private fun reportFailure() {
    if (failed) return
    failed = true
    onError()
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
}
