package com.metatrace.client;

import com.metatrace.client.engine.MetadataEngine;
import com.metatrace.client.model.ClientModels.RuleSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class BatchRunnerTest {
    @Test
    void parallelWorkersRespectLargeFileBarrierAndOrder() throws Exception {
        var running = new AtomicInteger();
        var peak = new AtomicInteger();
        var together = new CountDownLatch(2);
        var input = List.of(1, 2, 3, 4);
        var completed = new BatchRunner().run(input, 2, i -> i == 3, i -> {
            int active = running.incrementAndGet();
            peak.accumulateAndGet(active, Math::max);
            try {
                if (i <= 2) {
                    together.countDown();
                    assertTrue(together.await(5, TimeUnit.SECONDS));
                }
                if (i == 3) assertEquals(1, active);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            } finally {
                running.decrementAndGet();
            }
        }, (count, message) -> {});
        assertEquals(2, peak.get());
        assertEquals(input, completed);
    }

    @Test
    void pauseResumeAndCancelOnlyUnstartedWork() throws Exception {
        var runner = new BatchRunner();
        var drained = new CountDownLatch(1);
        var calls = new AtomicInteger();
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = pool.submit(() -> runner.run(List.of(1,2,3), 1, i -> false, i -> {
                calls.incrementAndGet();
                if (i == 1) runner.pause(true);
                if (i == 2) runner.cancel();
            }, (done, text) -> { if (text.contains("已暂停")) drained.countDown(); }));
            try {
                assertTrue(drained.await(5, TimeUnit.SECONDS));
                assertEquals(1, calls.get());
            } finally {
                runner.pause(false);
            }
            assertEquals(List.of(1,2), result.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void concurrentSameNameCopiesNeverOverwrite(@TempDir Path dir) throws Exception {
        Path doc = dir.resolve("same.docx");
        try (var zip = new ZipOutputStream(Files.newOutputStream(doc))) {
            for (String name : List.of("[Content_Types].xml","word/document.xml","docProps/core.xml")) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write("<props><creator>test</creator></props>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        var keep = Files.writeString(dir.resolve("same_clean.docx"), "existing");
        var rules = RuleSet.builtInDefault();
        var scan = MetadataEngine.scan(doc, rules);
        var outputs = ConcurrentHashMap.<Path>newKeySet();
        new BatchRunner().run(List.of(1,2,3,4), 4, i -> false, i -> {
            try {
                var copy = MetadataEngine.clean(scan, Set.of("author"), dir, rules);
                assertTrue(outputs.add(copy.outputPath()));
                assertTrue(copy.afterScan().entries().isEmpty());
            } catch (Exception e) { throw new AssertionError(e); }
        }, (count, message) -> {});
        assertEquals(4, outputs.size());
        assertEquals("existing", Files.readString(keep));
        assertEquals(scan.sha256(), MetadataEngine.sha256(doc));
    }
}
