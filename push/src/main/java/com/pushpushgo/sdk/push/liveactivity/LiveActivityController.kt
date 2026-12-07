package com.pushpushgo.sdk.push.liveactivity

import android.app.Application
import android.content.Intent
import android.os.Build
import com.pushpushgo.sdk.push.PushNotificationsCallbacks
import com.pushpushgo.sdk.push.exception.PushPushException
import com.pushpushgo.sdk.push.exception.isAccessRevoked
import com.pushpushgo.sdk.push.liveactivity.data.LiveActivityPayloadParser
import com.pushpushgo.sdk.push.network.ApiRepository
import com.pushpushgo.sdk.push.network.SharedPreferencesHelper
import com.pushpushgo.sdk.push.utils.logError
import com.pushpushgo.sdk.push.utils.logWarning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns the Live Activity subsystem (persistence + manager + push handler) and
 * the subscriber-side operations exposed through [LiveActivities].
 *
 * Everything here is a no-op on API < 36 (Live Activities require ProgressStyle
 * notifications), which is why [manager]/[handler] are nullable and lazy.
 */
internal class LiveActivityController(
  application: Application,
  private val scope: CoroutineScope,
  private val apiRepository: ApiRepository,
  private val sharedPref: SharedPreferencesHelper,
  private val callbacks: PushNotificationsCallbacks,
) {
  private val persistence: LiveActivityPersistence by lazy { LiveActivityPersistence(application) }

  private val manager: LiveActivityManager? by lazy {
    if (Build.VERSION.SDK_INT >= 36) LiveActivityManager(persistence) else null
  }

  private val catchUpsInProgress: MutableSet<String> = ConcurrentHashMap.newKeySet()

  val handler: LiveActivityHandler? by lazy {
    val manager = manager ?: return@lazy null
    LiveActivityHandler(
      context = application,
      scope = scope,
      manager = manager,
      apiRepository = apiRepository,
      clickVerificationKey = sharedPref.clickVerificationKey,
      onEvent = { eventType, laId, _, _, liveDataVersion ->
        // Report the lifecycle events that have a statistics type.
        val statisticsType =
          when (eventType) {
            "la.started" -> "started"
            "la.clicked" -> "clicked"
            "la.clicked_1" -> "clicked_1"
            "la.clicked_2" -> "clicked_2"
            "la.dismissed" -> "closed"
            else -> null // la.ended is not reported
          }
        if (statisticsType != null) {
          val laSubscriberId = sharedPref.getLiveActivitySubscriberId(laId)

          scope.launch {
            runCatching {
              apiRepository.sendLiveActivityEvent(
                liveNotificationId = laId,
                eventType = statisticsType,
                liveDataVersion = liveDataVersion,
                subscriberId = laSubscriberId,
              )
            }.onFailure {
              logError("Failed to send LA statistics event $statisticsType for $laId", it)
              if (it.isAccessRevoked()) removeAllActivities()
            }
          }
        }
      },
      catchUpUntracked = ::catchUpIfSubscribed,
    )
  }

  fun restoreFromPersistence() {
    if (Build.VERSION.SDK_INT >= 36) {
      manager?.restoreFromPersistence()
    }
  }

  fun isSupported(): Boolean = Build.VERSION.SDK_INT >= 36

  fun getActiveLiveActivities(): List<LiveActivity> = manager?.getActiveActivities()?.map { it.toLiveActivity() } ?: emptyList()

  private fun removeAllActivities() {
    logWarning("Live Activities are no longer available for this key, removing them")
    manager?.getActiveActivities()?.forEach { handler?.removeActivity(it.id) }
    sharedPref.removeLiveActivitySubscriptions()
  }

  suspend fun subscribe(liveActivityId: String) {
    val laSubscriberId =
      try {
        apiRepository.subscribeToLiveActivity(liveActivityId)
      } catch (e: PushPushException) {
        if (e.isAccessRevoked()) removeAllActivities()
        throw e
      }
    sharedPref.setLiveActivitySubscriberId(liveActivityId, laSubscriberId)
    manager?.clearDismissal(liveActivityId)
    // Catch up: render the current state for subscribers that joined after the
    // `start` push was already delivered (no-op if the LA isn't live yet).
    catchUp(liveActivityId)
  }

  suspend fun unsubscribe(liveActivityId: String) {
    val laSubscriberId = sharedPref.getLiveActivitySubscriberId(liveActivityId)
    if (laSubscriberId.isEmpty()) {
      logWarning("Not subscribed to live activity $liveActivityId")
      return
    }
    try {
      apiRepository.unsubscribeFromLiveActivity(liveActivityId, laSubscriberId)
    } catch (e: PushPushException) {
      if (!e.isAccessRevoked()) throw e
      removeAllActivities()
    }
    handler?.removeActivity(liveActivityId)
    sharedPref.removeLiveActivitySubscriberId(liveActivityId)
  }

  /**
   * Handles a Live Activity notification click: reports the click analytics event
   * and opens the carried deep link through the shared notification click handler.
   * Returns `false` when the intent is not a Live Activity click.
   */
  fun handleClick(
    application: Application,
    intent: Intent?,
    overrideFlags: Int,
  ): Boolean {
    val laId = intent?.getStringExtra(LiveActivityHandler.EXTRA_LIVE_ACTIVITY_ID) ?: return false
    val deepLink = intent.getStringExtra(LiveActivityHandler.EXTRA_DEEP_LINK)
    val actionIndex = intent.getIntExtra(LiveActivityHandler.EXTRA_ACTION_INDEX, -1)

    handler?.handleClick(laId, actionIndex)
    intent.removeExtra(LiveActivityHandler.EXTRA_LIVE_ACTIVITY_ID)
    intent.removeExtra(LiveActivityHandler.EXTRA_ACTION_INDEX)

    if (!deepLink.isNullOrBlank()) {
      callbacks.notifyNotificationClick(application, deepLink, overrideFlags)
    }

    return true
  }

  /**
   * Fetch the current live notification state and feed it through the render
   * pipeline as a synthetic `start`, so a late subscriber sees the running
   * activity without waiting for the next update push.
   */
  private suspend fun catchUp(liveNotificationId: String) {
    val handler = handler ?: return
    val json = apiRepository.fetchLiveActivity(liveNotificationId) ?: return
    val envelope = LiveActivityPayloadParser.buildCatchUpEnvelope(json) ?: return
    handler.handlePush(envelope)
  }

  // Pushes queued while offline arrive together, and one fetch is enough for all of them.
  private suspend fun catchUpIfSubscribed(liveNotificationId: String): Boolean {
    if (sharedPref.getLiveActivitySubscriberId(liveNotificationId).isEmpty()) return false

    if (catchUpsInProgress.add(liveNotificationId)) {
      try {
        catchUp(liveNotificationId)
      } finally {
        catchUpsInProgress.remove(liveNotificationId)
      }
    }

    return true
  }
}
