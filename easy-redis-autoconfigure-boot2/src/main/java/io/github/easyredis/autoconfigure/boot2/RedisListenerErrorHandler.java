/*
 * Copyright 2026 easy-redis contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.easyredis.autoconfigure.boot2;

/**
 * Receives errors raised while a {@link RedisListener @RedisListener} method is invoked:
 * listener-thrown exceptions and payload deserialization failures alike. One failing
 * listener never affects other listeners, later messages of the same channel, or the
 * subscription thread itself.
 *
 * <p>
 * The message payload is deliberately not exposed here: listener exceptions must never
 * surface raw payloads into arbitrary handler code or logs (Redis channels may carry
 * sensitive data). Handlers that need payload access should catch inside the listener
 * method itself.
 *
 * <p>
 * Resolution follows the standard easy-redis SPI layering used by
 * {@code InstanceSpiResolver}: an instance-qualified bean (annotated with
 * {@code @EasyRedisInstance("name")}) wins for its instance, otherwise a single global
 * bean is used, otherwise the built-in logging default
 * ({@link LoggingRedisListenerErrorHandler}) applies. Two or more ambiguous candidates
 * fail startup with {@code ER-CFG-011}.
 *
 * <p>
 * An implementation throwing from {@link #onError onError} does not break isolation; the
 * error is logged as a last resort.
 *
 * @author Easy Redis contributors
 * @see RedisListener
 * @see EasyRedisInstance
 */
@FunctionalInterface
public interface RedisListenerErrorHandler {

	/**
	 * Handle an error from a listener invocation or payload deserialization.
	 * @param instanceName the resolved instance name
	 * @param channel the logical channel name
	 * @param listenerMethod a {@code Class#method} description of the failing listener
	 * @param error the failure (listener exception or
	 * {@link io.github.easyredis.core.exception.RedisSerializationException
	 * RedisSerializationException} for decode failures)
	 */
	void onError(String instanceName, String channel, String listenerMethod, Throwable error);

}
