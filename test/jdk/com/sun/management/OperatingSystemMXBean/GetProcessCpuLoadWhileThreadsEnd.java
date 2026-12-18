/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * This code is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License version 2 only, as
 * published by the Free Software Foundation.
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

/*
 * @test
 * @bug 8371757
 * @requires os.family == "mac"
 * @summary getProcessCpuLoad() matches the CPU time used and stays
 *          in [0, 1] while threads start and end
 * @run main/othervm GetProcessCpuLoadWhileThreadsEnd
 */

import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;
import java.time.Duration;

public class GetProcessCpuLoadWhileThreadsEnd {

    private static final int SPIN_THREADS = 2;
    private static final long MEASURE_MILLIS = 1000;
    private static final long MIN_CPU_NANOS = 100_000_000L;
    private static final double MAX_RATIO = 2.0;
    private static final int CHURN_THREADS = 4;
    private static final long SPIN_MILLIS = 5;
    private static final long CHURN_MILLIS = 2000;

    private static volatile boolean spinning = true;

    public static void main(String[] argv) throws Exception {
        OperatingSystemMXBean mbean = (OperatingSystemMXBean)
            ManagementFactory.getOperatingSystemMXBean();

        checkMagnitude(mbean);
        checkChurn(mbean);
    }

    // The load must roughly match the CPU time the OS reports for the process.
    private static void checkMagnitude(OperatingSystemMXBean mbean) throws Exception {
        Thread[] spinners = new Thread[SPIN_THREADS];
        for (int i = 0; i < SPIN_THREADS; i++) {
            spinners[i] = new Thread(() -> {
                while (spinning) {
                }
            });
            spinners[i].start();
        }

        try {
            // The first call only sets the baseline.
            mbean.getProcessCpuLoad();
            Duration cpuStart = totalCpuDuration();
            long timeStart = System.nanoTime();
            Thread.sleep(MEASURE_MILLIS);
            double load = mbean.getProcessCpuLoad();
            Duration cpuEnd = totalCpuDuration();
            long elapsedNanos = System.nanoTime() - timeStart;

            long cpuNanos = cpuEnd.minus(cpuStart).toNanos();
            if (load == -1.0) {
                System.out.println("Skipping the magnitude check: load is not available");
            } else if (cpuNanos < MIN_CPU_NANOS) {
                System.out.println("Skipping the magnitude check: only " + cpuNanos
                    + " ns of CPU time used");
            } else {
                double ratio = load * Runtime.getRuntime().availableProcessors()
                    * elapsedNanos / cpuNanos;
                System.out.println("load " + load + ", CPU time " + cpuNanos
                    + " ns, elapsed " + elapsedNanos + " ns, ratio " + ratio);
                if (ratio < 1 / MAX_RATIO || ratio > MAX_RATIO) {
                    throw new RuntimeException("getProcessCpuLoad() returned " + load
                        + ", which is " + ratio + " times the load the CPU time implies");
                }
            }
        } finally {
            spinning = false;
            for (Thread spinner : spinners) {
                spinner.join();
            }
        }
    }

    // ProcessHandle reads the CPU time from the OS independently of the MXBean.
    private static Duration totalCpuDuration() {
        return ProcessHandle.current().info().totalCpuDuration().orElseThrow();
    }

    private static void checkChurn(OperatingSystemMXBean mbean) {
        for (int i = 0; i < CHURN_THREADS; i++) {
            Thread churn = new Thread(GetProcessCpuLoadWhileThreadsEnd::churn);
            churn.setDaemon(true);
            churn.start();
        }

        int samples = 0;
        long end = System.nanoTime() + CHURN_MILLIS * 1_000_000L;
        while (System.nanoTime() < end) {
            double load = mbean.getProcessCpuLoad();
            samples++;
            // -1.0 means "not available", any other value outside [0, 1] is a bug.
            if ((load < 0.0 && load != -1.0) || load > 1.0) {
                throw new RuntimeException("getProcessCpuLoad() returned "
                    + load + " while threads were ending");
            }
        }
        System.out.println(samples + " samples while threads were ending");
    }

    private static void churn() {
        try {
            while (true) {
                Thread worker = new Thread(GetProcessCpuLoadWhileThreadsEnd::spin);
                worker.setDaemon(true);
                worker.start();
                worker.join();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void spin() {
        long end = System.nanoTime() + SPIN_MILLIS * 1_000_000L;
        while (System.nanoTime() < end) {
        }
    }
}
