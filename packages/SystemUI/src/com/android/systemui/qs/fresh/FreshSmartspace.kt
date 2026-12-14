/*
 * Copyright (C) 2026 Project 404
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.qs.fresh

import android.app.smartspace.SmartspaceTarget

/** P404: the lockscreen smartspace session's latest targets, for the smart tile's cards. */
object FreshSmartspace {

    private var targets: List<SmartspaceTarget> = emptyList()
    private val listeners = ArrayList<Runnable>()

    /** Set by the lockscreen smartspace session on every update. */
    @JvmStatic
    fun setTargets(value: List<SmartspaceTarget>) {
        targets = value
        for (i in listeners.indices) listeners[i].run()
    }

    @JvmStatic fun getTargets(): List<SmartspaceTarget> = targets

    @JvmStatic
    fun addListener(listener: Runnable) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    @JvmStatic
    fun removeListener(listener: Runnable) {
        listeners.remove(listener)
    }
}
