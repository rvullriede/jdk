/*
 * Copyright (c) 2011, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.  Oracle designates this
 * particular file as subject to the "Classpath" exception as provided
 * by Oracle in the LICENSE file that accompanied this code.
 *
 * This code is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
 * FITNESS FOR A PARTICULAR PURPOSE.  See the GNU General Public License
 * version 2 for more details (a copy is included in the LICENSE file that
 * accompanied this code).
 *
 * You should have received a copy of the GNU General Public License version
 * 2 along with this work; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * Please contact Oracle, 500 Oracle Parkway, Redwood Shores, CA 94065 USA
 * or visit www.oracle.com if you need additional information or have any
 * questions.
 */

#include "com_sun_management_internal_OperatingSystemImpl.h"

#include <pthread.h>
#include <stdint.h>
#include <sys/param.h>
#include <sys/sysctl.h>
#include <time.h>
#include <mach/mach.h>
#include <mach/mach_time.h>
#include <mach/task_info.h>

#include "jvm.h"

JNIEXPORT jdouble JNICALL
Java_com_sun_management_internal_OperatingSystemImpl_getCpuLoad0
(JNIEnv *env, jobject dummy)
{
    // This code is influenced by the darwin top source

    kern_return_t kr;
    mach_msg_type_number_t count;
    host_cpu_load_info_data_t load;

    static jlong last_used  = 0;
    static jlong last_total = 0;

    count = HOST_CPU_LOAD_INFO_COUNT;
    kr = host_statistics(mach_host_self(), HOST_CPU_LOAD_INFO, (host_info_t)&load, &count);
    if (kr != KERN_SUCCESS) {
        return -1;
    }

    jlong used  = load.cpu_ticks[CPU_STATE_USER] + load.cpu_ticks[CPU_STATE_NICE] + load.cpu_ticks[CPU_STATE_SYSTEM];
    jlong total = used + load.cpu_ticks[CPU_STATE_IDLE];

    if (last_used == 0 || last_total == 0) {
        // First call, just set the last values
        last_used  = used;
        last_total = total;
        // return 0 since we have no data, not -1 which indicates error
        return 0;
    }

    jlong used_delta  = used - last_used;
    jlong total_delta = total - last_total;
    if (total_delta == 0) {
        return 0;
    }

    jdouble cpu = (jdouble) used_delta / total_delta;

    last_used  = used;
    last_total = total;

    return cpu;
}


#define NANOS_PER_SECOND 1000000000ULL

static pthread_once_t tick_rate_once = PTHREAD_ONCE_INIT;
static uint64_t tick_rate_numer;
static uint64_t tick_rate_denom;
static const char *tick_rate_error;

#if defined(__x86_64__)
static int is_translated(void) {
    int translated = 0;
    size_t size = sizeof(translated);

    // A failed lookup means not translated, as in vm_version_bsd_x86.cpp.
    if (sysctlbyname("sysctl.proc_translated", &translated, &size, NULL, 0) != 0) {
        return 0;
    }
    return translated == 1;
}
#endif

static void init_tick_rate(void) {
#if defined(__x86_64__)
    // Rosetta 2 reports a 1/1 timebase, but task_info still counts native ticks.
    if (is_translated()) {
        uint64_t frequency = 0;
        size_t size = sizeof(frequency);
        if (sysctlbyname("hw.tbfrequency", &frequency, &size, NULL, 0) != 0 || frequency == 0) {
            tick_rate_error = "failed to read hw.tbfrequency";
            return;
        }
        uint64_t a = NANOS_PER_SECOND;
        uint64_t b = frequency;
        while (b != 0) {
            uint64_t rest = a % b;
            a = b;
            b = rest;
        }
        tick_rate_numer = NANOS_PER_SECOND / a;
        tick_rate_denom = frequency / a;
        return;
    }
#endif
    mach_timebase_info_data_t timebase;
    if (mach_timebase_info(&timebase) != KERN_SUCCESS) {
        tick_rate_error = "mach_timebase_info failed";
        return;
    }
    tick_rate_numer = timebase.numer;
    tick_rate_denom = timebase.denom;
}

// Returns NULL on success, otherwise a description of what failed.
// One task_info call reads terminated and live thread time together.
static const char *task_cpu_nanos(uint64_t *nanos) {
    task_absolutetime_info_data_t info;
    mach_msg_type_number_t count = TASK_ABSOLUTETIME_INFO_COUNT;

    pthread_once(&tick_rate_once, init_tick_rate);
    if (tick_rate_error != NULL) {
        return tick_rate_error;
    }
    if (task_info(mach_task_self(), TASK_ABSOLUTETIME_INFO,
                  (task_info_t)&info, &count) != KERN_SUCCESS) {
        return "task_info(TASK_ABSOLUTETIME_INFO) failed";
    }
    *nanos = (info.total_user + info.total_system) * tick_rate_numer / tick_rate_denom;
    return NULL;
}

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;

static jdouble process_cpu_load(jint ncpus) {
    uint64_t task_nanos;

    static jlong last_task_time = 0;
    static jlong last_now       = 0;

    if (task_cpu_nanos(&task_nanos) != NULL) {
        return -1;
    }

    // Raw, so it keeps counting in sleep and does not follow wall clock steps.
    uint64_t now = clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW);
    if (now == 0) {
        return -1;
    }
    jlong task_time = (jlong) task_nanos;

    if ((last_task_time == 0) || (last_now == 0)) {
        // First call, just set the last values.
        last_task_time = task_time;
        last_now       = (jlong) now;
        // return 0 since we have no data, not -1 which indicates error
        return 0;
    }

    jlong task_time_delta = task_time - last_task_time;
    jlong time_delta      = ((jlong) now - last_now) * ncpus;
    if (time_delta == 0) {
        return -1;
    }

    jdouble cpu = (jdouble) task_time_delta / time_delta;

    last_task_time = task_time;
    last_now       = (jlong) now;

    // Short sample windows read above 1; the lower bound is defensive.
    cpu = MAX(cpu, 0.0);
    return MIN(cpu, 1.0);
}

JNIEXPORT jdouble JNICALL
Java_com_sun_management_internal_OperatingSystemImpl_getProcessCpuLoad0
(JNIEnv *env, jobject dummy)
{
    // A VM call, so made outside the lock as on Linux.
    jint ncpus = JVM_ActiveProcessorCount();

    pthread_mutex_lock(&lock);
    jdouble cpu = process_cpu_load(ncpus);
    pthread_mutex_unlock(&lock);
    return cpu;
}

JNIEXPORT jdouble JNICALL
Java_com_sun_management_internal_OperatingSystemImpl_getSingleCpuLoad0
(JNIEnv *env, jobject dummy, jint cpu_number)
{
    return -1.0;
}

JNIEXPORT jlong JNICALL
Java_com_sun_management_internal_OperatingSystemImpl_getHostTotalCpuTicks0
(JNIEnv *env, jobject mbean)
{
    return -1;
}

JNIEXPORT jint JNICALL
Java_com_sun_management_internal_OperatingSystemImpl_getHostConfiguredCpuCount0
(JNIEnv *env, jobject mbean)
{
    return -1;
}

JNIEXPORT jint JNICALL
Java_com_sun_management_internal_OperatingSystemImpl_getHostOnlineCpuCount0
(JNIEnv *env, jobject mbean)
{
    return -1;
}

