package kz.aftro.roomscan

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.view.GestureDetector
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.SeekBar
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

@Suppress("DEPRECATION")
class WallPaintActivity : Activity() {
  private val main = Handler(Looper.getMainLooper())
  private val cameras by lazy { getSystemService(CameraManager::class.java) }
  private lateinit var layout: FrameLayout
  private var preview: GLSurfaceView? = null
  private var active: WallPaintRenderer? = null
  private var device: CameraDevice? = null
  private var session: CameraCaptureSession? = null
  private var metrics: CameraMetrics? = null
  private var surface: Surface? = null
  private var texture: SurfaceTexture? = null
  private var resumed = false
  private val colors = listOf("#8ACAFA", "#739D86", "#E29A77", "#E8C062", "#A899DC", "#C87089")
    .map { Color.parseColor(it) }
  private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

  private data class Finish(var color: Int, var strength: Int, var detail: Int, var dense: Boolean,
    var material: Laminate = Laminate.NONE, var scale: Int = 100, var heightCm: Int = 140)
  private var wallFinish = Finish(colors[0], 95, 15, true)
  private var floorFinish = Finish(colors[2], 95, 80, false)
  private var taps = PaintTapState()
  private val mode get() = taps.mode
  private val finishForMode get() = taps.settings(wallFinish, floorFinish)
  private var debug = false
  private var lastTap: Pair<Float, Float>? = null
  private lateinit var overlay: View
  private lateinit var wallCount: Button
  private lateinit var floorCount: Button
  private lateinit var recordButton: Button
  private var measurementStart = 0L
  private var nextPrompt = 10

  private fun applyFinishes(renderer: WallPaintRenderer) {
    fun update(settings: Finish, floor: Boolean) {
      val target = if (floor) renderer.floor else renderer.wall
      target.color = settings.color
      target.strength = settings.strength / 100f
      target.detail = settings.detail / 100f
      target.dense = settings.dense
    }
    update(wallFinish, false)
    update(floorFinish, true)
    renderer.material.apply {
      height = floorFinish.heightCm / 100f
      scale = floorFinish.scale / 100f
      floorSelected = mode == PaintMode.FLOOR
      style = floorFinish.material
    }
    renderer.debug = debug
    preview?.requestRender()
  }

  private fun logAction(action: String) {
    val renderer = active
    val wall = renderer?.wallSeeds ?: 0
    val floor = renderer?.floorSeeds ?: 0
    val layer = if (mode == PaintMode.ERASE) "auto" else mode.name
    Log.d("AftroPaint", "action=$action mode=$mode layer=$layer wallSeeds=$wall floorSeeds=$floor")
  }

  private val refreshStatus = object : Runnable {
    override fun run() {
      val renderer = active ?: return
      val wall = renderer.wallSeeds
      val floor = renderer.floorSeeds
      wallCount.text = "Стена · $wall"
      floorCount.text = "Пол · $floor"
      if (measurementStart != 0L) {
        val elapsed = ((SystemClock.elapsedRealtime() - measurementStart) / 1000).toInt()
        if (elapsed >= 120) {
          measurementStart = 0L
          recordButton.text = "Запись замера"
          recordButton.isEnabled = true
          Toast.makeText(this@WallPaintActivity, "120 секунд прошло", Toast.LENGTH_SHORT).show()
        } else {
          val time = "Замер · ${120-elapsed} с"
          if (recordButton.text != time) recordButton.text = time
          if (elapsed >= nextPrompt) {
            nextPrompt += 10
            val prompt = when {
              wall < 5 && wall <= floor -> "Добавьте точку на стене"
              floor < 5 -> "Добавьте точку на полу"
              else -> null
            }
            if (prompt != null) Toast.makeText(this@WallPaintActivity, prompt, Toast.LENGTH_SHORT).show()
          }
        }
      }
      main.postDelayed(this, 350)
    }
  }

  // Camera results and rotation updates share a background looper for this session.
  private class CameraMetrics(
    private val renderer: WallPaintRenderer,
    private val sensors: SensorManager?
  ) : CameraCaptureSession.CaptureCallback(), SensorEventListener {
    private val thread = HandlerThread("WallPaintMetrics").apply { start() }
    val handler = Handler(thread.looper)
    private val matrix = FloatArray(9)
    private var since = -1L
    private var intervals = 0

    init {
      renderer.cameraFps = 0f
      renderer.tiltDown = 0f
      if (sensors != null) {
        for (type in intArrayOf(Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR)) {
          val sensor = sensors.getDefaultSensor(type) ?: continue
          if (sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME, handler)) break
        }
      }
    }

    override fun onCaptureCompleted(
      session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult
    ) {
      val timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return
      if (since < 0L) { since = timestamp; return }
      intervals++
      val elapsed = timestamp - since
      if (elapsed >= 1_000_000_000L) {
        renderer.cameraFps = (intervals * 1e9 / elapsed).toFloat()
        since = timestamp
        intervals = 0
      }
    }

    override fun onSensorChanged(event: SensorEvent) {
      SensorManager.getRotationMatrixFromVector(matrix, event.values)
      // Back camera looks along -Z. Its downward component is independent of display rotation.
      renderer.material.orientation(matrix)
      renderer.tiltDown = matrix[8].coerceIn(0f, 1f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun close() {
      sensors?.unregisterListener(this)
      thread.quitSafely()
    }
  }

  private inner class Grid : View(this@WallPaintActivity) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      strokeWidth = dp(1).toFloat()
      textSize = dp(16).toFloat()
      textAlign = Paint.Align.CENTER
      setShadowLayer(4f, 0f, 0f, Color.BLACK)
    }
    override fun onDraw(canvas: Canvas) {
      if (!debug) return
      val w = width.toFloat()
      val h = height.toFloat()
      pen.color = Color.WHITE
      for (i in 1..3) {
        canvas.drawLine(w*i/4, 0f, w*i/4, h, pen)
        canvas.drawLine(0f, h*i/4, w, h*i/4, pen)
      }
      canvas.drawText("↑ ВВЕРХ", w/2, dp(48).toFloat(), pen)
      // Analysis covers the entire cropped viewport, including under controls.
      pen.color = Color.CYAN
      pen.style = Paint.Style.STROKE
      canvas.drawRect(2f, 2f, w-2, h-2, pen)
      pen.style = Paint.Style.FILL
      lastTap?.let { (u, v) ->
        val x = u*w
        val y = v*h
        val r = dp(14)
        pen.color = Color.YELLOW
        canvas.drawLine(x-r, y, x+r, y, pen)
        canvas.drawLine(x, y-r, x, y+r, pen)
      }
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    fun save(key: String, value: Finish) {
      outState.putIntArray(key, intArrayOf(value.color, value.strength, value.detail, if (value.dense) 1 else 0,
        value.material.ordinal, value.scale, value.heightCm))
    }
    save("wall", wallFinish)
    save("floor", floorFinish)
    outState.putString("tap", taps.label)
    outState.putBoolean("debug", debug)
    super.onSaveInstanceState(outState)
  }

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    fun restore(key: String) = state?.getIntArray(key)?.let { Finish(it[0], it[1], it[2], it[3] != 0,
      Laminate.values()[it.getOrElse(4) { 0 }], it.getOrElse(5) { 100 }, it.getOrElse(6) { 140 }) }
    wallFinish = restore("wall") ?: wallFinish
    floorFinish = restore("floor") ?: floorFinish
    taps = PaintTapState(state?.getString("tap"))
    debug = state?.getBoolean("debug") ?: false
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
      View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    layout = FrameLayout(this)
    setContentView(layout)
    overlay = Grid()
    layout.addView(overlay, -1, -1)
    buildControls()
    if (!permitted()) requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
  }

  private fun button(label: String) = Button(this).apply {
    text = label
    textSize = 14f
    isAllCaps = false
    minWidth = 0
    setPadding(dp(4), 0, dp(4), 0)
  }

  private lateinit var checkMaterial: () -> Unit

  private fun buildControls() {
    val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val panel = LinearLayout(this).apply {
      isClickable = true
      orientation = LinearLayout.VERTICAL
      setBackgroundColor(0xDA11151C.toInt())
      setPadding(dp(10), dp(6), if (landscape) dp(24) else dp(10), dp(18))
    }
    val params = if (landscape) FrameLayout.LayoutParams(dp(332), -2, Gravity.END or Gravity.CENTER_VERTICAL)
      else FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)
    val scroller = android.widget.ScrollView(this)
    scroller.addView(panel, -1, -2)
    layout.addView(scroller, params)
    val actions = LinearLayout(this)
    val modeButton = button("").apply { contentDescription = "Сменить режим касания" }
    actions.addView(modeButton, LinearLayout.LayoutParams(0, -1, 1.15f))
    actions.addView(button("Отмена").apply {
      setOnClickListener {
        active?.let { r -> preview?.queueEvent { r.undo() } }
        lastTap = null
        this@WallPaintActivity.overlay.invalidate()
        logAction("undo")
      }
    }, LinearLayout.LayoutParams(0, -1, 1f))
    actions.addView(button("Сбросить").apply {
      setOnClickListener {
        AlertDialog.Builder(this@WallPaintActivity)
          .setTitle("Что очистить?")
          .setItems(arrayOf("Стену", "Пол", "Оба слоя")) { _, which ->
            val layer = when (which) { 0 -> PaintMode.WALL; 1 -> PaintMode.FLOOR; else -> null }
            active?.let { r -> preview?.queueEvent { r.reset(layer) } }
            lastTap = null
            this@WallPaintActivity.overlay.invalidate()
            logAction("reset target=${layer?.name ?: "all"}")
          }.setNegativeButton("Назад", null).show()
      }
    }, LinearLayout.LayoutParams(0, -1, 1f))
    panel.addView(actions, -1, dp(48))
    val info = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    wallCount = button("Стена · 0")
    floorCount = button("Пол · 0")
    info.addView(wallCount, LinearLayout.LayoutParams(0, -1, 1f))
    info.addView(floorCount, LinearLayout.LayoutParams(0, -1, 1f))
    val finishButton = button("")
    info.addView(finishButton, dp(124), -1)
    panel.addView(info, -1, dp(46))

    lateinit var redraw: () -> Unit
    fun rememberFinish(layer: PaintMode, before: Finish) {
      val renderer = active ?: return
      preview?.queueEvent {
        renderer.rememberFinish {
          if (layer == PaintMode.FLOOR) floorFinish = before else wallFinish = before
          redraw()
          logAction("restoreFinish target=$layer")
        }
      }
    }

    fun slider(label: String, limit: Int = 100, format: (Int) -> String = { "$it%" },
      update: (Finish, Int) -> Unit): SeekBar {
      val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
      val caption = TextView(this).apply { setTextColor(Color.WHITE); textSize = 13f }
      row.addView(caption, dp(if (limit == 100) 113 else 150), -2)
      val control = SeekBar(this).apply {
        max = limit
        contentDescription = label
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
          override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
            caption.text = "$label ${format(value)}"
            if (!fromUser || mode == PaintMode.ERASE) return
            update(finishForMode, value)
            active?.let(::applyFinishes)
          }
          override fun onStartTrackingTouch(bar: SeekBar) = rememberFinish(mode, finishForMode.copy())
          override fun onStopTrackingTouch(bar: SeekBar) {
            logAction("slider name=$label value=${bar.progress}")
          }
        })
      }
      row.addView(control, LinearLayout.LayoutParams(0, -1, 1f))
      panel.addView(row, -1, dp(40))
      return control
    }
    val options = LinearLayout(this)
    val choices = listOf("Цвет", "Тонировка", "Ламинат\nсветлый", "Ламинат\nтёмный")
    val buttons = choices.map { label ->
      button(label).apply {
        textSize = 12f
        setPadding(0, 0, 0, 0)
        options.addView(this, LinearLayout.LayoutParams(0, -1, 1f))
      }
    }
    panel.addView(options, -1, dp(52))
    val strength = slider("Плотность") { s, value -> s.strength = value }
    val detail = slider("Текстура") { s, value -> s.detail = value }
    val scaleBar = slider("Масштаб", 150, { "${it + 50}%" }) { s, value -> s.scale = value + 50 }
    val heightBar = slider("Высота камеры", 120, { "${(it + 80) / 100f} м" }) { s, value -> s.heightCm = value + 80 }
    val palette = LinearLayout(this)
    panel.addView(palette, -1, dp(48))
    val names = listOf("Светло-голубой", "Зелёный", "Персиковый", "Жёлтый", "Сиреневый", "Розовый")
    fun refresh() {
      val erase = mode == PaintMode.ERASE
      val settings = finishForMode
      modeButton.text = when (mode) {
        PaintMode.WALL -> "Стена"
        PaintMode.FLOOR -> "Пол"
        PaintMode.ERASE -> "Ластик"
      }
      modeButton.contentDescription = "Режим: ${modeButton.text}. Нажмите для переключения"
      wallCount.setTextColor(if (mode == PaintMode.WALL) wallFinish.color else Color.WHITE)
      floorCount.setTextColor(if (mode == PaintMode.FLOOR) floorFinish.color else Color.WHITE)
      modeButton.setTextColor(Color.BLACK)
      modeButton.backgroundTintList = android.content.res.ColorStateList.valueOf(
        if (erase) Color.WHITE else settings.color)
      finishButton.text = when {
        erase -> "По касанию"
        settings.dense -> "Плотная"
        else -> "Тонировка"
      }
      finishButton.isEnabled = !erase
      val floor = mode == PaintMode.FLOOR
      val wood = floor && settings.material != Laminate.NONE
      options.visibility = if (floor) View.VISIBLE else View.GONE
      finishButton.visibility = if (floor) View.GONE else View.VISIBLE
      palette.visibility = if (wood) View.GONE else View.VISIBLE
      val selected = when (settings.material) {
        Laminate.LIGHT -> 2
        Laminate.DARK -> 3
        Laminate.NONE -> if (settings.dense) 0 else 1
      }
      buttons.forEachIndexed { i, item ->
        item.isSelected = i == selected
        item.setTextColor(Color.BLACK)
        item.backgroundTintList = android.content.res.ColorStateList.valueOf(
          if (item.isSelected) 0xffffa46d.toInt() else 0xffeeeeee.toInt())
      }
      for (bar in listOf(scaleBar, heightBar)) {
        (bar.parent as View).visibility = if (wood) View.VISIBLE else View.GONE
      }
      scaleBar.progress = settings.scale - 50
      heightBar.progress = settings.heightCm - 80
      strength.progress = settings.strength
      detail.progress = settings.detail
      strength.isEnabled = !erase
      detail.isEnabled = !erase
      palette.alpha = if (erase) .35f else 1f
      colors.forEachIndexed { i, swatch ->
        val cell = palette.getChildAt(i) as FrameLayout
        cell.isEnabled = !erase
        cell.isSelected = !erase && swatch == settings.color
        cell.getChildAt(0).background = GradientDrawable().apply {
          shape = GradientDrawable.OVAL
          setColor(swatch)
          setStroke(dp(if (cell.isSelected) 4 else 1), Color.WHITE)
        }
      }
      active?.let(::applyFinishes)
    }
    colors.forEachIndexed { i, color ->
      val cell = FrameLayout(this)
      cell.addView(View(this).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
        FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
      cell.contentDescription = names[i]
      cell.setOnClickListener {
        if (mode != PaintMode.ERASE) {
          if (finishForMode.color != color) rememberFinish(mode, finishForMode.copy())
          finishForMode.color = color
          refresh()
          logAction("palette index=$i")
        }
      }
      palette.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
    }
    fun chooseFloor(index: Int) {
      val unavailable = index >= 2 && active?.material?.ready != true
      val choice = if (unavailable) 1 else index
      if (unavailable) {
        Toast.makeText(this, "Нет данных ориентации камеры. Включена тонировка.", Toast.LENGTH_LONG).show()
      } else {
        rememberFinish(PaintMode.FLOOR, floorFinish.copy())
      }
      floorFinish.dense = choice == 0
      floorFinish.material = when (choice) {
        2 -> Laminate.LIGHT
        3 -> Laminate.DARK
        else -> Laminate.NONE
      }
      refresh()
      logAction("floorFinish choice=$choice")
    }
    buttons.forEachIndexed { index, item -> item.setOnClickListener { chooseFloor(index) } }
    checkMaterial = {
      if (floorFinish.material != Laminate.NONE && active?.material?.ready == false) chooseFloor(2)
    }
    redraw = ::refresh
    fun selectLayer(target: PaintMode = mode.next()) {
      if (target == mode) return
      Log.d("AftroPaint", taps.select(target))
      refresh()
    }
    wallCount.setOnClickListener { selectLayer(PaintMode.WALL) }
    floorCount.setOnClickListener { selectLayer(PaintMode.FLOOR) }
    modeButton.setOnClickListener { selectLayer() }
    // Consume the sequence once and commit on release, before another preview tap.
    // Keyboard and accessibility clicks use the same performClick path.
    modeButton.setOnTouchListener { v, event ->
      when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
          v.parent.requestDisallowInterceptTouchEvent(true)
          v.isPressed = true
          Log.d("AftroPaint", "action=modeDown mode=${taps.label}")
        }
        MotionEvent.ACTION_UP -> {
          val click = v.isPressed && event.x >= 0 && event.y >= 0 &&
            event.x < v.width && event.y < v.height
          v.isPressed = false
          v.parent.requestDisallowInterceptTouchEvent(false)
          if (click) v.performClick()
        }
        MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
          v.isPressed = false
          v.parent.requestDisallowInterceptTouchEvent(false)
          Log.d("AftroPaint", "action=modeCancel mode=${taps.label}")
        }
      }
      true
    }
    finishButton.setOnClickListener {
      rememberFinish(mode, finishForMode.copy())
      finishForMode.dense = !finishForMode.dense
      refresh()
      logAction("finish dense=${finishForMode.dense}")
    }
    refresh()

    recordButton = button("Запись замера").apply {
      visibility = if (debug) View.VISIBLE else View.GONE
      setOnClickListener {
        val renderer = active ?: return@setOnClickListener
        if (measurementStart != 0L) return@setOnClickListener
        renderer.startMeasurement()
        logAction("measure")
        measurementStart = SystemClock.elapsedRealtime()
        nextPrompt = 10
        isEnabled = false
      }
    }
    val recordParams = FrameLayout.LayoutParams(dp(132), dp(48), Gravity.TOP or Gravity.END)
    recordParams.setMargins(0, dp(12), if (landscape) dp(344) else dp(10), 0)
    layout.addView(recordButton, recordParams)
  }

  private fun permitted() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

  override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
    super.onRequestPermissionsResult(code, permissions, results)
    if (code != 1) return
    if (permitted()) startPreview() else fail("Разрешите доступ к камере")
  }

  override fun onResume() {
    super.onResume()
    resumed = true
    startPreview()
  }

  private fun startPreview() {
    if (!resumed || !permitted() || active != null || isFinishing) return
    try {
      val id = cameras.cameraIdList.first {
        cameras.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
          CameraCharacteristics.LENS_FACING_BACK
      }
      val info = cameras.getCameraCharacteristics(id)
      val sensor = info.get(CameraCharacteristics.SENSOR_ORIENTATION)!!
      val sizes = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        .getOutputSizes(SurfaceTexture::class.java)
      val size = sizes.minBy { abs(it.width - 1280) + abs(it.height - 720) }
      val view = GLSurfaceView(this)
      preview = view
      val physical = info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
      val focal = info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
      val projection = if (physical != null && focal != null && focal > 0f) {
        WallPaintProjection(size.width, size.height, physical.width, physical.height, focal)
      } else null
      val renderer = WallPaintRenderer(view, size.width, size.height, sensor, WallPaintMaterial(projection)) { input ->
        main.post {
          if (preview !== view) input.release() else {
            releaseCamera()
            texture = input
            open(id, input)
          }
        }
      }
      active = renderer
      view.setEGLContextClientVersion(3)
      view.setRenderer(renderer)
      view.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
      applyFinishes(renderer)
      main.post(refreshStatus)
      val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true
        override fun onLongPress(event: MotionEvent) {
          if (event.x <= dp(84) && event.y <= dp(84)) {
            debug = !debug
            renderer.debug = debug
            recordButton.visibility = if (debug) View.VISIBLE else View.GONE
            logAction("debug enabled=$debug")
            this@WallPaintActivity.overlay.invalidate()
            view.requestRender()
          }
        }
        override fun onSingleTapUp(event: MotionEvent): Boolean {
          val x = event.x / view.width
          val y = event.y / view.height
          lastTap = x to y
          this@WallPaintActivity.overlay.invalidate()
          taps.previewTap { selected ->
            view.queueEvent { renderer.seed(x, y, selected) }
          }
          return true
        }
      })
      view.setOnTouchListener { _, event -> detector.onTouchEvent(event) }
      layout.addView(view, 0, FrameLayout.LayoutParams(-1, -1))
    } catch (e: Exception) {
      fail("Не удалось запустить заднюю камеру", e)
    }
  }

  @SuppressLint("MissingPermission")
  private fun open(id: String, input: SurfaceTexture) {
    try {
      cameras.openCamera(id, object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
          if (texture !== input) { camera.close(); return }
          device = camera
          try {
            val output = Surface(input)
            surface = output
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
              // The renderer owns rotation and cropping.
              if (Build.VERSION.SDK_INT >= 31) {
                val modes = cameras.getCameraCharacteristics(id)
                  .get(CameraCharacteristics.SCALER_AVAILABLE_ROTATE_AND_CROP_MODES)
                if (modes?.contains(CaptureRequest.SCALER_ROTATE_AND_CROP_NONE) == true) {
                  set(CaptureRequest.SCALER_ROTATE_AND_CROP, CaptureRequest.SCALER_ROTATE_AND_CROP_NONE)
                }
              }
              addTarget(output)
            }.build()
            camera.createCaptureSession(listOf(output), object : CameraCaptureSession.StateCallback() {
              override fun onConfigured(value: CameraCaptureSession) {
                if (texture !== input) { value.close(); return }
                session = value
                try {
                  val monitor = CameraMetrics(checkNotNull(active), getSystemService(SensorManager::class.java))
                  metrics = monitor
                  main.postDelayed({ if (metrics === monitor) checkMaterial() }, 1500L)
                  value.setRepeatingRequest(request, monitor, monitor.handler)
                } catch (e: Exception) { fail("Ошибка превью", e) }
              }
              override fun onConfigureFailed(value: CameraCaptureSession) {
                if (texture === input) fail("Не удалось настроить камеру")
              }
            }, main)
          } catch (e: Exception) { fail("Ошибка настройки камеры", e) }
        }

        override fun onDisconnected(camera: CameraDevice) {
          camera.close()
          if (texture === input) fail("Камера отключена")
        }
        override fun onError(camera: CameraDevice, error: Int) {
          camera.close()
          if (texture === input) fail("Ошибка камеры ($error)")
        }
      }, main)
    } catch (e: Exception) { fail("Камера недоступна", e) }
  }

  private fun fail(message: String, cause: Exception? = null) {
    Log.e("AftroPaint", message, cause)
    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    finish()
  }

  private fun releaseCamera() {
    session?.close()
    session = null
    metrics?.close()
    metrics = null
    device?.close()
    device = null
    surface?.release()
    surface = null
    texture?.release()
    texture = null
  }

  override fun onPause() {
    resumed = false
    main.removeCallbacks(refreshStatus)
    if (measurementStart != 0L) {
      logAction("measureInterrupted")
      measurementStart = 0L
      recordButton.text = "Запись замера"
      recordButton.isEnabled = true
    }
    preview?.let {
      it.onPause()
      layout.removeView(it)
    }
    active?.close()
    active = null
    preview = null
    releaseCamera()
    super.onPause()
  }
}
