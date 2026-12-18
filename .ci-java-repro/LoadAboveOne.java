import com.sun.management.OperatingSystemMXBean;
import java.lang.management.ManagementFactory;

public class LoadAboveOne {
    public static void main(String[] args) {
        OperatingSystemMXBean os = (OperatingSystemMXBean)
            ManagementFactory.getOperatingSystemMXBean();
        Thread spinner = new Thread(() -> { while (true) { } });
        spinner.setDaemon(true);
        spinner.start();
        os.getProcessCpuLoad(); // sets the baseline
        double max = 0;
        long end = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < end) {
            max = Math.max(max, os.getProcessCpuLoad());
        }
        System.out.println("max load " + max);
    }
}
