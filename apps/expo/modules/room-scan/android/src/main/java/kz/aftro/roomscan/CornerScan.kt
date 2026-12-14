package kz.aftro.roomscan

import android.os.SystemClock
import android.util.Log
import com.google.ar.core.Anchor
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.ResourceExhaustedException
import org.json.JSONArray
import org.json.JSONObject

internal data class CornerStatus(val hint: String, val count: Int)

/** Owned by the GL thread. A single floor anchor keeps all taps in the same coordinate frame. */
internal class CornerScan(private val debug: Boolean, private val onChange: (CornerStatus) -> Unit) {
  private val points = mutableListOf<PlanPoint>()
  private var anchor: Anchor? = null
  private var floor: Plane? = null
  private var lastSearch = 0L
  private var lastStatus: CornerStatus? = null
  private var error: String? = null
  private var ready = false
  private var lostSince = 0L

  private var started = 0L
  private var nextReport = 0L
  private var foundFloor = false

  fun resumeMetrics() {
    if (!debug) return
    started = SystemClock.elapsedRealtime()
    nextReport = started
    foundFloor = false
    Log.d("AftroScan", "resume")
  }

  fun skipped(tap: Pair<Float, Float>?, reason: String) {
    if (debug && tap != null) Log.d("AftroScan",
      "tap x=${tap.first} y=${tap.second} hitTest=skipped type=none added=false reason=$reason points=${points.size}")
  }

  private fun unavailable(time: Long, tapped: Boolean) {
    // Block taps immediately, but avoid flashing the banner on one-frame pauses.
    if (lostSince == 0L) lostSince = time
    if (tapped || time - lostSince >= 400_000_000L) {
      publish(if (points.isEmpty()) "findFloor" else "lost")
    }
  }

  private fun publish(hint: String) {
    if (lastStatus?.hint == hint && lastStatus?.count == points.size) return
    lastStatus = CornerStatus(hint, points.size).also(onChange)
  }

  private fun reject(hint: String) {
    error = hint
    publish(hint)
  }

  fun pause() {
    ready = false
    lastSearch = 0L
    lostSince = 0L
  }

  fun update(session: Session, frame: Frame, tap: Pair<Float, Float>?) {
    val camera = frame.camera
    ready = false
    if (debug && SystemClock.elapsedRealtime() >= nextReport) {
      nextReport = SystemClock.elapsedRealtime() + 1000
      val y = camera.pose.ty()
      val planes = session.getAllTrackables(Plane::class.java)
      val up = planes.filter { it.type == Plane.Type.HORIZONTAL_UPWARD_FACING && it.subsumedBy == null }
      val info = up.sortedByDescending { it.extentX * it.extentZ }.take(6).joinToString { p ->
        "${p.trackingState} area=${p.extentX * p.extentZ} belowM=${y - p.centerPose.ty()}"
      }
      Log.d("AftroScan", "camera=${camera.trackingState} failure=${camera.trackingFailureReason} " +
        "raw=${planes.size} upward=${up.size} hint=${lastStatus?.hint} points=${points.size} [$info]")
    }
    if (camera.trackingState != TrackingState.TRACKING) {
      skipped(tap, "camera")
      return unavailable(frame.timestamp, tap != null)
    }
    if (anchor == null && (lastSearch == 0L || frame.timestamp - lastSearch >= 350_000_000L)) {
      lastSearch = frame.timestamp
      val cameraY = camera.pose.ty()
      floor = session.getAllTrackables(Plane::class.java).filter {
        it.type == Plane.Type.HORIZONTAL_UPWARD_FACING && it.subsumedBy == null &&
          it.trackingState == TrackingState.TRACKING && it.extentX * it.extentZ >= 0.3f &&
          it.centerPose.ty() < cameraY - 0.8f
      }.minByOrNull { it.centerPose.ty() }
    }
    var target = floor
    while (target != null) {
      target = target.subsumedBy ?: break
    }
    floor = target
    if (anchor?.trackingState == TrackingState.STOPPED || (anchor != null && target?.trackingState == TrackingState.STOPPED)) {
      skipped(tap, "stopped")
      publish("stopped")
      return
    }
    if (target == null || target.trackingState != TrackingState.TRACKING ||
      (anchor != null && anchor?.trackingState != TrackingState.TRACKING)) {
      skipped(tap, if (target == null) "noFloor" else "floorOrAnchorPaused")
      return unavailable(frame.timestamp, tap != null)
    }
    if (debug && !foundFloor) {
      foundFloor = true
      Log.d("AftroScan", "firstFloorMs=${SystemClock.elapsedRealtime() - started}")
    }
    if (points.size >= 32) skipped(tap, "limit")
    ready = true
    lostSince = 0L
    if (points.size < 32 && tap != null) {
      val before = points.size
      var result = "error"
      var types = "none"
      var reason = "hitTest"
      try {
        val hits = frame.hitTest(tap.first, tap.second)
        if (debug) types = hits.mapNotNull { (it.trackable as? Plane)?.type }.distinct().joinToString().ifEmpty { "none" }
        result = "miss"
        val hit = hits.firstOrNull {
          val plane = it.trackable as? Plane
          plane != null && plane == target && plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
            plane.isPoseInPolygon(it.hitPose)
        } ?: return reject("miss")
        result = "floor"
        reason = "invalidEdge"
        val base = anchor
        if (base == null) {
          anchor = hit.createAnchor()
          points.add(PlanPoint(0.0, 0.0))
        } else {
          val local = base.pose.inverse().compose(hit.hitPose)
          val next = PlanPoint(local.tx().toDouble(), local.tz().toDouble())
          if (floorPlan(points + next, false) == null) return reject("invalidEdge")
          points.add(next)
        }
        error = null
        reason = "accepted"
      } catch (_: NotTrackingException) {
        reason = "notTracking"
        return reject("miss")
      } catch (_: ResourceExhaustedException) {
        reason = "resourceExhausted"
        return reject("miss")
      } finally {
        if (debug) Log.d("AftroScan", "tap x=${tap.first} y=${tap.second} hitTest=$result type=$types " +
          "added=${points.size > before} reason=$reason points=${points.size}")
      }
    }
    publish(error ?: if (points.size == 32) "limit" else "corner")
  }

  fun undo() {
    if (points.isEmpty()) return
    points.removeAt(points.lastIndex)
    if (debug) Log.d("AftroScan", "undo points=${points.size}")
    error = null
    if (points.isEmpty()) {
      anchor?.detach()
      anchor = null
      floor = null
      pause()
    }
    publish(if (ready) "corner" else if (points.isEmpty()) "findFloor" else "lost")
  }

  fun finish(): JSONObject? {
    if (points.size < 3) return null
    val plan = floorPlan(points, true)
    if (plan == null) {
      if (debug) Log.d("AftroScan", "close rejected points=${points.size}")
      reject("invalidPlan")
      return null
    }
    if (debug) {
      val area = kotlin.math.abs(plan.outline.indices.sumOf { i ->
        plan.outline[i].cross(plan.outline[(i + 1) % plan.outline.size])
      }) / 2
      Log.d("AftroScan", "close points=${points.size} widthM=${plan.width} lengthM=${plan.length} areaM2=$area")
    }
    val outline = JSONArray()
    for (p in plan.outline) outline.put(JSONObject().put("x", p.x).put("z", p.z))
    return JSONObject().put("engine", "arcore").put("outline", outline)
      .put("width", plan.width).put("length", plan.length)
  }
}
