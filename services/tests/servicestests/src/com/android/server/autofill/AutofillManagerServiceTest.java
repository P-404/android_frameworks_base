/*
 * Copyright (C) 2018 The Android Open Source Project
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
package com.android.server.autofill;

import static com.android.server.autofill.AutofillManagerService.getAllowedCompatModePackages;

import static com.google.common.truth.Truth.assertThat;

import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.UserInfo;
import android.service.autofill.AutofillService;

import androidx.test.platform.app.InstrumentationRegistry;

import com.android.server.LocalServices;
import com.android.server.pm.UserManagerInternal;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.Collections;
import java.util.Map;

@RunWith(JUnit4.class)
public class AutofillManagerServiceTest {

    @Before
    public void setUp() {
        UserManagerInternal mockUserManagerInternal = mock(UserManagerInternal.class);
        when(mockUserManagerInternal.getUserInfos()).thenReturn(new UserInfo[0]);
        LocalServices.removeServiceForTest(UserManagerInternal.class);
        LocalServices.addService(UserManagerInternal.class, mockUserManagerInternal);
    }

    @After
    public void tearDown() {
        LocalServices.removeServiceForTest(UserManagerInternal.class);
    }

    @Test
    public void testGetAllowedCompatModePackages_null() {
        assertThat(getAllowedCompatModePackages(null)).isNull();
    }

    @Test
    public void testGetAllowedCompatModePackages_empty() {
        assertThat(getAllowedCompatModePackages("")).isNull();
    }

    @Test
    public void testGetAllowedCompatModePackages_onePackageNoUrls() {
        assertThat(getAllowedCompatModePackages("one_is_the_loniest_package"))
                .containsExactly("one_is_the_loniest_package", null);
    }

    @Test
    public void testGetAllowedCompatModePackages_onePackageMissingEndDelimiter() {
        assertThat(getAllowedCompatModePackages("one_is_the_loniest_package[")).isEmpty();
    }

    @Test
    public void testGetAllowedCompatModePackages_onePackageOneUrl() {
        final Map<String, String[]> result =
                getAllowedCompatModePackages("one_is_the_loniest_package[url]");
        assertThat(result).hasSize(1);
        assertThat(result.get("one_is_the_loniest_package")).asList().containsExactly("url");
    }

    @Test
    public void testGetAllowedCompatModePackages_onePackageMultipleUrls() {
        final Map<String, String[]> result =
                getAllowedCompatModePackages("one_is_the_loniest_package[4,5,8,15,16,23,42]");
        assertThat(result).hasSize(1);
        assertThat(result.get("one_is_the_loniest_package")).asList()
            .containsExactly("4", "5", "8", "15", "16", "23", "42");
    }

    @Test
    public void testGetAllowedCompatModePackages_multiplePackagesOneInvalid() {
        final Map<String, String[]> result = getAllowedCompatModePackages("one:two[");
        assertThat(result).hasSize(1);
        assertThat(result.get("one")).isNull();
    }

    @Test
    public void testGetAllowedCompatModePackages_multiplePackagesMultipleUrls() {
        final Map<String, String[]> result =
                getAllowedCompatModePackages("p1[p1u1]:p2:p3[p3u1,p3u2]");
        assertThat(result).hasSize(3);
        assertThat(result.get("p1")).asList().containsExactly("p1u1");
        assertThat(result.get("p2")).isNull();
        assertThat(result.get("p3")).asList().containsExactly("p3u1", "p3u2");
    }

    @Test
    public void testGetAllowedCompatModePackages_threePackagesOneInvalid() {
        final Map<String, String[]> result =
                getAllowedCompatModePackages("p1[p1u1]:p2[:p3[p3u1,p3u2]");
        assertThat(result).hasSize(2);
        assertThat(result.get("p1")).asList().containsExactly("p1u1");
        assertThat(result.get("p3")).asList().containsExactly("p3u1", "p3u2");
    }

    /**
     * Verifies that {@link AutofillManagerServiceImpl#newServiceInfoLocked} throws {@link
     * SecurityException} when the service does not declare the {@link
     * AutofillService#SERVICE_INTERFACE} intent filter.
     */
    @Test
    @SuppressWarnings("GuardedBy")
    public void testNewServiceInfoLocked_missingIntentFilter_throwsSecurityException() {
        PackageManager mockPm = mock(PackageManager.class);
        Context testContext =
                new ContextWrapper(
                        InstrumentationRegistry.getInstrumentation().getTargetContext()) {
                    @Override
                    public PackageManager getPackageManager() {
                        return mockPm;
                    }
                };

        AutofillManagerService service = new AutofillManagerService(testContext);
        // Pass disabled=true to avoid binding the background augmented autofill service.
        AutofillManagerServiceImpl serviceImpl = service.newServiceLocked(0, true);

        ComponentName comp =
                new ComponentName("com.example.autofill", "com.example.autofill.MyAutofillService");
        when(mockPm.queryIntentServicesAsUser(any(Intent.class), anyInt(), eq(0)))
                .thenReturn(Collections.emptyList());

        SecurityException ex =
                assertThrows(SecurityException.class, () -> serviceImpl.newServiceInfoLocked(comp));
        assertThat(ex.getMessage())
                .contains(
                        "Service does not declare intent filter "
                                + AutofillService.SERVICE_INTERFACE);
    }

    /**
     * Verifies that {@link AutofillManagerServiceImpl#newServiceInfoLocked} throws {@link
     * SecurityException} when the resolved {@link ServiceInfo} does not require {@link
     * Manifest.permission#BIND_AUTOFILL_SERVICE} or {@link Manifest.permission#BIND_AUTOFILL}.
     */
    @Test
    @SuppressWarnings("GuardedBy")
    public void testNewServiceInfoLocked_missingPermission_throwsSecurityException() {
        PackageManager mockPm = mock(PackageManager.class);
        Context testContext =
                new ContextWrapper(
                        InstrumentationRegistry.getInstrumentation().getTargetContext()) {
                    @Override
                    public PackageManager getPackageManager() {
                        return mockPm;
                    }
                };

        AutofillManagerService service = new AutofillManagerService(testContext);
        // Pass disabled=true to avoid binding the background augmented autofill service.
        AutofillManagerServiceImpl serviceImpl = service.newServiceLocked(0, true);

        ComponentName comp =
                new ComponentName("com.example.autofill", "com.example.autofill.MyAutofillService");
        ResolveInfo resolveInfo = new ResolveInfo();
        resolveInfo.serviceInfo = new ServiceInfo();
        resolveInfo.serviceInfo.packageName = comp.getPackageName();
        resolveInfo.serviceInfo.name = comp.getClassName();
        resolveInfo.serviceInfo.permission = "android.permission.BIND_AUTOFILL_SERVICE_NONO";
        when(mockPm.queryIntentServicesAsUser(any(Intent.class), anyInt(), eq(0)))
                .thenReturn(Collections.singletonList(resolveInfo));

        SecurityException ex =
                assertThrows(SecurityException.class, () -> serviceImpl.newServiceInfoLocked(comp));
        assertThat(ex.getMessage())
                .contains(
                        "Service does not require permission "
                                + Manifest.permission.BIND_AUTOFILL_SERVICE);

        resolveInfo.serviceInfo.permission = null;
        ex = assertThrows(SecurityException.class, () -> serviceImpl.newServiceInfoLocked(comp));
        assertThat(ex.getMessage())
                .contains(
                        "Service does not require permission "
                                + Manifest.permission.BIND_AUTOFILL_SERVICE);
    }

    /**
     * Verifies that {@link AutofillManagerServiceImpl#newServiceInfoLocked} passes permission
     * validation when the resolved {@link ServiceInfo} requires {@link
     * Manifest.permission#BIND_AUTOFILL_SERVICE} or {@link Manifest.permission#BIND_AUTOFILL}.
     */
    @Test
    @SuppressWarnings("GuardedBy")
    public void testNewServiceInfoLocked_validPermission_passesPermissionCheck() {
        PackageManager mockPm = mock(PackageManager.class);
        Context testContext =
                new ContextWrapper(
                        InstrumentationRegistry.getInstrumentation().getTargetContext()) {
                    @Override
                    public PackageManager getPackageManager() {
                        return mockPm;
                    }
                };

        AutofillManagerService service = new AutofillManagerService(testContext);
        // Pass disabled=true to avoid binding the background augmented autofill service.
        AutofillManagerServiceImpl serviceImpl = service.newServiceLocked(0, true);

        ComponentName comp =
                new ComponentName("com.example.autofill", "com.example.autofill.MyAutofillService");
        ResolveInfo resolveInfo = new ResolveInfo();
        resolveInfo.serviceInfo = new ServiceInfo();
        resolveInfo.serviceInfo.packageName = comp.getPackageName();
        resolveInfo.serviceInfo.name = comp.getClassName();
        resolveInfo.serviceInfo.permission = Manifest.permission.BIND_AUTOFILL_SERVICE;
        when(mockPm.queryIntentServicesAsUser(any(Intent.class), anyInt(), eq(0)))
                .thenReturn(Collections.singletonList(resolveInfo));

        assertThrows(
                PackageManager.NameNotFoundException.class,
                () -> serviceImpl.newServiceInfoLocked(comp));

        resolveInfo.serviceInfo.permission = Manifest.permission.BIND_AUTOFILL;
        assertThrows(
                PackageManager.NameNotFoundException.class,
                () -> serviceImpl.newServiceInfoLocked(comp));
    }
}
