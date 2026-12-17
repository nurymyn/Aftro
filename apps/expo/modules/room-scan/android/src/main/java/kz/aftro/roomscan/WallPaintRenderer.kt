package kz.aftro.roomscan

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES30 as G
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import android.os.PowerManager

internal class WallPaintRenderer(
  private val view: GLSurfaceView,
  private val cameraWidth: Int,
  private val cameraHeight: Int,
  private val sensor: Int,
  val material: WallPaintMaterial,
  private val ready: (SurfaceTexture) -> Unit
) : GLSurfaceView.Renderer {
  private val worker = Executors.newSingleThreadExecutor()
  private val lightingWorker = Executors.newSingleThreadExecutor()
  private val shadeBusy = AtomicBoolean()
  private val metrics = WallPaintMetrics(view.context.getSystemService(PowerManager::class.java))
  private val timer = PaintGpuTimer(metrics.gpu)
  private val previewSize = "${cameraWidth}x$cameraHeight"
  @Volatile var tiltDown = 0f
  @Volatile var cameraFps = 0f
  private var longSide = 320
  private var requestedSide = 320
  class Finish(@Volatile var color: Int, @Volatile var dense: Boolean, @Volatile var detail: Float) {
    @Volatile var strength = .95f
  }
  val wall = Finish(0xff8acafa.toInt(),true,.15f)
  val floor = Finish(0xffe29a77.toInt(),false,.8f)
  @Volatile var debug = false
  @Volatile var wallSeeds = 0
    private set
  @Volatile var floorSeeds = 0
    private set
  private var wallTint = 0
  private var floorTint = 0
  private var wallMode = 0
  private var floorMode = 0
  private var debugMode = 0
  private var seam = 0
  private lateinit var seamValues: java.nio.FloatBuffer
  private val masks = intArrayOf(0,0)
  private val shades = intArrayOf(0,0)
  private val maskSizes = intArrayOf(0,0)
  private val shadeSizes = intArrayOf(0,0)
  private val available = AtomicBoolean()
  private val busy = AtomicBoolean()
  private lateinit var screen: FloatArray
  private lateinit var geometry: WallPaintGeometry
  private var displayDegrees = -1
  private val transform = Matrix4()
  private val combined = Matrix4()
  private var program = 0
  private var camera = 0
  private var target = 0
  private var framebuffer = 0
  private var pack = 0
  private var fence = 0L
  private val budget = PaintBudget()
  private var logTransform = true
  private lateinit var shadows: Array<WallPaintShadow>
  private lateinit var shadowBytes: ByteBuffer
  private var matrix = 0
  private var paint = 0
  private var width = 0
  private var height = 0
  private var hasFrame = false
  private lateinit var source: SurfaceTexture
  private lateinit var region: WallPaintRegion
  private lateinit var pixels: ByteBuffer
  private lateinit var alpha: ByteBuffer
  private var revision = 0
  @Volatile private var closed = false
  fun startMeasurement() = metrics.startMeasurement(budget)

  fun close() {
    closed = true
    metrics.close()
    worker.execute { lightingWorker.shutdown() }
    worker.shutdown()
  }

  // Called on the GL thread. Worker jobs and mask uploads remain ordered.
  fun seed(x: Float, y: Float, mode: PaintMode) {
    if (!hasFrame || closed) return
    val (i, j) = geometry.analysis(x, y)
    edit("tap mode=$mode x=$i y=$j") { it.add(i,j,mode) }
  }

  fun rememberFinish(restore: () -> Unit) {
    if (!::region.isInitialized || closed) return
    val current = region
    worker.execute { current.rememberFinish { view.post { if (!closed) restore() } } }
  }

  fun undo() = edit("undo") { it.undo() }
  fun reset(mode: PaintMode?) = edit("reset target=$mode") { it.reset(mode) }

  private fun edit(action: String, change: (WallPaintRegion) -> Unit) {
    if (!::region.isInitialized || closed) return
    val current = region
    revision++
    worker.execute {
      change(current)
      wallSeeds = current.wallSeeds
      floorSeeds = current.floorSeeds
      val point = if (action.startsWith("tap")) "layer=${current.lastLayer} number=${current.pointNumber}" else ""
      Log.d("AftroPaint","action=$action $point wallSeeds=$wallSeeds floorSeeds=$floorSeeds")
    }
  }

  override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
    timer.create()
    hasFrame = false
    available.set(false)
    fence = 0
    program = G.glCreateProgram()
    for ((type, code) in listOf(G.GL_VERTEX_SHADER to VERTEX, G.GL_FRAGMENT_SHADER to FRAGMENT)) {
      val shader = G.glCreateShader(type)
      G.glShaderSource(shader, code)
      G.glCompileShader(shader)
      val status = IntArray(1)
      G.glGetShaderiv(shader, G.GL_COMPILE_STATUS, status, 0)
      check(status[0] != 0) { G.glGetShaderInfoLog(shader) }
      G.glAttachShader(program, shader)
      G.glDeleteShader(shader)
    }
    G.glLinkProgram(program)
    val linked = IntArray(1)
    G.glGetProgramiv(program, G.GL_LINK_STATUS, linked, 0)
    check(linked[0] != 0) { G.glGetProgramInfoLog(program) }
    G.glUseProgram(program)
    matrix = G.glGetUniformLocation(program, "transform")
    fun location(name: String) = G.glGetUniformLocation(program,name)
    material.create(program)
    wallMode = location("wallMode")
    floorMode = location("floorMode")
    wallTint = location("wallTint")
    floorTint = location("floorTint")
    debugMode = location("diagnostic")
    paint = location("paint")
    G.glUniform1i(location("cameraImage"), 0)
    G.glBindVertexArray(generate(G::glGenVertexArrays))
    camera = texture(GL_TEXTURE_EXTERNAL_OES)
    target = texture(G.GL_TEXTURE_2D)
    for (k in 0..1) {
      val layer = if (k==0) "wall" else "floor"
      G.glUniform1i(location(layer+"Mask"), 1+k)
      G.glUniform1i(location(layer+"Shadow"), 3+k)
      masks[k] = texture(G.GL_TEXTURE_2D)
      shades[k] = texture(G.GL_TEXTURE_2D)
    }
    G.glUniform1i(location("seam"),5)
    seam = texture(G.GL_TEXTURE_2D)
    G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MIN_FILTER, G.GL_NEAREST)
    G.glTexParameteri(G.GL_TEXTURE_2D, G.GL_TEXTURE_MAG_FILTER, G.GL_NEAREST)
    pack = generate(G::glGenBuffers)
    framebuffer = generate(G::glGenFramebuffers)
    G.glPixelStorei(G.GL_UNPACK_ALIGNMENT, 1)
    source = SurfaceTexture(camera).apply {
      setDefaultBufferSize(cameraWidth, cameraHeight)
      setOnFrameAvailableListener {
        if (!closed) {
          available.set(true)
          view.requestRender()
        }
      }
    }
    ready(source)
  }

  override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
    configure(w,h,null)
  }

  private fun configure(w: Int, h: Int, previous: WallPaintRegion?) {
    width = w
    height = h
    displayDegrees = (view.display?.rotation ?: 0) * 90
    val g = WallPaintGeometry(cameraWidth, cameraHeight, w, h, sensor, displayDegrees, longSide)
    material.configure(g, displayDegrees)
    geometry = g
    screen = g.matrix()
    val x = g.analysisW
    val y = g.analysisH
    Log.d("AftroPaint", "preview=${cameraWidth}x$cameraHeight view=${w}x$h " +
      "sensorOrientation=$sensor displayRotation=$displayDegrees rotation=${g.rotation} " +
      "scaleX=${g.scale} scaleY=${g.scale} uvX=${g.cropX} uvY=${g.cropY} analysis=${x}x$y")
    revision++
    logTransform = true
    shadows = Array(2) { WallPaintShadow(x,y) }
    seamValues = ByteBuffer.allocateDirect(x*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    G.glBindTexture(G.GL_TEXTURE_2D,seam)
    G.glTexImage2D(G.GL_TEXTURE_2D,0,G.GL_R32F,x,1,0,G.GL_RED,G.GL_FLOAT,seamValues)
    shadowBytes = ByteBuffer.allocateDirect(x*y)
    val next = WallPaintRegion(x, y)
    region = next
    pixels = ByteBuffer.allocateDirect(x*y*4).order(ByteOrder.nativeOrder())
    alpha = ByteBuffer.allocateDirect(x*y)
    if (previous == null) {
      wallSeeds = 0
      floorSeeds = 0
      shadeSizes.fill(0)
      maskSizes.fill(0)
      uploadMasks(next)
      for (k in 0..1) uploadShade(k,shadows[k])
    } else {
      // Keep the old normalized textures until the first resized result.
      worker.execute { next.inherit(previous) }
    }
    G.glBindTexture(G.GL_TEXTURE_2D, target)
    G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_RGBA8, x, y, 0, G.GL_RGBA, G.GL_UNSIGNED_BYTE, null)
    G.glBindFramebuffer(G.GL_FRAMEBUFFER, framebuffer)
    G.glFramebufferTexture2D(G.GL_FRAMEBUFFER, G.GL_COLOR_ATTACHMENT0, G.GL_TEXTURE_2D, target, 0)
    check(G.glCheckFramebufferStatus(G.GL_FRAMEBUFFER) == G.GL_FRAMEBUFFER_COMPLETE)
    G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
    if (fence != 0L) G.glDeleteSync(fence)
    fence = 0
    G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, pack)
    G.glBufferData(G.GL_PIXEL_PACK_BUFFER, pixels.capacity(), null, G.GL_STREAM_READ)
    G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, 0)
  }

  override fun onDrawFrame(gl: GL10?) {
    if (closed) return
    if ((view.display?.rotation ?: 0) * 90 != displayDegrees) {
      onSurfaceChanged(gl, width, height)
    }
    if (requestedSide != longSide && !busy.get() && fence == 0L) {
      Log.d("AftroPaint","analysisSwitch=$longSide->$requestedSide")
      metrics.switched()
      longSide = requestedSide
      configure(width, height, region)
    }
    val fresh = available.getAndSet(false)
    if (fresh) {
      source.updateTexImage()
      source.getTransformMatrix(transform)
      if (logTransform) Log.d("AftroPaint","producer=${transform.contentToString()} orientedCrop=${geometry.crop}")
      geometry.normalize(transform)
      Matrix.multiplyMM(combined, 0, transform, 0, screen, 0)
      if (logTransform) {
        val sx = width / kotlin.math.hypot(combined[0]*cameraWidth, combined[1]*cameraHeight)
        val sy = height / kotlin.math.hypot(combined[4]*cameraWidth, combined[5]*cameraHeight)
        Log.d("AftroPaint","effectiveX=$sx effectiveY=$sy")
        if (kotlin.math.abs(sx/sy-1) > .01f) Log.w("AftroPaint","Unequal scale $sx $sy")
        logTransform = false
      }
      hasFrame = true
    }
    if (!hasFrame) return
    if (fence != 0L && !busy.get()) collect()
    G.glUniformMatrix4fv(matrix, 1, false, combined, 0)
    for (k in 0..1) {
      G.glActiveTexture(G.GL_TEXTURE1+k)
      G.glBindTexture(G.GL_TEXTURE_2D,masks[k])
      G.glActiveTexture(G.GL_TEXTURE3+k)
      G.glBindTexture(G.GL_TEXTURE_2D,shades[k])
    }
    G.glActiveTexture(G.GL_TEXTURE5)
    G.glBindTexture(G.GL_TEXTURE_2D,seam)
    G.glActiveTexture(G.GL_TEXTURE0)
    G.glBindTexture(GL_TEXTURE_EXTERNAL_OES, camera)
    val now = System.nanoTime()
    if (fresh && budget.accept(now, fence != 0L || requestedSide != longSide)) {
      G.glBindFramebuffer(G.GL_FRAMEBUFFER, framebuffer)
      draw(region.width, region.height, false)
      G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, pack)
      G.glReadPixels(0, 0, region.width, region.height, G.GL_RGBA, G.GL_UNSIGNED_BYTE, 0)
      G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, 0)
      fence = G.glFenceSync(G.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
      G.glBindFramebuffer(G.GL_FRAMEBUFFER, 0)
    }
    val wood = material.bind(floorSeeds > 0)
    timer.begin(if (wood) material.drawGpu else null)
    val submitted = System.nanoTime()
    finish(wall,wallMode,wallTint)
    finish(floor,floorMode,floorTint)
    G.glUniform1i(debugMode,if (debug) 1 else 0)
    draw(width, height, true)
    metrics.draw.add(System.nanoTime()-submitted)
    timer.end()
  }

  private fun finish(settings: Finish, mode: Int, tint: Int) {
    val c = settings.color
    G.glUniform3f(mode, if (settings.dense) 1f else 0f, settings.detail.coerceIn(0f,1f),
      settings.strength.coerceIn(0f,1f))
    G.glUniform3f(tint, ((c shr 16) and 255)/255f, ((c shr 8) and 255)/255f, (c and 255)/255f)
  }

  private fun draw(w: Int, h: Int, painted: Boolean) {
    G.glViewport(0, 0, w, h)
    G.glUniform1i(paint, if (painted) 1 else 0)
    G.glDrawArrays(G.GL_TRIANGLE_STRIP, 0, 4)
  }

  // Never wait for GPU readback. Poll the fence on the next preview frame.
  private fun collect() {
    val result = G.glClientWaitSync(fence, 0, 0)
    if (result == G.GL_TIMEOUT_EXPIRED) return
    G.glDeleteSync(fence)
    fence = 0
    if (result == G.GL_WAIT_FAILED) return
    val copyStart = System.nanoTime()
    G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, pack)
    val data = G.glMapBufferRange(G.GL_PIXEL_PACK_BUFFER, 0, pixels.capacity(), G.GL_MAP_READ_BIT)
    if (data is ByteBuffer) {
      pixels.clear()
      pixels.put(data)
      pixels.rewind()
    }
    val valid = data != null && G.glUnmapBuffer(G.GL_PIXEL_PACK_BUFFER)
    G.glBindBuffer(G.GL_PIXEL_PACK_BUFFER, 0)
    if (!valid || closed) return
    val current = region
    metrics.readback.add(System.nanoTime()-copyStart)
    val lighting = shadows
    val geo = geometry
    val input = pixels
    val version = revision
    busy.set(true)
    worker.execute {
      val start = System.nanoTime()
      val tilt = tiltDown
      current.tiltDown = tilt
      current.process(input)
      // At most one lighting job. It owns both snapshots, never the analysis buffers.
      val wallLight = wall.dense && current.wallSeeds > 0
      val floorLight = (floor.dense || material.style != Laminate.NONE) && current.floorSeeds > 0
      if ((wallLight || floorLight) && shadeBusy.compareAndSet(false,true)) {
        if (wallLight) {
          current.luma.copyInto(lighting[0].luma)
          current.mask.copyInto(lighting[0].mask)
        }
        if (floorLight) {
          current.luma.copyInto(lighting[1].luma)
          current.floorMask.copyInto(lighting[1].mask)
        }
        lightingWorker.execute {
          val prepareStart = System.nanoTime()
          if (wallLight) lighting[0].process()
          if (floorLight) lighting[1].process(material.style != Laminate.NONE)
          metrics.prep.add(System.nanoTime() - prepareStart)
          if (!closed) view.queueEvent {
            if (!closed && version == revision) {
              val uploadStart = System.nanoTime()
              if (wallLight) uploadShade(0,lighting[0])
              if (floorLight) uploadShade(1,lighting[1])
              metrics.upload.add(System.nanoTime() - uploadStart)
            }
            shadeBusy.set(false)
          }
        }
      }
      val elapsed = System.nanoTime()-start
      val change = metrics.record(current, start, elapsed, geo, cameraFps, previewSize, budget, tilt)
      if (!closed) view.queueEvent {
        if (change != null) requestedSide = change
        if (!closed && version == revision) {
          val uploadStart = System.nanoTime()
          uploadMasks(current)
          metrics.upload.add(System.nanoTime() - uploadStart)
        }
        busy.set(false)
      }
    }
  }

  private fun uploadMasks(current: WallPaintRegion) {
    for (k in 0..1) {
      alpha.clear()
      alpha.put(if (k==0) current.mask else current.floorMask)
      alpha.rewind()
      maskSizes[k] = uploadR8(masks[k],maskSizes[k],alpha)
    }
    if (debug) {
      seamValues.clear()
      for (row in current.line) seamValues.put(row.toFloat()/current.height)
      seamValues.rewind()
      G.glBindTexture(G.GL_TEXTURE_2D,seam)
      G.glTexSubImage2D(G.GL_TEXTURE_2D,0,0,0,current.width,1,G.GL_RED,G.GL_FLOAT,seamValues)
    }
  }

  private fun uploadShade(k: Int, lighting: WallPaintShadow) {
    shadowBytes.clear()
    shadowBytes.put(lighting.map)
    shadowBytes.rewind()
    shadeSizes[k] = uploadR8(shades[k],shadeSizes[k],shadowBytes)
  }

  private fun uploadR8(texture: Int, previous: Int, bytes: ByteBuffer): Int {
    G.glBindTexture(G.GL_TEXTURE_2D, texture)
    val size = region.width * region.height
    if (size != previous) {
      G.glTexImage2D(G.GL_TEXTURE_2D, 0, G.GL_R8, region.width, region.height, 0,
        G.GL_RED, G.GL_UNSIGNED_BYTE, bytes)
    } else {
      G.glTexSubImage2D(G.GL_TEXTURE_2D, 0, 0, 0, region.width, region.height,
        G.GL_RED, G.GL_UNSIGNED_BYTE, bytes)
    }
    return size
  }

  private fun generate(make: (Int, IntArray, Int) -> Unit): Int =
    IntArray(1).also { make(1, it, 0) }[0]

  private fun texture(type: Int): Int {
    val id = generate(G::glGenTextures)
    G.glBindTexture(type, id)
    G.glTexParameteri(type, G.GL_TEXTURE_MIN_FILTER, G.GL_LINEAR)
    G.glTexParameteri(type, G.GL_TEXTURE_MAG_FILTER, G.GL_LINEAR)
    G.glTexParameteri(type, G.GL_TEXTURE_WRAP_S, G.GL_CLAMP_TO_EDGE)
    G.glTexParameteri(type, G.GL_TEXTURE_WRAP_T, G.GL_CLAMP_TO_EDGE)
    return id
  }

  companion object {
    private fun Matrix4() = FloatArray(16)
    private const val VERTEX = """#version 300 es
      uniform mat4 transform;
      out vec2 uv;
      out vec2 cameraUV;
      void main() {
        uv = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
        cameraUV = (transform * vec4(uv, 0., 1.)).xy;
        gl_Position = vec4(2. * uv - 1., 0., 1.);
      }"""
    private const val FRAGMENT = """#version 300 es
      #extension GL_OES_EGL_image_external_essl3 : require
      precision highp float;
      uniform samplerExternalOES cameraImage;
      uniform sampler2D wallMask, floorMask, wallShadow, floorShadow;
      uniform highp sampler2D seam;
      uniform vec3 wallMode, floorMode, wallTint, floorTint;
      uniform bool diagnostic;
      ${WallPaintShadow.GLSL}
      ${WallPaintMaterial.GLSL}
      uniform bool paint;

      in vec2 uv;
      in vec2 cameraUV;
      out vec4 outputColor;
      float lightness(vec3 c) {
        return .5 * (max(max(c.r,c.g),c.b) + min(min(c.r,c.g),c.b));
      }
      void main() {
        vec3 rgb = texture(cameraImage, cameraUV).rgb;
        if (paint) {
          vec2 coverage = vec2(texture(wallMask, uv).r, texture(floorMask, uv).r);
          bool ground = coverage.y > coverage.x;
          vec3 mode = ground ? floorMode : wallMode;
          vec3 tint = ground ? floorTint : wallTint;
          // Only the strongest layer contributes to the preview, even across a filtered seam.
          float l = lightness(rgb);
          float t = lightness(tint);
          l = mix(l, t, ground ? (1.-mode.y)*.45 : (1.-mode.y)*.212);
          vec3 chroma = (tint - vec3(t)) / max(.001,min(t,1.-t));
          float sat = max(max(abs(chroma.r), abs(chroma.g)), abs(chroma.b));
          vec3 dyed = vec3(l) + chroma * min(1.35, 1./max(.001,sat)) * min(l,1.-l);
          if (mode.x > .5) {
            float shadow = ground ? texture(floorShadow,uv).r : texture(wallShadow,uv).r;
            dyed = denseColor(rgb,tint,mode.y,shadow);
          }
          float a = max(coverage.x,coverage.y);
          // Derivatives are in full-resolution screen pixels. Only fetch extra
          // camera samples near a spatial transition, not during a uniform fade.
          vec2 slope = vec2(dFdx(a), dFdy(a));
          float rate = length(slope);
          vec2 du = dFdx(cameraUV);
          vec2 dv = dFdy(cameraUV);
          float gray = dot(rgb, vec3(.299,.587,.114));
          float grad = fwidth(gray);
          float alpha = a;
          if (a > .005 && a < .995 && rate > .008) {
            vec2 normal = slope / rate;
            vec2 offset = (normal.x * du + normal.y * dv) * clamp(.85 / rate, 2., 16.);
            vec3 inside = texture(cameraImage, clamp(cameraUV + offset,0.,1.)).rgb;
            vec3 outside = texture(cameraImage, clamp(cameraUV - offset,0.,1.)).rgb;
            float contrast = length(inside - outside);
            float confidence = smoothstep(.045, .22, contrast);
            float vote = clamp((length(rgb-outside) - length(rgb-inside)) /
                               max(contrast,.001), -1., 1.);
            float adjusted = clamp(a + .32 * confidence * vote, 0., 1.);
            float feather = clamp(.95 * rate + min(.08, .4*grad), .045, .25);
            alpha = mix(adjusted, smoothstep(.5-feather,.5+feather,adjusted), .82);
          }
          if (ground && boards.x > .5 && alpha > .001) {
            vec3 ray = floorRay * vec3(uv * 2. - 1., 1.);
            float down = -ray.z;
            alpha *= smoothstep(.06,.12,down);
            if (down > .06) {
              vec2 metres = ray.xy * (boards.y / (down * boards.z));
              float lighting = texture(floorShadow,uv).r * (255.0 / 128.0);
              dyed = clamp(laminate(metres, mode.y) * lighting, 0., 1.);
            }
          }
          rgb = mix(rgb, dyed, alpha * mode.z);
          if (diagnostic) {
            vec2 edge = max(vec2(.025),fwidth(coverage)*1.4);
            if (abs(coverage.x-.5) < edge.x) rgb = vec3(.1,.9,1.);
            if (abs(coverage.y-.5) < edge.y) rgb = vec3(1.,.52,.1);
            float limit = texture(seam, vec2(uv.x,.5)).r;
            if (limit > 0. && abs(uv.y-limit) <= 1.8*fwidth(uv.y)) rgb = vec3(1.,1.,.0);
          }
        }
        outputColor = vec4(rgb, 1.);
      }"""
  }
}
