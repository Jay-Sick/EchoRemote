package com.example.echoremote

import android.service.notification.NotificationListenerService

/**
 * Empty on purpose. Android only lets an app list other apps' media sessions
 * if it holds notification access, and that access is granted to a service like this one.
 */
class MediaListenerService : NotificationListenerService()
