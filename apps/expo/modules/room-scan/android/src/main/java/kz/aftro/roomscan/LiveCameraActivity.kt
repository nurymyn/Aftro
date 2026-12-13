package kz.aftro.roomscan

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** A finish the user can switch to while walking around the room. */
internal class LiveFinish(val id: String, val name: String, val palette: LivePalette?)

/**
 * Full-screen live preview: the user walks around with the phone and sees
 * walls, floor and ceiling repainted in the chosen finish in real time.
 */
class LiveCameraActivity : Activity() {
  private lateinit var camera: GLSurfaceView
  private lateinit var renderer: LiveCameraRenderer
  private lateinit var status: TextView
  private lateinit var photoButton: Button
  private val chips = mutableListOf<Pair<LiveFinish, Button>>()
  private val photos = mutableListOf<String>()
  private val saver: ExecutorService = Executors.newSingleThreadExecutor()
  private var finishes: List<LiveFinish> = emptyList()
  private var labels = JSONObject()
  private var selected = ""
  private var session: Session? = null
  private var running = false
  private var installRequested = false
  private var backCallback: Any? = null
  private var completed = false

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    readConfig(intent.getStringExtra("config"))
    selected = state?.getString("finish") ?: selected
    state?.getStringArrayList("photos")?.let { photos.addAll(it) }
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    val density = resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()

    camera = GLSurfaceView(this).apply {
      setEGLContextClientVersion(2)
      setEGLConfigChooser(8, 8, 8, 8, 16, 0)
      preserveEGLContextOnPause = true
    }
    renderer = LiveCameraRenderer(
      debug = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
      rotation = { camera.display?.rotation ?: 0 },
      onStatus = { live -> runOnUiThread { if (!isFinishing) showStatus(live) } },
      onPhoto = { bitmap -> savePhoto(bitmap) },
      onError = { runOnUiThread { fail() } },
    )
    camera.setRenderer(renderer)

    status = TextView(this).apply {
      text = label("hint", "Move the phone slowly so the camera can see the walls and floor.")
      setTextColor(Color.WHITE)
      textSize = 15f
      gravity = Gravity.CENTER
      setPadding(dp(14), dp(10), dp(14), dp(10))
      background = GradientDrawable().apply { setColor(0x99000000.toInt()); cornerRadius = dp(14).toFloat() }
    }

    val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), 0) }
    for (finish in finishes) {
      val chip = Button(this).apply {
        text = finish.name
        isAllCaps = false
        setOnClickListener { select(finish.id) }
      }
      chips.add(finish to chip)
      chipRow.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
    }
    val chipScroll = HorizontalScrollView(this).apply {
      isHorizontalScrollBarEnabled = false
      addView(chipRow)
    }

    val compare = Button(this).apply {
      text = label("compare", "Hold: before")
      isAllCaps = false
      setOnTouchListener { view, event ->
        when (event.actionMasked) {
          MotionEvent.ACTION_DOWN -> { renderer.comparing = true; isPressed = true }
          MotionEvent.ACTION_UP -> { renderer.comparing = false; isPressed = false; view.performClick() }
          MotionEvent.ACTION_CANCEL -> { renderer.comparing = false; isPressed = false }
        }
        true
      }
    }
    photoButton = Button(this).apply {
      isAllCaps = false
      setOnClickListener {
        isEnabled = false
        renderer.requestPhoto()
      }
    }
    updatePhotoLabel()
    val done = Button(this).apply {
      text = label("done", "Done")
      isAllCaps = false
      setOnClickListener { complete() }
    }
    val actions = LinearLayout(this).apply {
      orientation = LinearLayout.HORIZONTAL
      setPadding(dp(8), dp(4), dp(8), 0)
      addView(compare, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
      addView(photoButton, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
      addView(done, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }
    val bottom = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(0, dp(10), 0, dp(10))
      setBackgroundColor(0x88000000.toInt())
      addView(chipScroll, MATCH_PARENT, WRAP_CONTENT)
      addView(actions, MATCH_PARENT, WRAP_CONTENT)
    }
    val overlay = FrameLayout(this).apply {
      addView(status, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply {
        setMargins(dp(12), dp(12), dp(12), 0)
      })
      addView(bottom, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
    }
    val root = FrameLayout(this).apply {
      setBackgroundColor(Color.BLACK)
      addView(camera, MATCH_PARENT, MATCH_PARENT)
      addView(overlay, MATCH_PARENT, MATCH_PARENT)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      overlay.setOnApplyWindowInsetsListener { view, insets ->
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
      }
    }
    setContentView(root)
    select(selected)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val callback = OnBackInvokedCallback { complete() }
      onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
      backCallback = callback
    }
  }

  override fun onSaveInstanceState(state: Bundle) {
    super.onSaveInstanceState(state)
    state.putString("finish", selected)
    state.putStringArrayList("photos", ArrayList(photos))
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
            planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            lightEstimationMode = Config.LightEstimationMode.AMBIENT_INTENSITY
            focusMode = Config.FocusMode.AUTO
          })
        }
      }
      val active = checkNotNull(session)
      renderer.resume(active)
      showStatus(LiveStatus(LiveHint.MOVE))
      running = true
      camera.onResume()
    } catch (_: Exception) {
      fail()
    }
  }

  override fun onPause() {
    if (running) {
      camera.onPause()
      renderer.detach()
      session?.pause()
      running = false
    }
    super.onPause()
  }

  override fun onDestroy() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      (backCallback as? OnBackInvokedCallback)?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
    }
    renderer.release()
    saver.shutdown()
    session?.close()
    super.onDestroy()
  }

  @Deprecated("Android 13+ uses OnBackInvokedCallback; older versions still call this.")
  @Suppress("DEPRECATION")
  override fun onBackPressed() {
    complete()
  }

  private fun readConfig(raw: String?) {
    val config = try { JSONObject(raw ?: "{}") } catch (_: Exception) { JSONObject() }
    labels = config.optJSONObject("labels") ?: JSONObject()
    val list = config.optJSONArray("finishes") ?: JSONArray()
    finishes = (0 until list.length()).mapNotNull { index ->
      val item = list.optJSONObject(index) ?: return@mapNotNull null
      val id = item.optString("id").ifEmpty { return@mapNotNull null }
      val wall = color(item, "wall")
      val floor = color(item, "floor")
      val palette = if (wall != null && floor != null) LivePalette(wall, floor, color(item, "ceiling")) else null
      LiveFinish(id, item.optString("name").ifEmpty { id }, palette)
    }
    selected = config.optString("finish").takeIf { wanted -> finishes.any { it.id == wanted } }
      ?: finishes.firstOrNull { it.palette != null }?.id ?: finishes.firstOrNull()?.id ?: ""
  }

  private fun color(item: JSONObject, key: String): FloatArray? {
    if (item.isNull(key)) return null
    val hex = item.optString(key)
    return try {
      val value = Color.parseColor(hex)
      floatArrayOf(Color.red(value) / 255f, Color.green(value) / 255f, Color.blue(value) / 255f)
    } catch (_: IllegalArgumentException) {
      null
    }
  }

  private fun select(id: String) {
    val finish = finishes.firstOrNull { it.id == id } ?: finishes.firstOrNull()
    selected = finish?.id ?: ""
    renderer.palette = finish?.palette
    for ((item, chip) in chips) {
      val active = item.id == selected
      chip.text = if (active) "✓ ${item.name}" else item.name
      chip.backgroundTintList = ColorStateList.valueOf(if (active) Color.WHITE else 0xFF3A3A3C.toInt())
      chip.setTextColor(if (active) Color.BLACK else Color.WHITE)
    }
  }

  private fun showStatus(live: LiveStatus) {
    status.text = when (live.hint) {
      LiveHint.MOVE -> label("hint", "Move the phone slowly so the camera can see the walls and floor.")
      LiveHint.SEARCH -> label("searching", "Point the camera at a wall or the floor.")
      LiveHint.SCAN -> label("hint", "Scan the floor, then pan around the walls to extend the finish to the edges.")
      LiveHint.COMPLETE -> label("walls", "Walls") + " · " + live.walls + "    " + label("floor", "Floor") + " · " +
        (if (live.floor) "✓" else "—")
    }
  }

  private fun savePhoto(bitmap: Bitmap?) {
    if (bitmap == null) {
      runOnUiThread { photoButton.isEnabled = true }
      return
    }
    try {
      saver.execute {
        val uri = try {
          val folder = File(cacheDir, "aftro-live").apply { mkdirs() }
          val file = File(folder, "live-${System.currentTimeMillis()}.jpg")
          FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
          Uri.fromFile(file).toString()
        } catch (_: Exception) {
          null
        } finally {
          bitmap.recycle()
        }
        runOnUiThread {
          photoButton.isEnabled = true
          if (uri != null && !isFinishing) {
            photos.add(uri)
            updatePhotoLabel()
            Toast.makeText(this, label("saved", "Photo saved"), Toast.LENGTH_SHORT).show()
          }
        }
      }
    } catch (_: Exception) {
      bitmap.recycle()
      runOnUiThread { photoButton.isEnabled = true }
    }
  }

  private fun updatePhotoLabel() {
    val base = label("photo", "Photo")
    photoButton.text = if (photos.isEmpty()) base else "$base · ${photos.size}"
  }

  private fun complete() {
    if (completed || isFinishing) return
    completed = true
    val result = JSONObject().put("finish", selected).put("photos", JSONArray(photos))
    setResult(RESULT_OK, Intent().putExtra("live", result.toString()))
    finish()
  }

  private fun fail() {
    if (completed || isFinishing) return
    completed = true
    if (photos.isEmpty()) {
      setResult(RESULT_SCAN_FAILED)
    } else {
      val result = JSONObject().put("finish", selected).put("photos", JSONArray(photos))
      setResult(RESULT_OK, Intent().putExtra("live", result.toString()))
    }
    finish()
  }

  private fun label(key: String, fallback: String) = labels.optString(key).ifEmpty { fallback }
}
