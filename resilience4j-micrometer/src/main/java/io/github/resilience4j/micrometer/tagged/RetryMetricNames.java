package io.github.resilience4j.micrometer.tagged;

import static java.util.Objects.requireNonNull;

public class RetryMetricNames {

    public static final String DEFAULT_RETRY_CALLS = "resilience4j.retry.calls";
    public static final String DEFAULT_RETRY_WAIT_DURATION = "resilience4j.retry.wait.duration";
    public static final String DEFAULT_RETRY_ATTEMPTS = "resilience4j.retry.attempts";
    public static final String DEFAULT_RETRY_ERRORS = "resilience4j.retry.errors";

    /**
     * Returns a builder for creating custom metric names. Note that names have default values,
     * so only desired metrics can be renamed.
     *
     * @return The builder.
     */
    public static Builder custom() {
        return new Builder();
    }

    /**
     * Returns default metric names.
     *
     * @return The default {@link RetryMetricNames} instance.
     */
    public static RetryMetricNames ofDefaults() {
        return new RetryMetricNames();
    }

    private String callsMetricName = DEFAULT_RETRY_CALLS;
    private String waitDurationMetricName = DEFAULT_RETRY_WAIT_DURATION;
    private String attemptsMetricName = DEFAULT_RETRY_ATTEMPTS;
    private String errorsMetricName = DEFAULT_RETRY_ERRORS;

    protected RetryMetricNames() {
    }

    /**
     * Returns the metric name for retry calls, defaults to {@value DEFAULT_RETRY_CALLS}.
     *
     * @return The metric name for retry calls.
     */
    public String getCallsMetricName() {
        return callsMetricName;
    }

    /**
     * Returns the metric name for the wait duration before a retry, defaults to {@value
     * DEFAULT_RETRY_WAIT_DURATION}.
     *
     * @return The metric name for the wait duration before a retry.
     */
    public String getWaitDurationMetricName() {
        return waitDurationMetricName;
    }

    /**
     * Returns the metric name for the number of attempts per call, defaults to {@value
     * DEFAULT_RETRY_ATTEMPTS}.
     *
     * @return The metric name for the number of attempts per call.
     */
    public String getAttemptsMetricName() {
        return attemptsMetricName;
    }

    /**
     * Returns the metric name for failed attempts by error type, defaults to {@value
     * DEFAULT_RETRY_ERRORS}.
     *
     * @return The metric name for failed attempts by error type.
     */
    public String getErrorsMetricName() {
        return errorsMetricName;
    }

    /**
     * Helps building custom instance of {@link RetryMetricNames}.
     */
    public static class Builder {

        private final RetryMetricNames retryMetricNames = new RetryMetricNames();

        /**
         * Overrides the default metric name {@value RetryMetricNames#DEFAULT_RETRY_CALLS} with a
         * given one.
         *
         * @param callsMetricName The metric name for retry calls.
         * @return The builder.
         */
        public Builder callsMetricName(String callsMetricName) {
            retryMetricNames.callsMetricName = requireNonNull(callsMetricName);
            return this;
        }

        /**
         * Overrides the default metric name {@value RetryMetricNames#DEFAULT_RETRY_WAIT_DURATION} with a
         * given one.
         *
         * @param waitDurationMetricName The metric name for the wait duration before a retry.
         * @return The builder.
         */
        public Builder waitDurationMetricName(String waitDurationMetricName) {
            retryMetricNames.waitDurationMetricName = requireNonNull(waitDurationMetricName);
            return this;
        }

        /**
         * Overrides the default metric name {@value RetryMetricNames#DEFAULT_RETRY_ATTEMPTS} with a
         * given one.
         *
         * @param attemptsMetricName The metric name for the number of attempts per call.
         * @return The builder.
         */
        public Builder attemptsMetricName(String attemptsMetricName) {
            retryMetricNames.attemptsMetricName = requireNonNull(attemptsMetricName);
            return this;
        }

        /**
         * Overrides the default metric name {@value RetryMetricNames#DEFAULT_RETRY_ERRORS} with a
         * given one.
         *
         * @param errorsMetricName The metric name for failed attempts by error type.
         * @return The builder.
         */
        public Builder errorsMetricName(String errorsMetricName) {
            retryMetricNames.errorsMetricName = requireNonNull(errorsMetricName);
            return this;
        }

        /**
         * Builds {@link RetryMetricNames} instance.
         *
         * @return The built {@link RetryMetricNames} instance.
         */
        public RetryMetricNames build() {
            return retryMetricNames;
        }
    }
}
