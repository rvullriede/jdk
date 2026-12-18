/*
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
 * @summary Test that the thread of a ForkJoinPool's DelayScheduler does not
 *     inherit the context class loader or the inheritable thread locals of the
 *     thread that first scheduled a task
 * @library /test/lib
 * @run main/othervm DelaySchedulerContextClassLoader
 */

import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;

import jdk.test.lib.util.ForceGC;

public class DelaySchedulerContextClassLoader {

    private static final InheritableThreadLocal<Object> INHERITABLE
        = new InheritableThreadLocal<>();

    /** What the test sets on the scheduling thread, held weakly. */
    private record Inherited(WeakReference<ClassLoader> loader,
                             WeakReference<Object> threadLocalValue) { }

    public static void main(String[] args) throws Exception {
        List<String> failures = new ArrayList<>();
        testCommonPool(failures);
        testCustomPool(failures);
        if (!failures.isEmpty()) {
            throw new RuntimeException(String.join("; ", failures));
        }
    }

    /**
     * Starts the common pool's DelayScheduler through CompletableFuture.orTimeout
     * while the context class loader is a loader that must stay collectable.
     */
    private static void testCommonPool(List<String> failures) throws Exception {
        Inherited inherited = runWithNewLoader(() -> {
            CompletableFuture<String> future = new CompletableFuture<String>()
                .orTimeout(1, TimeUnit.HOURS);
            future.complete("done");
        });
        checkSchedulerThreads("common pool", "ForkJoinPool.commonPool-delayScheduler",
                              inherited, failures);
    }

    private static void testCustomPool(List<String> failures) throws Exception {
        ForkJoinPool pool = new ForkJoinPool(1);
        try {
            Inherited inherited = runWithNewLoader(
                () -> pool.schedule(() -> { }, 1, TimeUnit.HOURS).cancel(false));
            checkSchedulerThreads("custom pool", "ForkJoinPool-1-delayScheduler",
                                  inherited, failures);
        } finally {
            pool.shutdownNow();
        }
    }

    private static Inherited runWithNewLoader(Runnable action) {
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        ClassLoader loader = new URLClassLoader("test-loader", new URL[0], original);
        Object value = new Object();
        thread.setContextClassLoader(loader);
        INHERITABLE.set(value);
        try {
            action.run();
        } finally {
            INHERITABLE.remove();
            thread.setContextClassLoader(original);
        }
        return new Inherited(new WeakReference<>(loader), new WeakReference<>(value));
    }

    private static void checkSchedulerThreads(String pool,
                                              String threadName,
                                              Inherited inherited,
                                              List<String> failures) {
        ClassLoader systemLoader = ClassLoader.getSystemClassLoader();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().equals(threadName)
                && t.getContextClassLoader() != systemLoader) {
                failures.add(t.getName() + " does not have the system class loader"
                             + " as its context class loader");
            }
        }
        if (!ForceGC.wait(() -> inherited.loader().get() == null)) {
            failures.add("The context class loader is still reachable (" + pool + ")");
        }
        if (!ForceGC.wait(() -> inherited.threadLocalValue().get() == null)) {
            failures.add("An inheritable thread local value is still reachable ("
                         + pool + ")");
        }
    }
}
