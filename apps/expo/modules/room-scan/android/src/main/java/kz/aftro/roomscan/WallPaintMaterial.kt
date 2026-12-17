package kz.aftro.roomscan

import android.opengl.GLES30 as G
import android.util.Log

internal enum class Laminate { NONE, LIGHT, DARK }

internal class WallPaintMaterial(private val projection: WallPaintProjection?) {
  @Volatile var style = Laminate.NONE
  @Volatile var height = 1.4f
  @Volatile var scale = 1f
  @Volatile var floorSelected = false
  @Volatile private var received = false
  val ready get() = received && projection != null
  private val latest = FloatArray(9)
  private val rotation = FloatArray(9)
  private var matrixLocation = -1
  private var paramsLocation = -1
  private var lastReport = 0L
  private val prep = PaintTimes()
  val drawGpu = PaintTimes()

  fun orientation(matrix: FloatArray) {
    synchronized(latest) { matrix.copyInto(latest) }
    received = true
  }

  fun create(program: Int) {
    matrixLocation = G.glGetUniformLocation(program, "floorRay")
    paramsLocation = G.glGetUniformLocation(program, "boards")
  }

  fun configure(geometry: WallPaintGeometry, display: Int) {
    projection?.configure(geometry, display)
  }

  fun bind(hasFloor: Boolean): Boolean {
    val kind = style
    val enabled = kind != Laminate.NONE && ready
    val start = System.nanoTime()
    if (projection != null && received) {
      synchronized(latest) { latest.copyInto(rotation) }
      projection.update(rotation, hasFloor || floorSelected)
      if (enabled) {
        G.glUniformMatrix3fv(matrixLocation, 1, false, projection.rays, 0)
        G.glUniform3f(paramsLocation, kind.ordinal.toFloat(), height, scale)
        prep.add(System.nanoTime() - start)
        if (start - lastReport >= 1_000_000_000L) {
          Log.d("AftroPaint", "material=$kind heightM=$height scale=$scale " +
            "fovDeg=${projection.fovX}x${projection.fovY} materialPrepMs=${prep.summary()} " +
            "materialDrawGpuMs=${drawGpu.summary()}")
          lastReport = start
        }
      }
    }
    if (!enabled) G.glUniform3f(paramsLocation, 0f, 1f, 1f)
    return enabled
  }

  companion object {
    const val GLSL = """
      uniform mat3 floorRay;
      uniform vec3 boards; // style, camera height in metres, board scale
      float timberHash(vec2 p) {
        vec3 v = fract(p.xyx * vec3(.1031,.1030,.0973));
        v += dot(v, v.yzx + 33.33);
        return fract((v.x+v.y)*v.z);
      }
      vec3 laminate(vec2 p, float detail) {
        float across = p.x / .19;
        float row = floor(across);
        float along = p.y / 1.2 + timberHash(vec2(row,3.0));
        float board = floor(along);
        float tone = .88 + .24 * timberHash(vec2(row,board));
        float grain = .95 + .05 * sin(p.y*40. + timberHash(vec2(board,row))*6.2831 + 3.*sin(p.x*60.));
        vec2 edge = .5 - abs(fract(vec2(across,along)) - .5);
        float seam = min(edge.x*.19,edge.y*1.2);
        vec3 base = boards.x < 1.5 ? vec3(217.,189.,147.)/255. : vec3(163.,120.,85.)/255.;
        return base * mix(1.,tone*grain,detail) * mix(.65,1.,smoothstep(.0015,.004,seam));
      }
    """
  }
}
