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
 * @requires os.family == "mac"
 * @summary getProcessCpuTime() never decreases while threads start and end
 * @run main/othervm GetProcessCpuTimeWhileThreadsEnd
 */

import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;

public class GetProcessCpuTimeWhileThreadsEnd {

    private static final int CHURN_THREADS = 4;
    private static final long SPIN_MILLIS = 5;
    private static final long CHURN_MILLIS = 2000;

    public static void main(String[] argv) throws Exception {
        OperatingSystemMXBean mbean = (OperatingSystemMXBean)
            ManagementFactory.getOperatingSystemMXBean();

        for (int i = 0; i < CHURN_THREADS; i++) {
            Thread churn = new Thread(GetProcessCpuTimeWhileThreadsEnd::churn);
            churn.setDaemon(true);
            churn.start();
        }

        // Guards the two-step getrusage read; it cannot fail on macOS 26.
        int samples = 0;
        long last = mbean.getProcessCpuTime();
        long end = System.nanoTime() + CHURN_MILLIS * 1_000_000L;
        while (System.nanoTime() < end) {
            long cpuTime = mbean.getProcessCpuTime();
            samples++;
            if (cpuTime < last) {
                throw new RuntimeException("getProcessCpuTime() went from "
                    + last + " to " + cpuTime + " while threads were ending");
            }
            last = cpuTime;
        }
        System.out.println(samples + " samples while threads were ending");
    }

    private static void churn() {
        try {
            while (true) {
                Thread worker = new Thread(GetProcessCpuTimeWhileThreadsEnd::spin);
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
