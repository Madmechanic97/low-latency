import java.io.*;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * to create text file of specified size: head -c 3G /dev/urandom | base64 -w 0 > sample.txt
 * to observe system calls: sudo fs_usage -w -f filesys <PID> > memory_mapping_activity.txt
 * purge ram file cache using: sudo purge
 */

public class Runner {

    public static final String FILE = "sample.bin";

    static void main() {

//        System.out.println("PID: " + ProcessHandle.current().pid());

        //  Previous runs: 591 ms 501 ms 632 ms // 247 235 227
        warmJVM(Runner::loadUsingFileInputStream);
        timer(Runner::loadUsingFileInputStream);

        // Previous runs: 267 ms 259 ms 262 ms
//        warmJVM(Runner::memoryMapping);
//        timer(Runner::memoryMapping);

        // Previous runs: 262ms 513ms 257ms 258ms
//        warmJVM(Runner::memoryMappingWithArena);
//        timer(Runner::memoryMappingWithArena);

    }

    private static void warmJVM(Runnable runnable) {
        for (int i = 0; i < 10; i++) {
            runnable.run();
        }
    }

    private static void timer(Runnable runnable) {
        long before = System.nanoTime();
        runnable.run();
        long after = System.nanoTime();
        long elapsed = (after - before) / 1_000_000;
        System.out.println("Execution time: " + elapsed + " ms");
    }

    private static String loadUsingFileInputStream() {
        try (FileInputStream fis = new FileInputStream(FILE)) {

            byte[] allBytes = fis.readAllBytes();

            String data = new String(allBytes);

            return data;

        } catch (IOException e) {
            System.out.print("Failed to load file");
        }
        return null;
    }

    /**
     * Java 1.4 MappedByteBuffer Problems
     * <p>
     * You can't unmap it yourself. Closing the RandomAccessFile or the channel doesn't remove the mapping (page table).
     * The memory is only unmapped when the garbage collector notices the MappedByteBuffer is unreachable.
     * That could be seconds later, much later, or never if the heap is never under pressure.
     * There's no public unmap(); people resorted to sun.misc.Unsafe.invokeCleaner() hacks.
     * <p>
     * Mappings pile up. Because unmapping waits on the GC, code that maps many files can hold a lot of
     * virtual address space. It can also hit the OS limit on mappings (vm.max_map_count on Linux) long
     * before the Java heap looks full, so the GC has no reason to run.
     * <p>
     * Files stay locked on Windows. While the mapping is alive you can't delete, rename or truncate the
     * file, even though your code "closed" it.
     * <p>
     * It's limited to 2 GB. ByteBuffer uses int positions, so a single mapping can't exceed Integer.MAX_VALUE
     * bytes. For bigger files you have to map several chunks and stitch them together.
     * <p>
     * There are no lifetime checks. Nothing tracks whether a mapping is still valid. You can't tell when it's
     * actually gone, and if the file shrinks underneath it, an access can crash with an InternalError.
     *
     *
     */

    private static String memoryMapping() {

        try (RandomAccessFile raf = new RandomAccessFile(FILE, "r")) {

            FileChannel channel = raf.getChannel();
            MappedByteBuffer buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size());

            byte[] data = new byte[buffer.remaining()];

            buffer.get(data);

            return new String(data, StandardCharsets.UTF_8);

        } catch (IOException e) {
            System.out.print("Failed to load file");
        }
        return null;
    }

    private static String memoryMappingWithArena() {

        try (FileChannel channel = FileChannel.open(Path.of(FILE), StandardOpenOption.READ);
             Arena arena = Arena.ofConfined()) {

            MemorySegment segment = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size(), arena);

            byte[] data = segment.toArray(ValueLayout.JAVA_BYTE);

            return new String(data, StandardCharsets.UTF_8);

        } catch (IOException e) {
            System.out.print("Failed to load file");
        }
        return null;
    }
}


