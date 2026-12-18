import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;

// Same sampling as GetProcessCpuLoadWhileThreadsEnd: threads start and end while the load is read.
public class LoadChurn {
    public static void main(String[] args) throws Exception {
        OperatingSystemMXBean os = (OperatingSystemMXBean)
            ManagementFactory.getOperatingSystemMXBean();
        for (int i = 0; i < 4; i++) {
            Thread churn = new Thread(() -> {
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
                } catch (InterruptedException ex) { }
            });
            churn.setDaemon(true);
            churn.start();
        }
        os.getProcessCpuLoad();
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        int samples = 0, below = 0, above = 0;
        long end = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < end) {
            double l = os.getProcessCpuLoad();
            samples++;
            if (l < 0) below++;
            if (l > 1.0) above++;
            min = Math.min(min, l);
            max = Math.max(max, l);
        }
        System.out.println("samples " + samples + " min " + min + " max " + max
            + " below0 " + below + " above1 " + above);
    }
}
