import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

public class RaceCondition {

    private static final int THREAD_COUNT = 10;
    private static final int INCREMENTS_PER_THREAD = 10_000_000;

    private static final int NUM_OF_WARMS = 5;
    private static final int RUNS = 7;

    static int counter = 0;

    // Results are written here so the JIT can't discard the work as unused.
    static volatile long sink;

    @FunctionalInterface
    interface Task {
        long run() throws InterruptedException;
    }

    public static void main(String[] args) throws InterruptedException {
//        int count = raceCondition();
//        System.out.println("The count is %s".formatted(count));

//        bench("Atomic counter", RaceCondition::atomicCounter);
//
//        bench("synchronized keyword", RaceCondition::synchronizedCounter);
//
        bench("No shared data", RaceCondition::noSharedData);
    }

    // Warms up the task, then times several runs and prints the median.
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
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // Shared data structure. counter++ is not atomic, so updates from different threads can get lost.
    static int raceCondition() throws InterruptedException {
        counter = 0;
        Thread[] threads = new Thread[THREAD_COUNT];

        for (int threadId = 0; threadId < THREAD_COUNT; threadId++) {
            Thread t = new Thread(() -> {
                for (int j = 0; j < INCREMENTS_PER_THREAD; j++) {
                    counter++;
                }
            });
            threads[threadId] = t;
            t.start();
        }

        for (Thread thread : threads) {
            thread.join();
        }

        return counter;
    }

    // Same shared counter as raceCondition, but only one thread at a time can hold the lock and increment it.
    // The total is correct, but the other threads have to wait for the lock.
    static int synchronizedCounter() throws InterruptedException {
        counter = 0;
        Thread[] threads = new Thread[THREAD_COUNT];

        for (int threadId = 0; threadId < THREAD_COUNT; threadId++) {
            Thread t = new Thread(() -> {
                for (int j = 0; j < INCREMENTS_PER_THREAD; j++) {
                    increment();
                }
            });
            threads[threadId] = t;
            t.start();
        }

        for (Thread thread : threads) {
            thread.join();
        }

        return counter;
    }

    // static synchronized locks on SharedData.class, so all threads share one lock.
    private static synchronized void increment() {
        counter++;
    }

    // Shared atomic. The total is correct, but all copies in caches across different cpus need to be in sync,
    // causing slowness. While one is accessing, the others have to wait, so there is contention as well.
    static int atomicCounter() throws InterruptedException {
        Thread[] threads = new Thread[THREAD_COUNT];
        AtomicInteger ai = new AtomicInteger(0);

        for (int threadId = 0; threadId < THREAD_COUNT; threadId++) {
            Thread t = new Thread(() -> {
                for (int j = 0; j < INCREMENTS_PER_THREAD; j++) {
                    ai.incrementAndGet();
                }
            });
            threads[threadId] = t;
            t.start();
        }

        for (Thread thread : threads) {
            thread.join();
        }

        return ai.get();
    }

    // No shared approach to parallelism. Each thread counts locally and writes its result once at the end.
    static int noSharedData() throws InterruptedException {
        Thread[] threads = new Thread[THREAD_COUNT];
        int[] counters = new int[THREAD_COUNT];

        for (int threadnum = 0; threadnum < THREAD_COUNT; threadnum++) {
            final int threadId = threadnum;
            Thread t = new Thread(() -> {
                int localCounter = 0;
                for (int j = 0; j < INCREMENTS_PER_THREAD; j++) {
                    localCounter++;
                }
                counters[threadId] = localCounter;
            });
            threads[threadId] = t;
            t.start();
        }

        for (Thread thread : threads) {
            thread.join();
        }

        int total = 0;
        for (int count : counters) {
            total += count;
        }

        return total;
    }
}
