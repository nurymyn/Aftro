package kz.aftro.roomscan

import android.app.Activity
import android.content.Intent
import com.google.ar.core.ArCoreApk
import expo.modules.kotlin.Promise
import expo.modules.kotlin.functions.Queues
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

private const val SCAN_REQUEST = 24713

class AftroRoomScanModule : Module() {
  private var pending: Promise? = null

  override fun definition() = ModuleDefinition {
    Name("AftroRoomScan")

    AsyncFunction("isSupported") { promise: Promise ->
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

    OnActivityResult { _, result ->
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
