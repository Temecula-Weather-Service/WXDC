import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;

final class FrameLoader {

    private final int threads;
    private final Set<Integer> busy = new HashSet<>();
    private ExecutorService pool;
    private IntPredicate done;
    private IntConsumer load;
    private int count, window, position, queued;

    FrameLoader(int threads) { this.threads = threads; }

    synchronized void start(int count, int window, int position, IntPredicate done, IntConsumer load) {
        stop();
        this.count = count;
        this.window = Math.min(window, count);
        this.position = position;
        this.done = done;
        this.load = load;
        pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "frame-loader");
            t.setDaemon(true);
            return t;
        });
        wake();
    }

    synchronized void moveTo(int frame) {
        position = frame;
        wake();
    }

    synchronized void stop() {
        if (pool != null) pool.shutdownNow();
        pool = null;
        busy.clear();
        queued = 0;
    }

    private void wake() {
        if (pool == null) return;
        int launching = busy.size() + queued;
        if (launching >= threads || candidatesLocked().length == 0) return;
        ExecutorService mine = pool;
        for (int i = launching; i < threads; i++) {
            queued++;
            mine.execute(() -> {
                synchronized (FrameLoader.this) { if (queued > 0) queued--; }
                work(mine);
            });
        }
    }

    private int[] candidatesLocked() {
        int[] out = new int[window];
        int m = 0;
        for (int k = 0; k < window; k++) {
            int i = (position + k) % count;
            if (!busy.contains(i)) out[m++] = i;
        }
        return m == out.length ? out : Arrays.copyOf(out, m);
    }

    private int claim(ExecutorService mine, IntPredicate predicate) {
        while (true) {
            int[] candidates;
            synchronized (this) {
                if (mine != pool) return -1;
                candidates = candidatesLocked();
            }
            if (candidates.length == 0) return -1;
            int pick = -1;
            for (int c : candidates) {
                if (!predicate.test(c)) { pick = c; break; }
            }
            if (pick < 0) return -1;
            synchronized (this) {
                if (mine != pool) return -1;
                if (busy.contains(pick)) continue;
                busy.add(pick);
                return pick;
            }
        }
    }

    private void work(ExecutorService mine) {
        while (true) {
            IntPredicate predicate;
            IntConsumer job;
            synchronized (this) {
                if (mine != pool) return;
                predicate = done;
                job = load;
            }
            int frame = claim(mine, predicate);
            if (frame < 0) return;
            try {
                job.accept(frame);
            } finally {
                synchronized (this) {
                    if (mine == pool) busy.remove(frame);
                }
            }
        }
    }
}
