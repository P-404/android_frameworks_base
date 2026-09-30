/*
 * Copyright (C) 2026 The Android Open Source Project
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

package com.android.server.stats.pull;

import static com.google.common.truth.Truth.assertThat;

import android.app.StatsManager;
import android.content.Context;
import android.platform.test.annotations.Presubmit;
import android.util.StatsEvent;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SmallTest;

import com.android.internal.util.FrameworkStatsLog;
import com.android.modules.utils.testing.ExtendedMockitoRule;
import com.android.modules.utils.testing.TestableSystemProperties;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;

/**
 * Tests for {@link StatsPullAtomService}.
 *
 * Build/Install/Run:
 * atest FrameworksMockingServicesTests:StatsPullAtomServiceTest
 */
@SmallTest
@RunWith(AndroidJUnit4.class)
@Presubmit
@SuppressWarnings("GuardedBy")
public class StatsPullAtomServiceTest {

    @Rule
    public final ExtendedMockitoRule mExtendedMockitoRule =
            new ExtendedMockitoRule.Builder(this)
                    .addStaticMockFixtures(TestableSystemProperties::new)
                    .build();

    private StatsPullAtomService mService;

    @Before
    public void setUp() {
        Context context = ApplicationProvider.getApplicationContext();
        mService = new StatsPullAtomService(context);
    }


    @Test
    public void testPullGblBootStats_skippedWhenPropertiesUnset() {
        List<StatsEvent> data = new ArrayList<>();
        int result = mService.pullGblBootStatsLocked(FrameworkStatsLog.GBL_BOOT_STATS, data);

        assertThat(result).isEqualTo(StatsManager.PULL_SKIP);
        assertThat(data).isEmpty();
    }

    @Test
    public void testPullGblBootStats_successWhenPropertiesSet() {
        TestableSystemProperties.set("ro.boot.gbl.version", "1.0.0");
        TestableSystemProperties.set("ro.boot.gbl.build_number", "12345");
        TestableSystemProperties.set("ro.boot.gbl.fingerprint", "google/pixel/device");
        TestableSystemProperties.set("ro.boot.gbl.vcs", "vcs_hash_abc");
        TestableSystemProperties.set("ro.boot.gbl.fw.api_level", "2");
        TestableSystemProperties.set("ro.boot.gbl.perf.boot_time", "500000");
        TestableSystemProperties.set("ro.boot.gbl.perf.avb", "100000");
        TestableSystemProperties.set("ro.boot.gbl.fw_version.gbl_os_config", "1.0");
        TestableSystemProperties.set("ro.boot.gbl.fw_version.gbl_boot_control", "1.1");
        TestableSystemProperties.set("ro.boot.gbl.fw_version.gbl_boot_memory", "0.2");
        TestableSystemProperties.set("ro.boot.gbl.fw_version.gbl_avb", "1.0");
        TestableSystemProperties.set("ro.boot.gbl.fw_version.gbl_avf", "1.0");

        List<StatsEvent> data = new ArrayList<>();
        int result = mService.pullGblBootStatsLocked(FrameworkStatsLog.GBL_BOOT_STATS, data);

        assertThat(result).isEqualTo(StatsManager.PULL_SUCCESS);
        assertThat(data).hasSize(1);
        assertThat(data.get(0)).isNotNull();
    }

    @Test
    public void testPullGblBootStats_successWhenSinglePropertySet() {
        TestableSystemProperties.set("ro.boot.gbl.version", "1.0.0");

        List<StatsEvent> data = new ArrayList<>();
        int result = mService.pullGblBootStatsLocked(FrameworkStatsLog.GBL_BOOT_STATS, data);

        assertThat(result).isEqualTo(StatsManager.PULL_SUCCESS);
        assertThat(data).hasSize(1);
        assertThat(data.get(0)).isNotNull();
    }

    @Test
    public void testPullGblBootStats_successWhenOnlyTimingSet() {
        TestableSystemProperties.set("ro.boot.gbl.perf.boot_time", "300000");

        List<StatsEvent> data = new ArrayList<>();
        int result = mService.pullGblBootStatsLocked(FrameworkStatsLog.GBL_BOOT_STATS, data);

        assertThat(result).isEqualTo(StatsManager.PULL_SUCCESS);
        assertThat(data).hasSize(1);
        assertThat(data.get(0)).isNotNull();
    }
}
