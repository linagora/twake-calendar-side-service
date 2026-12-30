/********************************************************************
 *  As a subpart of Twake Mail, this file is edited by Linagora.    *
 *                                                                  *
 *  https://twake-mail.com/                                         *
 *  https://linagora.com                                            *
 *                                                                  *
 *  This file is subject to The Affero Gnu Public License           *
 *  version 3.                                                      *
 *                                                                  *
 *  https://www.gnu.org/licenses/agpl-3.0.en.html                   *
 ********************************************************************/

package com.linagora.calendar.benchmark;

import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.HdrHistogram.SynchronizedHistogram;

import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteQuery;
import com.linagora.calendar.storage.contactautocomplete.ContactAutocompleteService;

/** Runs an open-loop load against the Java service API without an HTTP wrapper. */
public final class DirectAutocompleteLoadRunner {
    private static final long HISTOGRAM_MAX_MICROS = Duration.ofMinutes(2).toNanos() / 1_000;

    public record Result(long attempted, long accepted, long successful, long errors, long dropped,
                         double achievedRequestsPerSecond, long p50Micros, long p95Micros, long p99Micros, long serviceP95Micros, long serviceP99Micros,
                         double meanSuggestions, long timedOut, double driverCpuCores, long arrivalLagP99Micros, long warmupErrors) {
    }

    public Result run(ContactAutocompleteService service,
                      ContactAutocompleteQuery query,
                      int requestsPerSecond,
                      Duration warmup,
                      Duration measurement,
                      int concurrency) throws InterruptedException {
        return run(service, List.of(query), requestsPerSecond, warmup, measurement, concurrency);
    }

    public Result run(ContactAutocompleteService service, List<ContactAutocompleteQuery> queries,
                      int requestsPerSecond, Duration warmup, Duration measurement, int concurrency) throws InterruptedException {
        if (queries.isEmpty()) {
            throw new IllegalArgumentException("Empty query mix");
        }
        if (requestsPerSecond <= 0 || warmup.isNegative() || measurement.isZero() || measurement.isNegative() || concurrency <= 0) {
            throw new IllegalArgumentException("Invalid load profile");
        }
        queries = List.copyOf(queries);
        Counters warmupCounters = new Counters(new SynchronizedHistogram(HISTOGRAM_MAX_MICROS, 3));
        runPhase(service, queries, requestsPerSecond, warmup, concurrency, warmupCounters);
        SynchronizedHistogram histogram = new SynchronizedHistogram(HISTOGRAM_MAX_MICROS, 3);
        Counters counters = new Counters(histogram);
        var bean = ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);
        long cpuStart = bean.getProcessCpuTime();
        long started = System.nanoTime();
        runPhase(service, queries, requestsPerSecond, measurement, concurrency, counters);
        double cores = (bean.getProcessCpuTime() - cpuStart) / (double) (System.nanoTime() - started);
        String histogramDirectory = System.getProperty("bench.histograms");
        if (histogramDirectory != null) {
            try {
                Path directory = Path.of(histogramDirectory);
                Files.createDirectories(directory);
                try (PrintStream serviceOut = new PrintStream(Files.newOutputStream(directory.resolve("service.hgrm")));
                     PrintStream scheduledOut = new PrintStream(Files.newOutputStream(directory.resolve("scheduled.hgrm")))) {
                    counters.serviceHistogram.outputPercentileDistribution(serviceOut, 1.0);
                    counters.histogram.outputPercentileDistribution(scheduledOut, 1.0);
                }
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Could not persist histogram", e);
            }
        }
        return counters.result(measurement, cores, warmupCounters.errors.get());
    }

    private void runPhase(ContactAutocompleteService service,
                          List<ContactAutocompleteQuery> queries,
                          int requestsPerSecond,
                          Duration duration,
                          int concurrency,
                          Counters counters) throws InterruptedException {
        long periodNanos = Math.max(1, TimeUnit.SECONDS.toNanos(1) / requestsPerSecond);
        int expectedArrivals = Math.toIntExact(Math.round(duration.toNanos() / 1_000_000_000d * requestsPerSecond));
        Semaphore permits = new Semaphore(concurrency);
        ExecutorService workers = Executors.newFixedThreadPool(concurrency);
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        CountDownLatch submissionsDone = new CountDownLatch(1);
        AtomicInteger inFlight = new AtomicInteger();
        AtomicLong attempted = new AtomicLong();
        long phaseStart = System.nanoTime();
        try {
            scheduler.scheduleAtFixedRate(() -> {
                long ordinal = attempted.getAndIncrement();
                if (ordinal >= expectedArrivals) {
                    return;
                }
                if (!permits.tryAcquire()) {
                    if (counters != null) {
                        counters.dropped.incrementAndGet();
                    }
                    return;
                }
                if (counters != null) {
                    counters.accepted.incrementAndGet();
                    inFlight.incrementAndGet();
                }
                workers.execute(() -> {
                    long started = System.nanoTime();
                    long scheduled = phaseStart + Math.round(ordinal * 1_000_000_000d / requestsPerSecond);
                    counters.arrivalLag.recordValue(Math.max(1, (started - scheduled) / 1_000));
                    try {
                        List<?> ignored = service.autocomplete(queries.get((int) (ordinal % queries.size()))).collectList().block(Duration.ofSeconds(10));
                        if (ignored == null) {
                            throw new IllegalStateException("autocomplete returned null");
                        }
                        if (counters != null) {
                            counters.successful.incrementAndGet();
                            counters.suggestions.addAndGet(ignored.size());
                            counters.serviceHistogram.recordValue(Math.max(1, (System.nanoTime() - started) / 1_000));
                            counters.record(System.nanoTime() - scheduled);
                        }
                    } catch (Exception error) {
                        if (counters != null) {
                            counters.errors.incrementAndGet();
                            if (error.getCause() instanceof java.util.concurrent.TimeoutException || error.getMessage() != null && error.getMessage().contains("Timeout")) {
                                counters.timedOut.incrementAndGet();
                            }
                        }
                    } finally {
                        permits.release();
                        if (counters != null) {
                            inFlight.decrementAndGet();
                        }
                    }
                });
            }, 0, periodNanos, TimeUnit.NANOSECONDS);
            scheduler.schedule(submissionsDone::countDown, duration.toNanos(), TimeUnit.NANOSECONDS);
            if (!submissionsDone.await(duration.toNanos() + TimeUnit.SECONDS.toNanos(5), TimeUnit.NANOSECONDS)) {
                throw new IllegalStateException("Arrival scheduler stalled");
            }
            scheduler.shutdownNow();
            scheduler.awaitTermination(5, TimeUnit.SECONDS);
            workers.shutdown();
            if (!workers.awaitTermination(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Operations did not drain");
            }
            if (counters != null && inFlight.get() != 0) {
                throw new IllegalStateException("Load phase ended with in-flight operations: " + inFlight.get());
            }
        } finally {
            scheduler.shutdownNow();
            workers.shutdownNow();
        }
    }

    private static final class Counters {
        private final SynchronizedHistogram histogram;
        private final SynchronizedHistogram serviceHistogram = new SynchronizedHistogram(HISTOGRAM_MAX_MICROS, 3);
        private final SynchronizedHistogram arrivalLag = new SynchronizedHistogram(HISTOGRAM_MAX_MICROS, 3);
        private final AtomicLong timedOut = new AtomicLong();
        private final AtomicLong suggestions = new AtomicLong();
        private final AtomicLong accepted = new AtomicLong();
        private final AtomicLong successful = new AtomicLong();
        private final AtomicLong errors = new AtomicLong();
        private final AtomicLong dropped = new AtomicLong();

        private Counters(SynchronizedHistogram histogram) {
            this.histogram = histogram;
        }

        private void record(long nanos) {
            histogram.recordValue(Math.max(1, Math.min(HISTOGRAM_MAX_MICROS, nanos / 1_000)));
        }

        private Result result(Duration duration, double cores, long warmupErrors) {
            return new Result(accepted.get() + dropped.get(), accepted.get(), successful.get(), errors.get(), dropped.get(),
                successful.get() / (double) duration.toNanos() * 1_000_000_000d,
                percentile(50), percentile(95), percentile(99),
                serviceHistogram.getValueAtPercentile(95), serviceHistogram.getValueAtPercentile(99),
                successful.get() == 0 ? 0 : suggestions.get() / (double) successful.get(),
                timedOut.get(), cores, arrivalLag.getValueAtPercentile(99), warmupErrors);
        }

        private long percentile(double percentile) {
            return successful.get() == 0 ? 0 : histogram.getValueAtPercentile(percentile);
        }
    }
}
