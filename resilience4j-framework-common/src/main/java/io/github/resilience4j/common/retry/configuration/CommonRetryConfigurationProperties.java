/*
 * Copyright 2019 Dan Maas, Mahmoud Romeh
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
package io.github.resilience4j.common.retry.configuration;

import io.github.resilience4j.common.CommonProperties;
import io.github.resilience4j.common.CompositeCustomizer;
import io.github.resilience4j.common.utils.ConfigUtils;
import io.github.resilience4j.core.*;
import io.github.resilience4j.core.lang.Nullable;
import io.github.resilience4j.retry.RetryConfig;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

import static io.github.resilience4j.retry.RetryConfig.custom;
import static io.github.resilience4j.retry.RetryConfig.from;

/**
 * Main spring properties for retry configuration
 */
public class CommonRetryConfigurationProperties extends CommonProperties {

    private static final String DEFAULT = "default";
    private final Map<String, InstanceProperties> instances = new HashMap<>();
    private Map<String, InstanceProperties> configs = new HashMap<>();

    /**
     * @param backend backend name
     * @return the retry configuration
     */
    public RetryConfig createRetryConfig(String backend,
        CompositeCustomizer<RetryConfigCustomizer> compositeRetryCustomizer) {
        return createRetryConfig(instances.get(backend), compositeRetryCustomizer, backend);
    }

    /**
     * @param backend retry backend name
     * @return the configured spring backend properties
     */
    @Nullable
    public InstanceProperties getBackendProperties(String backend) {
        InstanceProperties instanceProperties = instances.get(backend);
        if (instanceProperties == null) {
            instanceProperties = configs.get(DEFAULT);
        } else if (configs.get(DEFAULT) != null) {
            ConfigUtils.mergePropertiesIfAny(configs.get(DEFAULT), instanceProperties);
        }
        return instanceProperties;
    }

    /**
     * @return the configured retry backend properties
     */
    public Map<String, InstanceProperties> getInstances() {
        return instances;
    }

    /**
     * For backwards compatibility when setting backends in configuration properties.
     */
    public Map<String, InstanceProperties> getBackends() {
        return instances;
    }

    /**
     * @return common configuration for retry backend
     */
    public Map<String, InstanceProperties> getConfigs() {
        return configs;
    }

    /**
     * @param instanceProperties the retry backend spring properties
     * @return the retry configuration
     */
    public RetryConfig createRetryConfig(@Nullable InstanceProperties instanceProperties,
        CompositeCustomizer<RetryConfigCustomizer> compositeRetryCustomizer, String instanceName) {
        String baseName = findBaseConfigName(instanceProperties, instanceName);
        if (baseName == null) {
            return buildConfig(custom(), instanceProperties, compositeRetryCustomizer, instanceName);
        }
        InstanceProperties baseProperties = getConfigProperties(baseName);
        // create the base first, so that it has already merged the properties of its own base
        RetryConfig baseConfig = createRetryConfig(baseProperties, compositeRetryCustomizer, baseName);
        if (instanceProperties != null) {
            ConfigUtils.mergePropertiesIfAny(baseProperties, instanceProperties);
        }
        return buildConfig(from(baseConfig), instanceProperties, compositeRetryCustomizer, instanceName);
    }

    /**
     * @return the name of the config which the given properties inherit from, or null if there is none
     */
    @Nullable
    private String findBaseConfigName(@Nullable InstanceProperties properties, String name) {
        if (properties != null && StringUtils.isNotEmpty(properties.getBaseConfig())) {
            return properties.getBaseConfig();
        }
        return !name.equals(DEFAULT) && configs.get(DEFAULT) != null ? DEFAULT : null;
    }

    private InstanceProperties getConfigProperties(String name) {
        InstanceProperties properties = configs.get(name);
        if (properties == null) {
            throw new ConfigurationNotFoundException(name);
        }
        return properties;
    }

    /**
     * @param properties the configured spring backend properties
     * @return retry config builder instance
     */
    @SuppressWarnings("unchecked")
    private RetryConfig buildConfig(RetryConfig.Builder builder,
                                    @Nullable InstanceProperties properties,
                                    CompositeCustomizer<RetryConfigCustomizer> compositeRetryCustomizer,
                                    String backend) {
        if (properties != null) {
            configureRetryIntervalFunction(properties, builder, backend);

            if (properties.getMaxAttempts() != null && properties.getMaxAttempts() != 0) {
                builder.maxAttempts(properties.getMaxAttempts());
            }

            if (properties.getRetryExceptionPredicate() != null) {
                Predicate<Throwable> predicate = ClassUtils
                    .instantiatePredicateClass(properties.getRetryExceptionPredicate());
                builder.retryOnException(predicate);
            }

            if (properties.getIgnoreExceptions() != null) {
                builder.ignoreExceptions(properties.getIgnoreExceptions());
            }

            if (properties.getRetryExceptions() != null) {
                builder.retryExceptions(properties.getRetryExceptions());
            }

            if (properties.getResultPredicate() != null) {
                Predicate<Object> predicate = ClassUtils
                    .instantiatePredicateClass(properties.getResultPredicate());
                builder.retryOnResult(predicate);
            }

            if(properties.getConsumeResultBeforeRetryAttempt() != null){
                BiConsumer<Integer, Object> biConsumer = ClassUtils.instantiateBiConsumer(properties.getConsumeResultBeforeRetryAttempt());
                builder.consumeResultBeforeRetryAttempt(biConsumer);
            }

            if (properties.getIntervalBiFunction() != null) {
                IntervalBiFunction<Object> intervalBiFunction = ClassUtils
                    .instantiateIntervalBiFunctionClass(properties.getIntervalBiFunction());
                builder.intervalBiFunction(intervalBiFunction);
            }
            if(properties.getFailAfterMaxAttempts() != null) {
                builder.failAfterMaxAttempts(properties.getFailAfterMaxAttempts());
            }
        }

        compositeRetryCustomizer.getCustomizer(backend)
            .ifPresent(customizer -> customizer.customize(builder));

        return builder.build();
    }

    /**
     * Configures the wait interval from the properties and everything they inherit. The interval of
     * the base config is kept as it is, if the properties do not change it.
     */
    private void configureRetryIntervalFunction(InstanceProperties properties,
        RetryConfig.Builder<Object> builder, String name) {
        WaitSettings settings = resolveInheritedWaitSettings(properties, name).overriddenBy(properties);
        if (settings.waitDuration() == null && !settings.hasBackoff()) {
            return; // nothing configured, so keep the interval the builder already has
        }

        Duration wait = settings.waitDuration() != null ? settings.waitDuration()
            : Duration.ofMillis(RetryConfig.DEFAULT_WAIT_DURATION);
        double multiplier = settings.multiplier() != null ? settings.multiplier()
            : IntervalFunction.DEFAULT_MULTIPLIER;
        double randomizedFactor = settings.randomizedFactor() != null ? settings.randomizedFactor()
            : IntervalFunction.DEFAULT_RANDOMIZATION_FACTOR;
        Duration maxWait = settings.maxWaitDuration();

        if (settings.isExponential() && settings.isRandomized()) {
            withIntervalBiFunction(builder, maxWait != null
                ? IntervalFunction.ofExponentialRandomBackoff(wait, multiplier, randomizedFactor, maxWait)
                : IntervalFunction.ofExponentialRandomBackoff(wait, multiplier, randomizedFactor));
        } else if (settings.isExponential()) {
            withIntervalBiFunction(builder, maxWait != null
                ? IntervalFunction.ofExponentialBackoff(wait, multiplier, maxWait)
                : IntervalFunction.ofExponentialBackoff(wait, multiplier));
        } else if (settings.isRandomized()) {
            withIntervalBiFunction(builder, IntervalFunction.ofRandomized(wait, randomizedFactor));
        } else {
            builder.waitDuration(wait);
        }
    }

    private WaitSettings resolveInheritedWaitSettings(InstanceProperties properties, String name) {
        String baseName = findBaseConfigName(properties, name);
        if (baseName == null) {
            return WaitSettings.NONE;
        }
        InstanceProperties baseProperties = getConfigProperties(baseName);
        return resolveInheritedWaitSettings(baseProperties, baseName).overriddenBy(baseProperties);
    }

    private void withIntervalBiFunction(RetryConfig.Builder<Object> builder, IntervalFunction intervalFunction) {
        builder.intervalBiFunction(IntervalBiFunction.ofIntervalFunction(intervalFunction));
    }

    /**
     * The properties which together define the wait interval. A null value means "not configured".
     */
    private record WaitSettings(
        @Nullable Duration waitDuration,
        @Nullable Boolean exponential,
        @Nullable Double multiplier,
        @Nullable Duration maxWaitDuration,
        @Nullable Boolean randomized,
        @Nullable Double randomizedFactor) {

        private static final WaitSettings NONE = new WaitSettings(null, null, null, null, null, null);

        private WaitSettings overriddenBy(InstanceProperties properties) {
            return new WaitSettings(
                firstNonNull(properties.getWaitDuration(), waitDuration),
                firstNonNull(properties.getEnableExponentialBackoff(), exponential),
                firstNonNull(properties.getExponentialBackoffMultiplier(), multiplier),
                firstNonNull(properties.getExponentialMaxWaitDuration(), maxWaitDuration),
                firstNonNull(properties.getEnableRandomizedWait(), randomized),
                firstNonNull(properties.getRandomizedWaitFactor(), randomizedFactor));
        }

        private boolean isExponential() {
            return Boolean.TRUE.equals(exponential);
        }

        private boolean isRandomized() {
            return Boolean.TRUE.equals(randomized);
        }

        boolean hasBackoff() {
            return isExponential() || isRandomized();
        }

        @Nullable
        private static <V> V firstNonNull(@Nullable V first, @Nullable V second) {
            return first != null ? first : second;
        }
    }

    /**
     * Class storing property values for configuring {@link io.github.resilience4j.retry.Retry}
     * instances.
     */
    public static class InstanceProperties {

        /*
         * wait long value for the next try
         */
        @Nullable
        private Duration waitDuration;

        /*
         * retry intervalBiFunction class to be used to calculate wait based on exception or result
         */
        @Nullable
        private Class<? extends IntervalBiFunction<Object>> intervalBiFunction;

        @Nullable
        private Integer maxAttempts;

        /**
         * retry exception predicate class to be used to evaluate the exception to retry or not
         */
        @Nullable
        private Class<? extends Predicate<Throwable>> retryExceptionPredicate;

        /**
         * retry setResultPredicate predicate class to be used to evaluate the result to retry or not
         */
        @Nullable
        private Class<? extends Predicate<Object>> resultPredicate;

        /**
         * class to be used to perform post actions on the object if it needs to be retried
         */
        @Nullable
        private Class<? extends BiConsumer<Integer, Object>> consumeResultBeforeRetryAttempt;

        /**
         * list of retry exception classes
         */
        @Nullable
        private Class<? extends Throwable>[] retryExceptions;

        /**
         * list of retry ignored exception classes
         */
        @Nullable
        private Class<? extends Throwable>[] ignoreExceptions;

        /**
         * event buffer size for generated retry events
         */
        @Nullable
        private Integer eventConsumerBufferSize;

        /**
         * flag to enable Exponential backoff policy or not for retry policy delay
         */
        @Nullable
        private Boolean enableExponentialBackoff;

        /**
         * exponential backoff multiplier value
         */
        private Double exponentialBackoffMultiplier;

        /**
         * exponential max interval value
         */
        private Duration exponentialMaxWaitDuration;

        /**
         * flag to enable randomized delay  policy or not for retry policy delay
         */
        @Nullable
        private Boolean enableRandomizedWait;

        /**
         * randomized delay factor value
         */
        private Double randomizedWaitFactor;

        /**
         * flag to enable explicit MaxRetriesExceededException to be thrown when max retries are exceeded
         */
        @Nullable
        private Boolean failAfterMaxAttempts;

        @Nullable
        private String baseConfig;

        @Nullable
        public Duration getWaitDuration() {
            return waitDuration;
        }

        public InstanceProperties setWaitDuration(Duration waitDuration) {
            Objects.requireNonNull(waitDuration);
            if (waitDuration.isNegative()) {
                throw new IllegalArgumentException(
                    "Illegal argument waitDuration: " + waitDuration + " is negative");
            }

            this.waitDuration = waitDuration;
            return this;
        }

        @Nullable
        public Class<? extends IntervalBiFunction<Object>> getIntervalBiFunction() {
            return intervalBiFunction;
        }

        public void setIntervalBiFunction(Class<? extends IntervalBiFunction<Object>> intervalBiFunction) {
            this.intervalBiFunction = intervalBiFunction;
        }

        @Nullable
        public Integer getMaxAttempts() {
            return maxAttempts;
        }

        public InstanceProperties setMaxAttempts(Integer maxAttempts) {
            Objects.requireNonNull(maxAttempts);
            if (maxAttempts < 1) {
                throw new IllegalArgumentException(
                    "maxAttempts must be greater than or equal to 1.");
            }

            this.maxAttempts = maxAttempts;
            return this;
        }

        @Nullable
        public Class<? extends Predicate<Throwable>> getRetryExceptionPredicate() {
            return retryExceptionPredicate;
        }

        public InstanceProperties setRetryExceptionPredicate(
            Class<? extends Predicate<Throwable>> retryExceptionPredicate) {
            this.retryExceptionPredicate = retryExceptionPredicate;
            return this;
        }

        @Nullable
        public Class<? extends Predicate<Object>> getResultPredicate() {
            return resultPredicate;
        }

        public InstanceProperties setResultPredicate(
            Class<? extends Predicate<Object>> resultPredicate) {
            this.resultPredicate = resultPredicate;
            return this;
        }

        @Nullable
        Class<? extends BiConsumer<Integer, Object>> getConsumeResultBeforeRetryAttempt(){
            return consumeResultBeforeRetryAttempt;
        }

        public InstanceProperties setConsumeResultBeforeRetryAttempt(Class<? extends BiConsumer<Integer, Object>> consumer){
            this.consumeResultBeforeRetryAttempt = consumer;
            return this;
        }

        @Nullable
        public Class<? extends Throwable>[] getRetryExceptions() {
            return retryExceptions;
        }

        public InstanceProperties setRetryExceptions(Class<? extends Throwable>[] retryExceptions) {
            this.retryExceptions = retryExceptions;
            return this;
        }

        @Nullable
        public Class<? extends Throwable>[] getIgnoreExceptions() {
            return ignoreExceptions;
        }

        public InstanceProperties setIgnoreExceptions(
            Class<? extends Throwable>[] ignoreExceptions) {
            this.ignoreExceptions = ignoreExceptions;
            return this;
        }

        public Integer getEventConsumerBufferSize() {
            return eventConsumerBufferSize;
        }

        public InstanceProperties setEventConsumerBufferSize(Integer eventConsumerBufferSize) {
            Objects.requireNonNull(eventConsumerBufferSize);
            if (eventConsumerBufferSize < 1) {
                throw new IllegalArgumentException(
                    "eventConsumerBufferSize must be greater than or equal to 1.");
            }

            this.eventConsumerBufferSize = eventConsumerBufferSize;
            return this;
        }

        public Boolean getEnableExponentialBackoff() {
            return enableExponentialBackoff;
        }

        public InstanceProperties setEnableExponentialBackoff(Boolean enableExponentialBackoff) {
            this.enableExponentialBackoff = enableExponentialBackoff;
            return this;
        }

        @Nullable
        public Double getExponentialBackoffMultiplier() {
            return exponentialBackoffMultiplier;
        }

        public InstanceProperties setExponentialBackoffMultiplier(Double exponentialBackoffMultiplier) {
            // negated so that NaN is rejected as well
            if (!(exponentialBackoffMultiplier > 0 && exponentialBackoffMultiplier < Double.POSITIVE_INFINITY)) {
                throw new IllegalArgumentException(
                    "Illegal argument exponentialBackoffMultiplier: " + exponentialBackoffMultiplier + " is not a finite value greater than 0");
            }
            this.exponentialBackoffMultiplier = exponentialBackoffMultiplier;
            return this;
        }

        @Nullable
        public Duration getExponentialMaxWaitDuration() {
            return exponentialMaxWaitDuration;
        }

        public InstanceProperties setExponentialMaxWaitDuration(Duration exponentialMaxWaitDuration) {
            if (exponentialMaxWaitDuration.isNegative()) {
                throw new IllegalArgumentException(
                    "Illegal argument exponentialMaxWaitDuration: " + exponentialMaxWaitDuration + " is negative");
            }
            this.exponentialMaxWaitDuration = exponentialMaxWaitDuration;
            return this;
        }

        @Nullable
        public Boolean getEnableRandomizedWait() {
            return enableRandomizedWait;
        }

        public InstanceProperties setEnableRandomizedWait(Boolean enableRandomizedWait) {
            this.enableRandomizedWait = enableRandomizedWait;
            return this;
        }

        @Nullable
        public Double getRandomizedWaitFactor() {
            return randomizedWaitFactor;
        }

        public InstanceProperties setRandomizedWaitFactor(Double randomizedWaitFactor) {
            // negated so that NaN is rejected as well
            if (!(randomizedWaitFactor >= 0 && randomizedWaitFactor < 1)) {
                throw new IllegalArgumentException(
                    "Illegal argument randomizedWaitFactor: " + randomizedWaitFactor + " is not in range [0..1)");
            }
            this.randomizedWaitFactor = randomizedWaitFactor;
            return this;
        }

        @Nullable
        public Boolean getFailAfterMaxAttempts() { return failAfterMaxAttempts; }

        public InstanceProperties setFailAfterMaxAttempts(Boolean failAfterMaxAttempts) {
            this.failAfterMaxAttempts = failAfterMaxAttempts;
            return this;
        }

        /**
         * Gets the shared configuration name. If this is set, the configuration builder will use
         * the shared configuration backend over this one.
         *
         * @return The shared configuration name.
         */
        @Nullable
        public String getBaseConfig() {
            return baseConfig;
        }

        /**
         * Sets the shared configuration name. If this is set, the configuration builder will use
         * the shared configuration backend over this one.
         *
         * @param baseConfig The shared configuration name.
         */
        public InstanceProperties setBaseConfig(String baseConfig) {
            this.baseConfig = baseConfig;
            return this;
        }
    }

}
