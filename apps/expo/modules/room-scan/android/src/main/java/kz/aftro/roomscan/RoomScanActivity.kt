package kz.aftro.roomscan

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.GestureDetector
import android.view.WindowInsets
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session

internal const val RESULT_SCAN_FAILED = Activity.RESULT_FIRST_USER

class RoomScanActivity : Activity() {
  private lateinit var camera: GLSurfaceView
  private lateinit var renderer: RoomScanRenderer
  private lateinit var status: TextView
  private lateinit var finishScan: Button
  private val byCorners by lazy { intent.getStringExtra("mode") == "corners" }
  private var session: Session? = null
  private var running = false
  private var installRequested = false

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
    status = TextView(this).apply {
      if (byCorners) {
        text = label("findFloor", "Find the floor")
        setLines(3)
      } else text = label("hint", "Move the camera slowly along all four walls.")
      setTextColor(Color.WHITE)
      textSize = 16f
      gravity = Gravity.CENTER
      val pad = (16 * resources.displayMetrics.density).toInt()
      setPadding(pad, pad, pad, pad)
    }
    val cancel = Button(this).apply {
      text = label("cancel", "Cancel")
      setOnClickListener { finish() }
    }
    val undo = Button(this).apply {
      text = label("undo", "Undo point")
      isEnabled = false
      setOnClickListener { camera.queueEvent { renderer.undo() } }
    }
    var cornerCount = 0
    finishScan = Button(this).apply {
      text = label("finish", "Use scan")
      isEnabled = false
      setOnClickListener {
        isEnabled = false
        camera.queueEvent {
          try {
            val scan = renderer.scan()
            runOnUiThread {
              if (scan == null) {
                if (byCorners) isEnabled = cornerCount >= 3
                else status.text = label("hint", "Move the camera slowly along all four walls.")
              } else if (!isFinishing) {
                setResult(RESULT_OK, Intent().putExtra("scan", scan.toString()))
                finish()
              }
            }
          } catch (_: Exception) {
            runOnUiThread { fail() }
          }
        }
      }
    }
    camera = GLSurfaceView(this).apply {
      setEGLContextClientVersion(2)
      preserveEGLContextOnPause = true
    }
    renderer = RoomScanRenderer(
      rotation = { camera.display?.rotation ?: 0 },
      corners = if (!byCorners) null else CornerScan((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) { state ->
        runOnUiThread {
          if (!isFinishing) {
            status.text = label(state.hint, state.hint).replace("{n}", (state.count + 1).toString()) +
              " · " + state.count + "/32"
            cornerCount = state.count
            undo.isEnabled = state.count > 0
            finishScan.isEnabled = state.count >= 3
          }
        }
      },
      onWalls = { count -> runOnUiThread {
        if (!isFinishing) {
          status.text = label("walls", "Wall surfaces detected") + " · " + count
          finishScan.isEnabled = count >= 3
        }
      } },
      onError = { runOnUiThread { fail() } },
    )
    camera.setRenderer(renderer)
    if (byCorners) {
      val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
          val x = e.x
          val y = e.y
          camera.queueEvent { renderer.tap(x, y) }
          camera.performClick()
          return true
        }
      })
      camera.setOnTouchListener { _, event -> gestures.onTouchEvent(event) }
    }
    val actions = LinearLayout(this).apply {
      addView(cancel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
      if (byCorners) addView(undo, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
      addView(finishScan, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }
    layout.addView(status, MATCH_PARENT, WRAP_CONTENT)
    layout.addView(camera, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    layout.addView(actions, MATCH_PARENT, WRAP_CONTENT)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      layout.setOnApplyWindowInsetsListener { view, insets ->
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
      }
    }
    setContentView(layout)
  }

  override fun onResume() {
    super.onResume()
    if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
      fail()
      return
    }
    try {
      if (session == null) {
        val installation = ArCoreApk.getInstance().requestInstall(this, !installRequested)
        if (installation == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
          installRequested = true
          return
        }
        session = Session(this).also { ar ->
          ar.configure(ar.config.apply {
            planeFindingMode = if (byCorners) Config.PlaneFindingMode.HORIZONTAL
              else Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
          })
        }
      }
      val active = checkNotNull(session)
      active.resume()
      renderer.session = active
      renderer.scanResumed()
      running = true
      camera.onResume()
    } catch (_: Exception) {
      fail()
    }
  }

  override fun onPause() {
    if (running) {
      camera.onPause()
      renderer.pause()
      session?.pause()
      running = false
    }
    super.onPause()
  }

  override fun onDestroy() {
    session?.close()
    super.onDestroy()
  }

  private fun fail() {
    if (isFinishing) return
    setResult(RESULT_SCAN_FAILED)
    finish()
  }

  private fun label(key: String, fallback: String) = intent.getStringExtra(key) ?: fallback
}
