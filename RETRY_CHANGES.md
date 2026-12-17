# Retry changes: what changed and why

This document covers the uncommitted retry work on `master`, based on commit `2671d78c`. There are three independent changes:

| Change | Module | Problem it solves | Test status |
|---|---|---|---|
| [1. Async retry hang](#1-async-retry-hang) | `resilience4j-retry` | A retried call could stay pending forever | Passed (140 module tests) |
| [2. Backoff configuration](#2-backoff-configuration) | `resilience4j-core`, `resilience4j-framework-common` | Backoff settings were silently ignored, and invalid ones were accepted | Core `IntervalFunctionTest` passed (16 tests). **Framework-common tests have not been run** |
| [3. New retry metrics](#3-new-retry-metrics) | `resilience4j-micrometer` | Wait times and error types were not visible | Passed (full module suite) |

The Spring Boot tests have not been run against any of these changes.

## 1. Async retry hang

### Problem

`Retry.decorateCompletionStage` runs retries on a scheduler. If the supplier threw an exception directly during a scheduled retry, instead of returning a failed future, nothing caught it. The scheduler swallowed the exception and the caller's future never completed. A caller using `join()` or `get()` without a timeout would wait forever.

A test written before the fix reproduced this.

### What changed

In `AsyncRetryBlock` (`Retry.java`), an exception thrown during a scheduled retry is now handled as if the supplier had returned a failed future:

- **An `Exception`** follows the normal retry rules, so ignore rules, backoff, remaining attempts, metrics and events all apply.
- **An `Error`** fails the future immediately, without another retry. Failed futures carrying an `Error` already behaved this way.

### Why this approach

The alternative was to fail the future as soon as the supplier threw. That is simpler, but it would discard the remaining attempts.

An exception on the first attempt is still thrown straight to the caller, so existing behaviour there does not change.

### Tests

`CompletionStageRetryTest` has three new tests:

- The supplier throws on the last attempt.
- The supplier throws with attempts remaining.
- The supplier throws an `Error`.

## 2. Backoff configuration

### Problem

About 45 edge cases were run against the retry configuration. These were the ones addressed here:

| Configuration | Previous behaviour |
|---|---|
| Maximum wait set without a multiplier (or without a random factor, if randomized) | The maximum was ignored. A 2 s cap produced waits of up to 7.6 s |
| Base config with backoff and a cap, and an instance that overrides only `waitDuration` | The cap was lost, and waits reached 28 s |
| `randomizedWaitFactor` set on a base config | Never inherited |
| `waitDuration` on the base config, backoff switched on or off on the instance | The instance setting was ignored |
| Initial wait of 0 with a cap | Accepted at startup. The first failure then threw `IllegalArgumentException`, hiding the real error |
| Multiplier of `NaN`, infinity, 0 or a negative number | Could cause no wait, a near-endless wait, or retries stopping early |
| Random factor of `NaN` | No wait |

### What changed

**Inheritance** (`CommonRetryConfigurationProperties`, `ConfigUtils`)

- All wait settings are now resolved through the whole chain of base configs first. The interval is then built once from the result.
- Missing values use the library defaults: 500 ms wait, 1.5 multiplier and 0.5 random factor.
- `randomizedWaitFactor` is now inherited.

**Validation** (`IntervalFunction`, property setters)

- Multipliers must be finite and greater than 0.
- `NaN` is rejected as a random factor.
- The initial interval of a capped backoff is checked when the function is created.

### Why this approach

The old code picked an interval from nested branches that each required a particular combination of properties. Any combination without a branch was silently ignored. Resolving the values first removes those gaps.

Validating at creation means a bad value fails at startup, where it is easy to diagnose, and not during a production failure.

### Impact on existing applications

- **Wait times may change.** Backoff flags and caps that used to be ignored now take effect.
- **Startup may fail** for applications with invalid values that used to be accepted.

### Tests

- `IntervalFunctionTest` covers invalid multipliers, initial intervals and `NaN` factors.
- `CommonRetryConfigurationPropertiesTest` checks the actual wait sequences for the cases above. These are the tests that have not been run.

## 3. New retry metrics

### Problem

The existing `resilience4j.retry.calls` metric counts call outcomes only. It does not show how long calls wait between attempts, how many attempts they need, or which errors cause the retries.

### What changed

Three Micrometer metrics were added. All carry the `name` tag and any custom tags.

| Metric | Type | Records |
|---|---|---|
| `resilience4j.retry.wait.duration` | Timer | The wait scheduled before each retry |
| `resilience4j.retry.attempts` | Distribution summary | Attempts per call, with `kind` = `successful` or `failed` |
| `resilience4j.retry.errors` | Counter | Failed attempts, by `error_type` and `kind` |

For `resilience4j.retry.errors`:

- **`kind`** is `retried` (another attempt followed), `failed` (the retry gave up) or `ignored` (the exception is not configured for retry).
- **`error_type`** is the simple class name of the exception, or `rejected_result` when the result predicate rejected the returned value.

The names can be changed through `RetryMetricNames`.

### Why this approach

- **Built on existing retry events.** The circuit breaker metrics already work this way, and it needs no change to the retry core.
- **Error counters are created when an error type first occurs**, because the types are not known in advance. They are removed along with the retry, and a removed or replaced retry cannot register them again.
- **The retry's own `MaxRetriesExceededException` is skipped.** With `failAfterMaxAttempts` enabled, the synchronous decorators pass that exception back to the retry, which would count the same failure twice.

### Impact on existing applications

Each retry now registers 7 meters up front instead of 4, plus one for each combination of error type and `kind` that occurs. Existing tests that checked the number of meters were updated.

### Limitations

- Total call duration is not measured.
- `resilience4j.retry.attempts` leaves out calls that succeed on the first attempt and calls that end on an ignored exception.
- An `Error` on the async path is not counted, because it emits no retry event.
- The Dropwizard module (`resilience4j-metrics`) and the Grafana dashboard were not updated.

### Tests

`TaggedRetryMetricsTest` has 13 new tests covering wait times, attempts, error types, custom tags, and removed or replaced retries.

## Not addressed

These problems were found during the work and still exist:

- With `failAfterMaxAttempts` on, synchronous calls that run out of attempts are counted twice in the existing `failed_with_retry` counter and in retry events.
- A circular `baseConfig` (a → b → a) causes a `StackOverflowError`.
- A result predicate that throws makes a successful synchronous call run again, which risks duplicate writes.
- An interval function that returns a negative value for a rejected result throws `IllegalStateException` in synchronous calls. In async calls, the rejected result is returned and counted as a success.
- A `null` in an exception list, or an interval function that returns `null`, causes a `NullPointerException` at the first failure.

## Files changed

| Change | Files |
|---|---|
| 1. Async retry hang | `Retry.java`, `CompletionStageRetryTest.java` |
| 2. Backoff configuration | `IntervalFunction.java`, `IntervalFunctionTest.java`, `CommonRetryConfigurationProperties.java`, `ConfigUtils.java`, `CommonRetryConfigurationPropertiesTest.java` |
| 3. New retry metrics | `AbstractRetryMetrics.java`, `RetryMetricNames.java`, `TagNames.java`, `TaggedRetryMetricsTest.java`, `TaggedRetryMetricsPublisherTest.java` |


