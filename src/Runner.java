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

    private static byte[] loadUsingFileInputStream() {
        try (FileInputStream fis = new FileInputStream(FILE)) {
            return fis.readAllBytes();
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

    private static byte[] memoryMapping() {

        try (RandomAccessFile raf = new RandomAccessFile(FILE, "r")) {

            FileChannel channel = raf.getChannel();
            MappedByteBuffer buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size());

            byte[] data = new byte[buffer.remaining()];

            buffer.get(data);

            return data;

        } catch (IOException e) {
            System.out.print("Failed to load file");
        }
        return null;
    }

    private static byte[] memoryMappingWithArena() {

        try (FileChannel channel = FileChannel.open(Path.of(FILE), StandardOpenOption.READ);
             Arena arena = Arena.ofConfined()) {

            MemorySegment segment = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size(), arena);

            return segment.toArray(ValueLayout.JAVA_BYTE);

        } catch (IOException e) {
            System.out.print("Failed to load file");
        }
        return null;
    }
}


//kernel or system calls are to access hardware other than ram. cpu can directly access ram

//  fis.read(buf)
//     └─► system call: read(fd, buf, n)
//kernel: copy n bytes  page cache ──► your buf
//     ◄── return
//now reading buf[i] = normal RAM access, no system call

//
//                            │            Data reaches your program by            │     System calls for a 1 GB file     │               Copies                │
//        ├────────────────────────────┼────────────────────────────────────────────────────┼──────────────────────────────────────┼─────────────────────────────────────┤
//        │ fis.read() byte by byte    │ asking every time                                  │ ~1 billion                           │ page cache → your byte              │
//        ├────────────────────────────┼────────────────────────────────────────────────────┼──────────────────────────────────────┼─────────────────────────────────────┤
//        │ BufferedInputStream (8 KB) │ asking per refill                                  │ ~131,000                             │ page cache → buffer                 │
//        ├────────────────────────────┼────────────────────────────────────────────────────┼──────────────────────────────────────┼─────────────────────────────────────┤
//        │ readAllBytes()             │ asking once, huge                                  │ ~2                                   │ page cache → native buffer → byte[] │
//        ├────────────────────────────┼────────────────────────────────────────────────────┼──────────────────────────────────────┼─────────────────────────────────────┤
//        │ mmap                       │ kernel maps the page cache into your address space │ 1 (mmap) + page faults once per page │ none until you copy it yourself



//⏺ mmap needs system calls only when the mapping is set up, changed or torn down. Reading the data never needs one.
//
//Then  │ System call │                     Java code                     │
//  ├───────┼─────────────┼───────────────────────────────────────────────────┤
//  │ Start │ open        │ new RandomAccessFile(...) / FileChannel.open(...) │
//  ├───────┼─────────────┼───────────────────────────────────────────────────┤
//  │ Start │ fstat64     │ channel.size(): how big is the file?              │
//  ├───────┼─────────────┼───────────────────────────────────────────────────┤
//  │ Start │ mmap        │ channel.map(...): hand out the "key" to the pages │
//  ├───────┼─────────────┼───────────────────────────────────────────────────┤
//  │ End   │ close       │ end of try: closes the file descriptor            │
//  ├───────┼─────────────┼───────────────────────────────────────────────────┤
//  │ End   │ munmap      │ removes the mapping (see below)

//
//Not system calls, but they still enter the kernel
//
//  ┌────────────┬───────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────┐
//          │   Event    │                                                           When                                                            │
//        ├────────────┼───────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────┤
//        │ Page fault │ The first touch of each 16 KB page. The kernel fills in the page table entry, reading from disk if the page isn't cached. │
//        └────────────┴───────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────┘
//
//That's the 66,560 PAGE_IN_FILE events in your cold-cache trace. After the first touch, that page is pure hardware access.