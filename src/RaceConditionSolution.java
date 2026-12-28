import java.util.concurrent.atomic.AtomicLong;

// Same comparison as RaceCondition, but every iteration does a small piece of work (work) that the JIT
// can't collapse into a single addition. All examples do identical work and should print the same result.
public class RaceConditionSolution {

    private static final int THREAD_COUNT = 10;
    private static final int ITERATIONS_PER_THREAD = 10_000_000;

    static long total = 0;

    static void main(String[] args) {
        RaceCondition.bench("Atomic", RaceConditionSolution::atomicTotal);
//        RaceCondition.bench("Synchronized", RaceConditionSolution::synchronizedTotal);
//        RaceCondition.bench("No shared data", RaceConditionSolution::noSharedData);
    }

    // A small piece of real work: the square root of j, rounded down. The JIT has no shortcut for
    // the sum of these, so each value must be computed.
    private static long work(long j) {
        return (long) Math.sqrt(j);
    }

    // Shared atomic. Every thread updates the same value on every iteration.
    static long atomicTotal() throws InterruptedException {
        Thread[] threads = new Thread[THREAD_COUNT];
        AtomicLong atomic = new AtomicLong(0);

        for (int threadId = 0; threadId < THREAD_COUNT; threadId++) {
            Thread t = new Thread(() -> {
                for (int j = 0; j < ITERATIONS_PER_THREAD; j++) {
                    atomic.addAndGet(work(j));
                }
            });
            threads[threadId] = t;
            t.start();
        }

        for (Thread thread : threads) {
            thread.join();
        }

        return atomic.get();
    }

    // Shared total behind a lock. The work is done outside the lock, only the addition is inside.
    static long synchronizedTotal() throws InterruptedException {
        total = 0;
        Thread[] threads = new Thread[THREAD_COUNT];

        for (int threadId = 0; threadId < THREAD_COUNT; threadId++) {
            Thread t = new Thread(() -> {
                for (int j = 0; j < ITERATIONS_PER_THREAD; j++) {
                    add(work(j));
                }
            });
            threads[threadId] = t;
            t.start();
        }

        for (Thread thread : threads) {
            thread.join();
        }

        return total;
    }

    private static synchronized void add(long value) {
        total += value;
    }

    // Nothing shared while looping. Each thread sums locally and writes its result once at the end.
    static long noSharedData() throws InterruptedException {
        Thread[] threads = new Thread[THREAD_COUNT];
        long[] totals = new long[THREAD_COUNT];

        for (int threadnum = 0; threadnum < THREAD_COUNT; threadnum++) {
            final int threadId = threadnum;
            Thread t = new Thread(() -> {
                long localTotal = 0;
                for (int j = 0; j < ITERATIONS_PER_THREAD; j++) {
                    localTotal += work(j);
                }
                totals[threadId] = localTotal;
            });
            threads[threadId] = t;
            t.start();
        }

        for (Thread thread : threads) {
            thread.join();
        }

        long sum = 0;
        for (long threadTotal : totals) {
            sum += threadTotal;
        }

        return sum;
    }
}

/**
┌────────────────┬──────────────────────┬───────────────────────┐
│    Example     │ 1 million per thread │ 10 million per thread │
├────────────────┼──────────────────────┼───────────────────────┤
│ Atomic         │ 232 ms               │ 2,221 ms              │
├────────────────┼──────────────────────┼───────────────────────┤
│ Synchronized   │ 53 ms                │ 507 ms                │
├────────────────┼──────────────────────┼───────────────────────┤
│ No shared data │ 1.0 ms               │ 6.9 ms                │

 */
