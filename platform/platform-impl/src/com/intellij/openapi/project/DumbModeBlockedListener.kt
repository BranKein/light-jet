// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package com.intellij.openapi.project

import com.intellij.util.messages.Topic
import org.jetbrains.annotations.ApiStatus

@ApiStatus.Internal
interface DumbModeBlockedListener {
  /** Called when a feature was refused because the project is in dumb mode. */
  fun functionalityBlocked()

  companion object {
    @Topic.ProjectLevel
    @JvmField
    val TOPIC: Topic<DumbModeBlockedListener> = Topic(DumbModeBlockedListener::class.java, Topic.BroadcastDirection.NONE)
  }
}
