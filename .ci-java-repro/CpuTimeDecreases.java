import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;

// Logic of GetProcessCpuTimeWhileThreadsEnd, repeated for a total duration.
// Counts decreases instead of throwing on the first one.
public class CpuTimeDecreases {
    public static void main(String[] args) throws Exception {
        long totalSeconds = Long.parseLong(args[0]);
        long windowMillis = 2000;
        OperatingSystemMXBean mbean = (OperatingSystemMXBean)
            ManagementFactory.getOperatingSystemMXBean();
        for (int i = 0; i < 4; i++) {
            Thread churn = new Thread(CpuTimeDecreases::churn);
            churn.setDaemon(true);
            churn.start();
        }
        int iterations = 0, failingIterations = 0;
        long samples = 0, decreases = 0, worstDrop = 0;
        long deadline = System.nanoTime() + totalSeconds * 1_000_000_000L;
        while (System.nanoTime() < deadline) {
            iterations++;
            boolean failed = false;
            long last = mbean.getProcessCpuTime();
            long end = System.nanoTime() + windowMillis * 1_000_000L;
            while (System.nanoTime() < end) {
                long t = mbean.getProcessCpuTime();
                samples++;
                if (t < last) {
                    decreases++;
                    failed = true;
                    worstDrop = Math.max(worstDrop, last - t);
                }
                last = t;
            }
            if (failed) failingIterations++;
        }
        System.out.println("iterations " + iterations + " failingIterations " + failingIterations
            + " samples " + samples + " decreases " + decreases + " worstDropNs " + worstDrop);
    }

    private static void churn() {
        try {
            while (true) {
                Thread w = new Thread(() -> {
                    long e = System.nanoTime() + 5_000_000L;
                    while (System.nanoTime() < e) { }
                });
                w.setDaemon(true);
                w.start();
                w.join();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
