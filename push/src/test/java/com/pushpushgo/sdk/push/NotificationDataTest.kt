package com.pushpushgo.sdk.push

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.pushpushgo.sdk.push.dto.PushPushGoNotification
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class NotificationDataTest {
  private val pushData =
    mapOf(
      "project" to "project ID",
      "campaign" to "campaign ID",
      "redirectLink" to "https://pushpushgo.com/pl/blog",
      "notification" to
        """{"badge":1,"sound":"default","vibrate":"true","title":"Notification title","body":"Notification body","priority":0,"click_action":"APP_PUSH_CLICK"}""",
    )

  private val expected =
    PushPushGoNotification(
      title = "Notification title",
      body = "Notification body",
      campaignId = "campaign ID",
      priority = 0,
      redirectLink = "https://pushpushgo.com/pl/blog",
    )

  @Test
  fun `notification details are read from a map`() {
    assertEquals(expected, PushNotifications.getNotificationDetails(pushData))
  }

  @Test
  fun `notification data is from PushPushGo`() {
    assertTrue(PushNotifications.isPushPushGoNotification(pushData))
  }

  @Test
  fun `an action without a link does not prevent reading notification details`() {
    val actions =
      """[{"link":"https://pushpushgo.com","action":"ACTION_PUSH","title":"Test action"},{"link":null,"action":"ACTION_PUSH","title":"Test action"}]"""

    assertEquals(expected, PushNotifications.getNotificationDetails(pushData + ("actions" to actions)))
  }
}
