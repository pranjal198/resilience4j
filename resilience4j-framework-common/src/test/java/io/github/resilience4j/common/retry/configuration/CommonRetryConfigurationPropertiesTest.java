/*
 *
 * Copyright 2026
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 *
 *
 */
package io.github.resilience4j.common.retry.configuration;

import io.github.resilience4j.common.CompositeCustomizer;
import io.github.resilience4j.core.IntervalBiFunction;
import io.github.resilience4j.core.functions.Either;
import io.github.resilience4j.retry.RetryConfig;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;

class CommonRetryConfigurationPropertiesTest {

    private static final Consumer<CommonRetryConfigurationProperties.InstanceProperties> WITH_WAIT_DURATION = instanceProperties -> instanceProperties.setWaitDuration(Duration.ofSeconds(1));
    private static final Consumer<CommonRetryConfigurationProperties.InstanceProperties> ENABLE_EXPONENTIAL_BACKOFF = instanceProperties -> instanceProperties.setEnableExponentialBackoff(true);
    private static final Consumer<CommonRetryConfigurationProperties.InstanceProperties> WITH_BACKOFF_MULTIPLIER = instanceProperties -> instanceProperties.setExponentialBackoffMultiplier(2.0);
    private static final Consumer<CommonRetryConfigurationProperties.InstanceProperties> WITH_EXPONENTIAL_MAX_WAIT_DURATION = instanceProperties -> instanceProperties.setExponentialMaxWaitDuration(Duration.ofSeconds(5));
    private static final Consumer<CommonRetryConfigurationProperties.InstanceProperties> ENABLE_RANDOMIZED_WAIT = instanceProperties -> instanceProperties.setEnableRandomizedWait(true);
    private static final Consumer<CommonRetryConfigurationProperties.InstanceProperties> WITH_RANDOMIZED_FACTOR = instanceProperties -> instanceProperties.setRandomizedWaitFactor(0.5);

    @Test
    void createRetryConfig_withDefault() {
        testCreateRetryConfig();
    }

    @Test
    void createRetryConfig_withWaitDuration() {
        testCreateRetryConfig(WITH_WAIT_DURATION);
    }

    @Test
    void createRetryConfig_withExponentialBackoff() {
        testCreateRetryConfig(WITH_WAIT_DURATION, ENABLE_EXPONENTIAL_BACKOFF);
    }

    @Test
    void createRetryConfig_withBackoffMultiplier() {
        testCreateRetryConfig(WITH_WAIT_DURATION, ENABLE_EXPONENTIAL_BACKOFF, WITH_BACKOFF_MULTIPLIER);
    }

    @Test
    void createRetryConfig_withExponentialMaxWaitDuration() {
        testCreateRetryConfig(WITH_WAIT_DURATION, ENABLE_EXPONENTIAL_BACKOFF, WITH_BACKOFF_MULTIPLIER, WITH_EXPONENTIAL_MAX_WAIT_DURATION);
    }

    @Test
    void createRetryConfig_withRandomizedWait() {
        testCreateRetryConfig(WITH_WAIT_DURATION, ENABLE_RANDOMIZED_WAIT);
    }

    @Test
    void createRetryConfig_withRandomizedFactor() {
        testCreateRetryConfig(WITH_WAIT_DURATION, ENABLE_RANDOMIZED_WAIT, WITH_RANDOMIZED_FACTOR);
    }

    @Test
    void createRetryConfig_withRandomizedExponentialBackoff() {
        testCreateRetryConfig(WITH_WAIT_DURATION, ENABLE_RANDOMIZED_WAIT, ENABLE_EXPONENTIAL_BACKOFF);
    }

    @Test
    void createRetryConfig_withRandomizedExponentialBackoffMultiplier() {
        testCreateRetryConfig(WITH_WAIT_DURATION, ENABLE_RANDOMIZED_WAIT, ENABLE_EXPONENTIAL_BACKOFF, WITH_BACKOFF_MULTIPLIER);
    }

    @Test
    void createRetryConfig_withRandomizedFactorExponentialBackoffMultiplier() {
        testCreateRetryConfig(WITH_WAIT_DURATION, ENABLE_RANDOMIZED_WAIT, WITH_RANDOMIZED_FACTOR, ENABLE_EXPONENTIAL_BACKOFF, WITH_BACKOFF_MULTIPLIER);
    }

    @Test
    void createRetryConfig_withRandomizedExponentialMaxWaitDuration() {
        testCreateRetryConfig(WITH_WAIT_DURATION, ENABLE_RANDOMIZED_WAIT, WITH_RANDOMIZED_FACTOR, ENABLE_EXPONENTIAL_BACKOFF, WITH_BACKOFF_MULTIPLIER, WITH_EXPONENTIAL_MAX_WAIT_DURATION);
    }

    @SafeVarargs
    private void testCreateRetryConfig(Consumer<CommonRetryConfigurationProperties.InstanceProperties>... customizers) {
        String defaultConfigurationName = "default";
        String testConfigurationName = "test";

        CommonRetryConfigurationProperties properties = new CommonRetryConfigurationProperties();
        properties.getConfigs().put(defaultConfigurationName, new CommonRetryConfigurationProperties.InstanceProperties().setWaitDuration(Duration.ofSeconds(1)));

        CommonRetryConfigurationProperties.InstanceProperties instanceProperties = new CommonRetryConfigurationProperties.InstanceProperties().setBaseConfig(defaultConfigurationName);
        Arrays.stream(customizers).forEachOrdered(customizer -> customizer.accept(instanceProperties));
        properties.getInstances().put(testConfigurationName, instanceProperties);

        RetryConfig retryConfig = properties.createRetryConfig(testConfigurationName, new CompositeCustomizer<>(List.of()));

        assertThat(retryConfig).isNotNull(); // assert that retryConfig does not throw an exception
        assertThat(retryConfig.getIntervalFunction()).isNull();
        assertThat(retryConfig.getIntervalBiFunction()).isNotNull();
    }

    @Test
    void shouldCapExponentialBackoffWithoutMultiplier() {
        assertThat(waits(null, exponential().setExponentialMaxWaitDuration(Duration.ofSeconds(2))))
            .containsExactly(1000L, 1500L, 2000L, 2000L);
    }

    @Test
    void shouldCapRandomizedExponentialBackoffWithoutFactor() {
        assertThat(waits(null, exponential().setEnableRandomizedWait(true)
            .setExponentialMaxWaitDuration(Duration.ofMillis(400))))
            .containsOnly(400L);
    }

    @Test
    void shouldUseDefaultWaitDurationForBackoff() {
        assertThat(waits(null, properties().setEnableExponentialBackoff(true).setExponentialBackoffMultiplier(2.0)))
            .containsExactly(500L, 1000L, 2000L, 4000L);
    }

    @Test
    void shouldApplyBackoffToInheritedWaitDuration() {
        assertThat(waits(properties().setWaitDuration(Duration.ofSeconds(1)),
            properties().setEnableExponentialBackoff(true).setExponentialBackoffMultiplier(2.0)))
            .containsExactly(1000L, 2000L, 4000L, 8000L);
    }

    @Test
    void shouldDisableInheritedBackoff() {
        assertThat(waits(exponential(), properties().setEnableExponentialBackoff(false)))
            .containsOnly(1000L);
    }

    @Test
    void shouldInheritFactorAndCapWhenOverridingWaitDuration() {
        CommonRetryConfigurationProperties.InstanceProperties base = exponential()
            .setExponentialBackoffMultiplier(2.0)
            .setEnableRandomizedWait(true)
            .setRandomizedWaitFactor(0.0)
            .setExponentialMaxWaitDuration(Duration.ofSeconds(5));

        assertThat(waits(base, properties().setWaitDuration(Duration.ofSeconds(2))))
            .containsExactly(2000L, 4000L, 5000L, 5000L);
    }

    @Test
    void shouldInheritWaitSettingsThroughSeveralConfigs() {
        CommonRetryConfigurationProperties properties = new CommonRetryConfigurationProperties();
        properties.getConfigs().put("default", exponential().setExponentialBackoffMultiplier(2.0));
        properties.getConfigs().put("shared", properties().setExponentialMaxWaitDuration(Duration.ofSeconds(3)));
        properties.getInstances().put("test", properties().setBaseConfig("shared").setWaitDuration(Duration.ofSeconds(2)));

        assertThat(waits(properties)).containsExactly(2000L, 3000L, 3000L, 3000L);
    }

    @Test
    void shouldKeepInheritedIntervalBiFunction() {
        CommonRetryConfigurationProperties.InstanceProperties base = exponential();
        base.setIntervalBiFunction(FixedIntervalBiFunction.class);
        CommonRetryConfigurationProperties properties = new CommonRetryConfigurationProperties();
        properties.getConfigs().put("default", base);
        properties.getInstances().put("test", properties().setMaxAttempts(5));

        // the first call merges the base properties into the instance, which must not change the result
        assertThat(waits(properties)).containsOnly(42L);
        assertThat(waits(properties)).containsOnly(42L);
    }

    @Test
    void shouldRejectZeroWaitDurationWithCappedBackoff() {
        CommonRetryConfigurationProperties.InstanceProperties instance = exponential()
            .setWaitDuration(Duration.ZERO)
            .setExponentialMaxWaitDuration(Duration.ofSeconds(2));

        assertThatThrownBy(() -> waits(null, instance)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRejectNonFiniteProperties() {
        CommonRetryConfigurationProperties.InstanceProperties instance = properties();

        assertThatThrownBy(() -> instance.setExponentialBackoffMultiplier(Double.NaN)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> instance.setExponentialBackoffMultiplier(Double.POSITIVE_INFINITY)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> instance.setRandomizedWaitFactor(Double.NaN)).isInstanceOf(IllegalArgumentException.class);
    }

    private static CommonRetryConfigurationProperties.InstanceProperties properties() {
        return new CommonRetryConfigurationProperties.InstanceProperties();
    }

    private static CommonRetryConfigurationProperties.InstanceProperties exponential() {
        return properties().setWaitDuration(Duration.ofSeconds(1)).setEnableExponentialBackoff(true);
    }

    private static List<Long> waits(CommonRetryConfigurationProperties.InstanceProperties base,
        CommonRetryConfigurationProperties.InstanceProperties instance) {
        CommonRetryConfigurationProperties properties = new CommonRetryConfigurationProperties();
        if (base != null) {
            properties.getConfigs().put("base", base);
            instance.setBaseConfig("base");
        }
        properties.getInstances().put("test", instance);
        return waits(properties);
    }

    private static List<Long> waits(CommonRetryConfigurationProperties properties) {
        IntervalBiFunction<Object> interval = properties
            .createRetryConfig("test", new CompositeCustomizer<>(List.of())).getIntervalBiFunction();
        return IntStream.rangeClosed(1, 4).mapToObj(attempt -> interval.apply(attempt, null)).toList();
    }

    public static class FixedIntervalBiFunction implements IntervalBiFunction<Object> {
        @Override
        public Long apply(Integer attempt, Either<Throwable, Object> either) {
            return 42L;
        }
    }
}
