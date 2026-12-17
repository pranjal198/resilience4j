/*
 * Copyright 2026 Yevhenii Voievodin
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *        http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.resilience4j.micrometer.tagged;

import io.github.resilience4j.retry.MaxRetriesExceededException;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static io.github.resilience4j.micrometer.tagged.MetricsTestHelper.findMeterByKindAndNameTags;
import static io.github.resilience4j.micrometer.tagged.RetryMetricNames.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

class TaggedRetryMetricsTest {

    private MeterRegistry meterRegistry;
    private Retry retry;
    private RetryRegistry retryRegistry;
    private TaggedRetryMetrics taggedRetryMetrics;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        retryRegistry = RetryRegistry.ofDefaults();

        retry = retryRegistry.retry("backendA");
        // record some basic stats
        retry.executeRunnable(() -> {
        });

        taggedRetryMetrics = TaggedRetryMetrics.ofRetryRegistry(retryRegistry);
        taggedRetryMetrics.bindTo(meterRegistry);
    }

    @Test
    void shouldAddMetricsForANewlyCreatedRetry() {
        Retry newRetry = retryRegistry.retry("backendB");

        assertThat(taggedRetryMetrics.meterIdMap).containsKeys("backendA", "backendB");
        assertThat(taggedRetryMetrics.meterIdMap.get("backendA")).hasSize(7);
        assertThat(taggedRetryMetrics.meterIdMap.get("backendB")).hasSize(7);

        List<Meter> meters = meterRegistry.getMeters();
        assertThat(meters).hasSize(14);

        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();

        Optional<FunctionCounter> successfulWithoutRetry = findMeterByKindAndNameTags(counters,
            "successful_without_retry", newRetry.getName());
        assertThat(successfulWithoutRetry).isPresent();
        assertThat(successfulWithoutRetry.get().count())
            .isEqualTo(newRetry.getMetrics().getNumberOfSuccessfulCallsWithoutRetryAttempt());
    }

    @Test
    void shouldAddCustomTags() {
        retryRegistry.retry("backendF", Map.of("key1", "value1"));
        assertThat(taggedRetryMetrics.meterIdMap).containsKeys("backendA", "backendF");
        assertThat(taggedRetryMetrics.meterIdMap.get("backendA")).hasSize(7);
        assertThat(taggedRetryMetrics.meterIdMap.get("backendF")).hasSize(7);
        List<Meter> meters = meterRegistry.getMeters();
        assertThat(meters).hasSize(14);
        assertThat(meterRegistry.get(DEFAULT_RETRY_CALLS).tag("key1", "value1")).isNotNull();

    }

    @Test
    void shouldRemovedMetricsForRemovedRetry() {
        List<Meter> meters = meterRegistry.getMeters();
        assertThat(meters).hasSize(7);

        assertThat(taggedRetryMetrics.meterIdMap).containsKeys("backendA");
        retryRegistry.remove("backendA");

        assertThat(taggedRetryMetrics.meterIdMap).isEmpty();

        meters = meterRegistry.getMeters();
        assertThat(meters).isEmpty();
    }

    @Test
    void shouldReplaceMetrics() {
        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();
        Optional<FunctionCounter> successfulWithoutRetry = findMeterByKindAndNameTags(counters,
            "successful_without_retry", retry.getName());
        assertThat(successfulWithoutRetry).isPresent();
        assertThat(successfulWithoutRetry.get().count())
            .isEqualTo(retry.getMetrics().getNumberOfSuccessfulCallsWithoutRetryAttempt());

        Retry newRetry = Retry.of(retry.getName(), RetryConfig.custom().maxAttempts(1).build());

        retryRegistry.replace(retry.getName(), newRetry);

        counters = meterRegistry.get(DEFAULT_RETRY_CALLS).functionCounters();
        successfulWithoutRetry = findMeterByKindAndNameTags(counters, "successful_without_retry",
            newRetry.getName());
        assertThat(successfulWithoutRetry).isPresent();
        assertThat(successfulWithoutRetry.get().count())
            .isEqualTo(newRetry.getMetrics().getNumberOfSuccessfulCallsWithoutRetryAttempt());
    }

    @Test
    void successfulWithoutRetryCallsGaugeReportsCorrespondingValue() {
        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();

        Optional<FunctionCounter> successfulWithoutRetry = findMeterByKindAndNameTags(counters,
            "successful_without_retry", retry.getName());
        assertThat(successfulWithoutRetry).isPresent();
        assertThat(successfulWithoutRetry.get().count())
            .isEqualTo(retry.getMetrics().getNumberOfSuccessfulCallsWithoutRetryAttempt());
    }

    @Test
    void successfulWithRetryCallsGaugeReportsCorrespondingValue() {
        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();

        Optional<FunctionCounter> successfulWithRetry = findMeterByKindAndNameTags(counters,
            "successful_with_retry", retry.getName());
        assertThat(successfulWithRetry).isPresent();
        assertThat(successfulWithRetry.get().count())
            .isEqualTo(retry.getMetrics().getNumberOfSuccessfulCallsWithRetryAttempt());
    }

    @Test
    void failedWithoutRetryCallsGaugeReportsCorrespondingValue() {
        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();

        Optional<FunctionCounter> failedWithoutRetry = findMeterByKindAndNameTags(counters,
            "failed_without_retry", retry.getName());
        assertThat(failedWithoutRetry).isPresent();
        assertThat(failedWithoutRetry.get().count())
            .isEqualTo(retry.getMetrics().getNumberOfFailedCallsWithoutRetryAttempt());
    }

    @Test
    void failedWithRetryCallsGaugeReportsCorrespondingValue() {
        Collection<FunctionCounter> counters = meterRegistry.get(DEFAULT_RETRY_CALLS)
            .functionCounters();

        Optional<FunctionCounter> failedWithRetry = findMeterByKindAndNameTags(counters,
            "failed_with_retry", retry.getName());
        assertThat(failedWithRetry).isPresent();
        assertThat(failedWithRetry.get().count())
            .isEqualTo(retry.getMetrics().getNumberOfFailedCallsWithRetryAttempt());
    }

    @Test
    void metricsAreRegisteredWithCustomNames() {
        MeterRegistry meterRegistry = new SimpleMeterRegistry();
        RetryRegistry retryRegistry = RetryRegistry.ofDefaults();
        Retry retry = retryRegistry.retry("backendA");
        TaggedRetryMetrics.ofRetryRegistry(
            RetryMetricNames.custom()
                .callsMetricName("custom_calls")
                .waitDurationMetricName("custom_wait_duration")
                .attemptsMetricName("custom_attempts")
                .errorsMetricName("custom_errors")
                .build(),
            retryRegistry
        ).bindTo(meterRegistry);
        // error counters are registered when the first error occurs
        retry.asyncContext().onError(new IOException());

        Set<String> metricNames = meterRegistry.getMeters()
            .stream()
            .map(Meter::getId)
            .map(Meter.Id::getName)
            .collect(Collectors.toSet());

        assertThat(metricNames).containsExactlyInAnyOrder(
            "custom_calls", "custom_wait_duration", "custom_attempts", "custom_errors");
    }

    @Test
    void shouldRecordWaitDurationOfEachRetry() {
        Retry retry = retryRegistry.retry("backendB", RetryConfig.custom()
            .maxAttempts(3)
            .intervalFunction(attempt -> attempt * 10L)
            .build());

        assertThatThrownBy(() -> retry.executeCallable(() -> {
            throw new IOException();
        })).isInstanceOf(IOException.class);

        Timer waitDuration = meterRegistry.get(DEFAULT_RETRY_WAIT_DURATION)
            .tag(TagNames.NAME, "backendB").timer();
        assertThat(waitDuration.count()).isEqualTo(2);
        assertThat(waitDuration.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(30);
        assertThat(waitDuration.max(TimeUnit.MILLISECONDS)).isEqualTo(20);
    }

    @Test
    void shouldNotRecordWaitDurationOrErrorsWithoutFailure() {
        assertThat(meterRegistry.get(DEFAULT_RETRY_WAIT_DURATION).timer().count()).isZero();
        assertThat(meterRegistry.find(DEFAULT_RETRY_ERRORS).counters()).isEmpty();
    }

    @Test
    void shouldRecordAttemptsAndErrorTypesOfSuccessfulRetry() throws Exception {
        Retry retry = retryRegistry.retry("backendB", configWithMaxAttempts(3).build());
        AtomicInteger attempts = new AtomicInteger();

        retry.executeCallable(() -> switch (attempts.incrementAndGet()) {
            case 1 -> throw new IOException();
            case 2 -> throw new IllegalStateException();
            default -> "success";
        });

        assertThat(attemptsSummary("backendB", "successful").count()).isEqualTo(1);
        assertThat(attemptsSummary("backendB", "successful").totalAmount()).isEqualTo(3);
        assertThat(attemptsSummary("backendB", "failed").count()).isZero();
        assertThat(errorCounts("backendB")).containsOnly(
            entry("retried:IOException", 1.0),
            entry("retried:IllegalStateException", 1.0));
    }

    @Test
    void shouldRecordErrorTypeOfEveryAttemptWhenRetriesAreExhausted() {
        Retry retry = retryRegistry.retry("backendB", configWithMaxAttempts(3).build());

        assertThatThrownBy(() -> retry.executeCallable(() -> {
            throw new IOException();
        })).isInstanceOf(IOException.class);

        assertThat(attemptsSummary("backendB", "failed").count()).isEqualTo(1);
        assertThat(attemptsSummary("backendB", "failed").totalAmount()).isEqualTo(3);
        assertThat(errorCounts("backendB")).containsOnly(
            entry("retried:IOException", 2.0),
            entry("failed:IOException", 1.0));
    }

    @Test
    void shouldRecordTypeOfIgnoredError() {
        Retry retry = retryRegistry.retry("backendB", configWithMaxAttempts(3)
            .ignoreExceptions(IllegalArgumentException.class)
            .build());

        assertThatThrownBy(() -> retry.executeRunnable(() -> {
            throw new IllegalArgumentException();
        })).isInstanceOf(IllegalArgumentException.class);

        assertThat(errorCounts("backendB")).containsOnly(
            entry("ignored:IllegalArgumentException", 1.0));
    }

    @Test
    void shouldRecordRejectedResults() {
        Retry retry = retryRegistry.retry("backendB", configWithMaxAttempts(3)
            .retryOnResult("rejected"::equals)
            .build());

        assertThat(retry.executeSupplier(() -> "rejected")).isEqualTo("rejected");

        assertThat(attemptsSummary("backendB", "failed").totalAmount()).isEqualTo(3);
        assertThat(errorCounts("backendB")).containsOnly(
            entry("retried:rejected_result", 2.0),
            entry("failed:rejected_result", 1.0));
    }

    @Test
    void shouldCountExhaustedCallOnceWhenFailAfterMaxAttemptsIsEnabled() {
        Retry retry = retryRegistry.retry("backendB", configWithMaxAttempts(3)
            .retryOnResult("rejected"::equals)
            .failAfterMaxAttempts(true)
            .build());

        assertThatThrownBy(() -> retry.executeSupplier(() -> "rejected"))
            .isInstanceOf(MaxRetriesExceededException.class);

        assertThat(attemptsSummary("backendB", "failed").count()).isEqualTo(1);
        assertThat(attemptsSummary("backendB", "failed").totalAmount()).isEqualTo(3);
        assertThat(errorCounts("backendB")).containsOnly(
            entry("retried:rejected_result", 2.0),
            entry("failed:rejected_result", 1.0));
    }

    @Test
    void shouldRecordCauseOfCompletionExceptionForCompletionStage() {
        Retry retry = retryRegistry.retry("backendB", configWithMaxAttempts(2).build());
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            CompletableFuture<String> result = retry.<String>executeCompletionStage(scheduler,
                () -> CompletableFuture.failedFuture(new CompletionException(new IOException())))
                .toCompletableFuture();

            assertThatThrownBy(() -> result.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
        } finally {
            scheduler.shutdownNow();
        }

        assertThat(errorCounts("backendB")).containsOnly(
            entry("retried:IOException", 1.0),
            entry("failed:IOException", 1.0));
    }

    @Test
    void shouldUseClassNameForAnonymousErrorTypes() {
        Retry retry = retryRegistry.retry("backendB", configWithMaxAttempts(1).build());
        RuntimeException anonymous = new RuntimeException() {
        };

        assertThatThrownBy(() -> retry.executeRunnable(() -> {
            throw anonymous;
        })).isSameAs(anonymous);

        assertThat(errorCounts("backendB")).containsOnly(
            entry("failed:" + anonymous.getClass().getName(), 1.0));
    }

    @Test
    void shouldAddCustomTagsToTimingAndErrorMetrics() {
        Retry retry = retryRegistry.retry("backendB", configWithMaxAttempts(2).build(),
            Map.of("key1", "value1"));

        retry.asyncContext().onError(new IOException());

        assertThat(meterRegistry.get(DEFAULT_RETRY_WAIT_DURATION).tag("key1", "value1").timer()
            .count()).isEqualTo(1);
        assertThat(meterRegistry.get(DEFAULT_RETRY_ATTEMPTS).tag("key1", "value1").summaries())
            .hasSize(2);
        assertThat(meterRegistry.get(DEFAULT_RETRY_ERRORS).tag("key1", "value1").counter()
            .count()).isEqualTo(1);
    }

    @Test
    void shouldNotRegisterErrorMetricsAgainAfterRetryIsRemoved() {
        retry.asyncContext().onError(new IOException());
        assertThat(errorCounts("backendA")).containsOnly(entry("retried:IOException", 1.0));

        retryRegistry.remove("backendA");
        assertThat(meterRegistry.getMeters()).isEmpty();

        retry.asyncContext().onError(new IOException());
        assertThat(meterRegistry.getMeters()).isEmpty();
    }

    @Test
    void shouldOnlyRecordErrorsOfTheReplacingRetry() {
        retry.asyncContext().onError(new IOException());
        Retry newRetry = Retry.ofDefaults("backendA");
        retryRegistry.replace("backendA", newRetry);

        retry.asyncContext().onError(new IOException());
        newRetry.asyncContext().onError(new IllegalStateException());

        assertThat(errorCounts("backendA")).containsOnly(
            entry("retried:IllegalStateException", 1.0));
    }

    @Test
    void shouldRecordErrorsInEveryBoundMeterRegistry() {
        MeterRegistry secondMeterRegistry = new SimpleMeterRegistry();
        taggedRetryMetrics.bindTo(secondMeterRegistry);

        retry.asyncContext().onError(new IOException());

        assertThat(meterRegistry.get(DEFAULT_RETRY_ERRORS).counter().count()).isEqualTo(1);
        assertThat(secondMeterRegistry.get(DEFAULT_RETRY_ERRORS).counter().count()).isEqualTo(1);
    }

    private static RetryConfig.Builder<Object> configWithMaxAttempts(int maxAttempts) {
        return RetryConfig.custom().maxAttempts(maxAttempts).waitDuration(Duration.ofMillis(1));
    }

    private DistributionSummary attemptsSummary(String name, String kind) {
        return meterRegistry.get(DEFAULT_RETRY_ATTEMPTS)
            .tag(TagNames.NAME, name).tag(TagNames.KIND, kind).summary();
    }

    private Map<String, Double> errorCounts(String name) {
        return meterRegistry.find(DEFAULT_RETRY_ERRORS).tag(TagNames.NAME, name).counters().stream()
            .collect(Collectors.toMap(
                counter -> counter.getId().getTag(TagNames.KIND) + ":"
                    + counter.getId().getTag(TagNames.ERROR_TYPE),
                Counter::count));
    }
}
