package com.pushpushgo.sdk.push.dto

class PushPushGoNotification(
  val campaignId: String,
  val title: String,
  val body: String,
  val redirectLink: String,
  val priority: Int = 0,
) {
  override fun equals(other: Any?): Boolean =
    other is PushPushGoNotification &&
      campaignId == other.campaignId &&
      title == other.title &&
      body == other.body &&
      redirectLink == other.redirectLink &&
      priority == other.priority

  override fun hashCode(): Int {
    var result = campaignId.hashCode()
    result = 31 * result + title.hashCode()
    result = 31 * result + body.hashCode()
    result = 31 * result + redirectLink.hashCode()
    result = 31 * result + priority.hashCode()
    return result
  }

  override fun toString(): String =
    "PushPushGoNotification(campaignId=$campaignId, title=$title, body=$body, " +
      "redirectLink=$redirectLink, priority=$priority)"
}
