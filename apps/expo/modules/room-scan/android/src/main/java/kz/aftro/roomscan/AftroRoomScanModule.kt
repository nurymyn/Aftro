package kz.aftro.roomscan

import android.app.Activity
import android.content.Intent
import com.google.ar.core.ArCoreApk
import expo.modules.kotlin.Promise
import expo.modules.kotlin.functions.Queues
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

private const val SCAN_REQUEST = 24713
private const val LIVE_REQUEST = 24714

class AftroRoomScanModule : Module() {
  private var pending: Promise? = null
  private var pendingLive: Promise? = null

  override fun definition() = ModuleDefinition {
    Name("AftroRoomScan")

    AsyncFunction("startWallPaint") {
      val activity = checkNotNull(appContext.currentActivity) { "No foreground activity" }
      activity.startActivity(Intent(activity, WallPaintActivity::class.java))
      android.util.Log.d("AftroPaint", "action=open source=menu")
    }.runOnQueue(Queues.MAIN)

    Function("logRoomPut") { result: String ->
      val flags = appContext.reactContext?.applicationInfo?.flags ?: 0
      if ((flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
        android.util.Log.d("AftroScan", "PUT /room result=$result")
      }
    }

    AsyncFunction("isSupported") { promise: Promise ->
      val activity = appContext.currentActivity
      if (activity == null) promise.resolve(false)
      else ArCoreApk.getInstance().checkAvailabilityAsync(activity) { availability ->
        promise.resolve(availability.isSupported)
      }
    }.runOnQueue(Queues.MAIN)

    AsyncFunction("isLiveSupported") { promise: Promise ->
      val activity = appContext.currentActivity
      if (activity == null) promise.resolve(false)
      else ArCoreApk.getInstance().checkAvailabilityAsync(activity) { availability ->
        promise.resolve(availability.isSupported)
      }
    }.runOnQueue(Queues.MAIN)

    AsyncFunction("startScan") { labels: Map<String, String>, promise: Promise ->
      val activity = appContext.currentActivity
      if (activity == null || pending != null) {
        promise.reject("SCAN_UNAVAILABLE", "The scanner cannot be opened", null)
        return@AsyncFunction
      }
      pending = promise
      val intent = Intent(activity, RoomScanActivity::class.java)
      labels.forEach { (key, value) -> intent.putExtra(key, value) }
      try {
        activity.startActivityForResult(intent, SCAN_REQUEST)
      } catch (error: Exception) {
        pending = null
        promise.reject("SCAN_UNAVAILABLE", "The scanner could not be opened", error)
      }
    }.runOnQueue(Queues.MAIN)

    AsyncFunction("startLive") { config: String, promise: Promise ->
      val activity = appContext.currentActivity
      if (activity == null || pendingLive != null) {
        promise.reject("LIVE_UNAVAILABLE", "The live camera cannot be opened", null)
        return@AsyncFunction
      }
      pendingLive = promise
      val intent = Intent(activity, LiveCameraActivity::class.java).putExtra("config", config)
      try {
        activity.startActivityForResult(intent, LIVE_REQUEST)
      } catch (error: Exception) {
        pendingLive = null
        promise.reject("LIVE_UNAVAILABLE", "The live camera could not be opened", error)
      }
    }.runOnQueue(Queues.MAIN)

    OnActivityResult { _, result ->
      if (result.requestCode == LIVE_REQUEST) {
        val promise = pendingLive ?: return@OnActivityResult
        pendingLive = null
        when (result.resultCode) {
          Activity.RESULT_OK -> promise.resolve(result.data?.getStringExtra("live"))
          Activity.RESULT_CANCELED -> promise.resolve(null)
          else -> promise.reject("LIVE_FAILED", "ARCore could not run the live camera", null)
        }
        return@OnActivityResult
      }
      if (result.requestCode != SCAN_REQUEST) return@OnActivityResult
      val promise = pending ?: return@OnActivityResult
      pending = null
      when (result.resultCode) {
        Activity.RESULT_OK -> promise.resolve(result.data?.getStringExtra("scan"))
        Activity.RESULT_CANCELED -> promise.resolve(null)
        else -> promise.reject("SCAN_FAILED", "ARCore could not complete the scan", null)
      }
    }
  }
}
