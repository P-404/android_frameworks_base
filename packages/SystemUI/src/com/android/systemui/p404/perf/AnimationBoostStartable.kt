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

package com.android.systemui.p404.perf

import android.app.ActivityManager
import android.os.RemoteException
import android.util.Log
import com.android.systemui.CoreStartable
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.keyguard.domain.interactor.KeyguardTransitionInteractor
import com.android.systemui.power.domain.interactor.PowerInteractor
import com.android.systemui.power.shared.model.ScreenPowerState
import com.android.systemui.shade.domain.interactor.ShadeAnimationInteractor
import com.android.systemui.shade.domain.interactor.ShadeInteractor
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

@SysUISingleton
class AnimationBoostStartable
@Inject
constructor(
    @Application private val scope: CoroutineScope,
    @Background private val bgDispatcher: CoroutineDispatcher,
    private val shadeInteractor: ShadeInteractor,
    private val shadeAnimationInteractor: ShadeAnimationInteractor,
    private val keyguardTransitionInteractor: KeyguardTransitionInteractor,
    private val powerInteractor: PowerInteractor,
) : CoreStartable {

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun start() {
        val shadeActive =
            combine(
                shadeInteractor.isUserInteracting,
                shadeAnimationInteractor.isAnyCloseAnimationRunning,
                shadeAnimationInteractor.isAnyFlingAnimationRunning,
                powerInteractor.screenPowerState,
            ) { interacting, closing, flinging, screen ->
                screen == ScreenPowerState.SCREEN_ON && (interacting || closing || flinging)
            }

        scope.launch(bgDispatcher) {
            combine(shadeActive, keyguardTransitionInteractor.isInTransition) { shade, keyguard ->
                    shade || keyguard
                }
                .distinctUntilChanged()
                .transformLatest { active ->
                    if (!active) delay(RELEASE_DELAY_MS)
                    emit(active)
                }
                .distinctUntilChanged()
                .dropWhile { !it }
                .collect { setBoost(it) }
        }
    }

    private fun setBoost(enable: Boolean) {
        try {
            ActivityManager.getService().setSystemUiAnimationBoost(enable)
        } catch (e: RemoteException) {
            Log.w(TAG, "setSystemUiAnimationBoost($enable) failed", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "setSystemUiAnimationBoost($enable) denied", e)
        }
    }

    private companion object {
        const val TAG = "AnimationBoost"
        const val RELEASE_DELAY_MS = 200L
    }
}
