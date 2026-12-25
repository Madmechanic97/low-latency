import java.io.FileInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/**
 * command to create 5GiB file <mkfile 5g testfile.bin>
 * command to collect system logs <fs_usage -w -f filesys java > fis_activity_full.txt>
 * -f filesys keeps only file-system events: open, read, close, and disk reads like RdData/PgIn.
 */
public class FileLoading {

    static final String FILE = "testfile.bin";

    /**
     * Java compiled to byte code at compile time
     * At runtime byte code is mapped to machine code by interpreter which maps byte code to routines
     * this takes time
     *
     * The JIT (just in time compiler) compiles the hot paths directly to machine code so it executes fast
     * To get this effect to kick-in we will warm up the JVM by running the function a number of times
     *
     * Another effect of pre-running the code we want to time is that any page-caches or page-faults are fixed
     * so we just time the pure read rather than cost of deal with page cache miss (FileInputStream) or page-fault (Memory Mapping)
     * */
    static final int NUM_OF_WARMS = 5;

    // Every times run is repeated 7 times and median calculated
    static final int RUNS = 7;
    public static final int KERNEL_READ_REQUEST_SIZE = 64 * 1024; // 64 KiB

    // It stops the JIT from skipping the work
    static volatile long sink;

    interface Task {
        long run() throws IOException;
    }

    static void main(String[] args) throws IOException {

        // useful for filtering system call logs
        System.out.println("PID: " + ProcessHandle.current().pid());


        // Previous runs: 269.246 ms 273.558 ms 271.439 ms
        bench("buffered read", FileLoading::getFileInputStreamTotalBytes);


        /** Should execute <sudo purge> to clean page cache between file input stream and memory mapping run
         * so that previous runs does not help the subsequents performance
         */

        /**
         Creating the initial page table mapping between virtual native memory buffer and page cache frames is performance intensive
         Since we just want to time pure reads this is kept outside timed code
         Previous runs: 76.250 ms 76.465 ms 76.440 ms
         */
        try (FileChannel ch = open(); Arena arena = Arena.ofConfined()) {
            MemorySegment seg = map(ch, arena);
            bench("mmap, mapped once, reused", () -> checksum(seg));
        }
    }

    /**
     * With a 64 KiB buffer, reading 5 GiB takes about 82,000 request
     * */
    static long getFileInputStreamTotalBytes() throws IOException {
        try (FileInputStream fis = new FileInputStream(FILE)) {
            byte[] buffer = new byte[KERNEL_READ_REQUEST_SIZE];
            long total = 0;
            int bytesRead;
            while ((bytesRead = fis.read(buffer)) != -1) {
                total += bytesRead;
            }
            return total;
        }
    }

    static FileChannel open() throws IOException {
        return FileChannel.open(Path.of(FILE), StandardOpenOption.READ);
    }

    static MemorySegment map(FileChannel ch, Arena arena) throws IOException {
        return ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size(), arena);
    }

    /**
     * MemorySegment lazily loads memory
     * your program doesn't send requests per chunk at all. It reads the memory directly.
     * The 8 bytes are just sizes of bytes XOR (ex-or) is calculated which is very fast
     * */
    static long checksum(MemorySegment seg) {
        long size = seg.byteSize();
        long result = 0;
        long i = 0;
        for (; i <= size - Long.BYTES; i += Long.BYTES) {
            result ^= seg.get(ValueLayout.JAVA_LONG_UNALIGNED, i);
        }
        for (; i < size; i++) {
            result ^= seg.get(ValueLayout.JAVA_BYTE, i);
        }
        return result;
    }

    static void bench(String name, Task task) {
        try {
            for (int i = 0; i < NUM_OF_WARMS; i++) {
                sink = task.run();
            }
            long[] times = new long[RUNS];
            for (int i = 0; i < RUNS; i++) {
                long start = System.nanoTime();
                sink = task.run();
                times[i] = System.nanoTime() - start;
            }
            Arrays.sort(times);
            System.out.printf("   %-38s median %10.3f ms   (result %d)%n",
                    name, times[RUNS / 2] / 1e6, sink);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}