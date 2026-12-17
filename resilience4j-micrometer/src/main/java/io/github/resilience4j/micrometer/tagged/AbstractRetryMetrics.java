/*
 * Copyright 2019 Ingyu Hwang, Mahmoud Romeh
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

import io.github.resilience4j.core.lang.Nullable;
import io.github.resilience4j.retry.MaxRetriesExceeded;
import io.github.resilience4j.retry.MaxRetriesExceededException;
import io.github.resilience4j.retry.Retry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import static java.util.Objects.requireNonNull;

abstract class AbstractRetryMetrics extends AbstractMetrics {

    private static final String KIND_SUCCESSFUL = "successful";
    private static final String KIND_FAILED = "failed";
    private static final String KIND_RETRIED = "retried";
    private static final String KIND_IGNORED = "ignored";
    private static final String REJECTED_RESULT = "rejected_result";

    protected final RetryMetricNames names;

    /**
     * Error counters are created when an error type is first seen, so they are tracked separately
     * from the meters which are registered up front.
     */
    private final ConcurrentMap<ErrorMetersKey, Set<Meter.Id>> errorMeterIds = new ConcurrentHashMap<>();

    protected AbstractRetryMetrics(RetryMetricNames names) {
        this.names = requireNonNull(names);
    }

    protected void addMetrics(MeterRegistry meterRegistry, Retry retry) {
        List<Tag> customTags = mapToTagsList(retry.getTags());
        registerMetrics(meterRegistry, retry, customTags);
    }

    private void registerMetrics(MeterRegistry meterRegistry, Retry retry, List<Tag> customTags) {
        // Remove previous meters before register
        removeMetrics(meterRegistry, retry.getName());

        Set<Meter.Id> idSet = new HashSet<>();
        idSet.add(FunctionCounter.builder(names.getCallsMetricName(), retry,
            rt -> rt.getMetrics().getNumberOfSuccessfulCallsWithoutRetryAttempt())
            .description("The number of successful calls without a retry attempt")
            .tag(TagNames.NAME, retry.getName())
            .tag(TagNames.KIND, "successful_without_retry")
            .tags(customTags)
            .register(meterRegistry).getId());
        idSet.add(FunctionCounter.builder(names.getCallsMetricName(), retry,
            rt -> rt.getMetrics().getNumberOfSuccessfulCallsWithRetryAttempt())
            .description("The number of successful calls after a retry attempt")
            .tag(TagNames.NAME, retry.getName())
            .tag(TagNames.KIND, "successful_with_retry")
            .tags(customTags)
            .register(meterRegistry).getId());
        idSet.add(FunctionCounter.builder(names.getCallsMetricName(), retry,
            rt -> rt.getMetrics().getNumberOfFailedCallsWithoutRetryAttempt())
            .description("The number of failed calls without a retry attempt")
            .tag(TagNames.NAME, retry.getName())
            .tag(TagNames.KIND, "failed_without_retry")
            .tags(customTags)
            .register(meterRegistry).getId());
        idSet.add(FunctionCounter.builder(names.getCallsMetricName(), retry,
            rt -> rt.getMetrics().getNumberOfFailedCallsWithRetryAttempt())
            .description("The number of failed calls after a retry attempt")
            .tag(TagNames.NAME, retry.getName())
            .tag(TagNames.KIND, "failed_with_retry")
            .tags(customTags)
            .register(meterRegistry).getId());

        Timer waitDuration = Timer.builder(names.getWaitDurationMetricName())
            .description("The time waited before a retry attempt")
            .tag(TagNames.NAME, retry.getName())
            .tags(customTags)
            .register(meterRegistry);
        DistributionSummary successfulAttempts = registerAttempts(meterRegistry, retry, customTags,
            KIND_SUCCESSFUL);
        DistributionSummary failedAttempts = registerAttempts(meterRegistry, retry, customTags,
            KIND_FAILED);
        idSet.add(waitDuration.getId());
        idSet.add(successfulAttempts.getId());
        idSet.add(failedAttempts.getId());

        ErrorMetersKey errorMetersKey = new ErrorMetersKey(meterRegistry, retry.getName());
        Set<Meter.Id> errorIds = new HashSet<>();
        errorMeterIds.put(errorMetersKey, errorIds);

        retry.getEventPublisher()
            .onRetry(event -> {
                waitDuration.record(event.getWaitInterval());
                recordError(errorMetersKey, errorIds, customTags, KIND_RETRIED,
                    event.getLastThrowable());
            })
            // The event contains the number of failed attempts, without the successful one
            .onSuccess(event -> successfulAttempts.record(event.getNumberOfRetryAttempts() + 1.0))
            .onError(event -> {
                if (!isExhaustionOf(retry, event.getLastThrowable())) {
                    failedAttempts.record(event.getNumberOfRetryAttempts());
                    recordError(errorMetersKey, errorIds, customTags, KIND_FAILED,
                        event.getLastThrowable());
                }
            })
            .onIgnoredError(event -> {
                if (!isExhaustionOf(retry, event.getLastThrowable())) {
                    recordError(errorMetersKey, errorIds, customTags, KIND_IGNORED,
                        event.getLastThrowable());
                }
            });

        meterIdMap.put(retry.getName(), idSet);
    }

    @Override
    void removeMetrics(MeterRegistry registry, String name) {
        super.removeMetrics(registry, name);
        Set<Meter.Id> errorIds = errorMeterIds.remove(new ErrorMetersKey(registry, name));
        if (errorIds != null) {
            errorIds.forEach(registry::remove);
        }
    }

    private DistributionSummary registerAttempts(MeterRegistry meterRegistry, Retry retry,
                                                 List<Tag> customTags, String kind) {
        return DistributionSummary.builder(names.getAttemptsMetricName())
            .description("The number of attempts of calls which were retried or ran out of attempts")
            .tag(TagNames.NAME, retry.getName())
            .tag(TagNames.KIND, kind)
            .tags(customTags)
            .register(meterRegistry);
    }

    private void recordError(ErrorMetersKey key, Set<Meter.Id> errorIds, List<Tag> customTags,
                             String kind, @Nullable Throwable throwable) {
        // Event consumers can't be unregistered. A retry which was removed or replaced, but is still
        // in use, must not register its meters again.
        errorMeterIds.computeIfPresent(key, (k, currentIds) -> {
            if (currentIds == errorIds) {
                Counter counter = Counter.builder(names.getErrorsMetricName())
                    .description("The number of failed attempts by error type")
                    .tag(TagNames.NAME, key.retryName())
                    .tag(TagNames.KIND, kind)
                    .tag(TagNames.ERROR_TYPE, errorType(throwable))
                    .tags(customTags)
                    .register(key.meterRegistry());
                currentIds.add(counter.getId());
                counter.increment();
            }
            return currentIds;
        });
    }

    /**
     * With failAfterMaxAttempts enabled, the synchronous decorators pass the exception which the
     * retry itself has thrown back to the retry. That is not another failed attempt.
     */
    private static boolean isExhaustionOf(Retry retry, @Nullable Throwable throwable) {
        return throwable instanceof MaxRetriesExceededException exceeded
            && retry.getName().equals(exceeded.getCausingRetryName());
    }

    private static String errorType(@Nullable Throwable throwable) {
        if (throwable == null || throwable instanceof MaxRetriesExceeded) {
            // The attempt returned a result which was rejected by the result predicate
            return REJECTED_RESULT;
        }
        String simpleName = throwable.getClass().getSimpleName();
        // Anonymous classes have no simple name
        return simpleName.isEmpty() ? throwable.getClass().getName() : simpleName;
    }

    private record ErrorMetersKey(MeterRegistry meterRegistry, String retryName) {
    }

}
