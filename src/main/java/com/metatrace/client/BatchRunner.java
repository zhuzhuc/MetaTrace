package com.metatrace.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** One coordinator per UI job; never queue more jobs than there are workers. */
final class BatchRunner {
    private volatile boolean cancelled;
    private volatile boolean paused;

    static int defaultLimit() {
        Runtime rt = Runtime.getRuntime();
        int cpu = Math.max(1, rt.availableProcessors() - 1);
        int heap = Math.max(1, (int) (rt.maxMemory() / (256L << 20)));
        return Math.min(Math.min(cpu, heap), Math.clamp(Integer.getInteger("metatrace.workers", 4), 1, 4));
    }

    synchronized void cancel() {
        cancelled = true;
        notifyAll();
    }

    synchronized void pause(boolean value) {
        paused = value;
        notifyAll();
    }

    private synchronized void awaitResume() throws InterruptedException {
        while (paused && !cancelled) wait();
    }

    <T> List<T> run(List<T> items, int limit, Predicate<T> large, Consumer<T> work,
                    BiConsumer<Integer, String> progress) throws Exception {
        if (items.isEmpty()) return List.of();
        int workers = Math.min(items.size(), Math.clamp(limit, 1, 4));
        int next = 0, active = 0, done = 0;
        long start = System.nanoTime();
        boolean exclusive = false;
        try (var pool = Executors.newFixedThreadPool(workers)) {
            var results = new ExecutorCompletionService<Void>(pool);
            while (active > 0 || next < items.size()) {
                if (active == 0) awaitResume();
                while (!cancelled && !paused && !exclusive && active < workers && next < items.size()) {
                    T item = items.get(next);
                    boolean heavy = large.test(item);
                    if (heavy && active > 0) break;
                    exclusive = heavy;
                    results.submit(() -> { work.accept(item); return null; });
                    next++;
                    active++;
                }
                if (active == 0) {
                    if (cancelled) break;
                    continue;
                }
                String status = done + "/" + items.size() + " · 并发 " + active;
                if (done > 0) {
                    double rate = done * 1e9 / Math.max(1, System.nanoTime() - start);
                    status += String.format(Locale.ROOT, "%n%.1f 个/秒 · 约剩 %d 秒",
                        rate, Math.round((items.size() - done) / rate));
                }
                progress.accept(done, status);
                results.take().get();
                active--;
                done++;
                if (active == 0) exclusive = false;
                if (active == 0 && (paused || cancelled || next == items.size())) {
                    progress.accept(done, done + "/" + items.size() + (paused ? " · 已暂停" : ""));
                }
            }
        }
        // Only submitted jobs were completed. Keep input order for summary grouping.
        return new ArrayList<>(items.subList(0, next));
    }
}
