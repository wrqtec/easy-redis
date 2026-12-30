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
package io.github.easyredis.autoconfigure.boot3;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.core.annotation.AliasFor;

/**
 * Marks a bean method as a Redis Pub/Sub message listener, the easy-redis counterpart of
 * Spring's {@code @JmsListener}. Annotated methods are discovered by
 * {@link RedisListenerAnnotationBeanPostProcessor} and subscribed through the selected
 * instance's {@code PubSubOps} on a dedicated per-instance Pub/Sub connection.
 *
 * <p>
 * Supported method shapes (return type must be {@code void} — Pub/Sub has no reply
 * channel):
 *
 * <pre>
 * &#64;RedisListener("order:paid") void on(OrderEvent event) { ... }
 * &#64;RedisListener("audit") void on(String payload) { ... }
 * &#64;RedisListener("raw") void on(byte[] payload) { ... }
 * &#64;RedisListener("meta") void on(PubSubMessage message) { ... }
 * &#64;RedisListener("both") void on(OrderEvent event, PubSubMessage message) { ... }
 * </pre>
 * <p>
 * {@code String} and {@code byte[]} parameters receive the raw payload directly (UTF-8
 * decoded for {@code String}); any other parameter type — including parameterized types —
 * is decoded with the instance serializer, consistent with the codec assembly used by the
 * ops layer. Deserialization failures are routed to the {@link RedisListenerErrorHandler}
 * exactly like listener exceptions.
 *
 * <p>
 * Messages of one channel are delivered in publish order and listener failures are
 * isolated: a throwing listener never affects other listeners or later messages. Redis
 * Pub/Sub is at-most-once — messages published while the subscriber is offline or
 * reconnecting are lost. Do not build reliable messaging on this annotation; use Redis
 * Streams or an MQ instead.
 *
 * @author Easy Redis contributors
 * @see RedisListenerAnnotationBeanPostProcessor
 * @see RedisListenerErrorHandler
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RedisListener {

	/**
	 * Alias for {@link #channels() channels}.
	 * @return the logical channel names
	 */
	@AliasFor("channels")
	String[] value() default {};

	/**
	 * The logical channel names to subscribe to; at least one is required. Names are
	 * encoded with the instance {@code channel-prefix} (never the key prefix). One
	 * channel may be shared by several listener methods; all of them are invoked in
	 * registration order, in channel order.
	 * @return the logical channel names
	 */
	@AliasFor("value")
	String[] channels() default {};

	/**
	 * The logical instance this listener subscribes on. Empty (the default) resolves to
	 * the primary instance; only the explicit value {@code "default"} selects the real
	 * default instance. An unknown instance name fails startup with {@code ER-CFG-009}.
	 * @return the instance name, or empty for the primary instance
	 */
	String instance() default "";

}
