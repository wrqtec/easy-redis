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
package io.github.easyredis.example.pubsub;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.core.ops.EasyRedisClient;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Publishes one greeting to the logical channel {@code notifications}. Redis Pub/Sub is
 * at-most-once and the subscription is established asynchronously, so the publish is
 * retried a few times until the listener confirms delivery — a small, honest demo of the
 * delivery semantics, not a reliability mechanism.
 *
 * @author Easy Redis contributors
 */
@Component
@ConditionalOnProperty(name = "example.pubsub.publisher.enabled", matchIfMissing = true)
public class NotificationPublisher implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(NotificationPublisher.class);

	private static final String PAYLOAD = "greetings from the pubsub example";

	private final EasyRedisClient client;

	private final NotificationListener listener;

	public NotificationPublisher(EasyRedisClient client, NotificationListener listener) {
		this.client = client;
		this.listener = listener;
	}

	@Override
	public void run(ApplicationArguments args) throws InterruptedException {
		for (int attempt = 1; attempt <= 30; attempt++) {
			long receivers = this.client.pubSub().publish("notifications", PAYLOAD);
			if (receivers > 0 && this.listener.awaitFirst(200)) {
				log.info("pubsub demo: published '{}' to channel 'notifications' (delivered on attempt {})", PAYLOAD,
						attempt);
				return;
			}
			Thread.sleep(200);
		}
		log.warn("pubsub demo: published but no delivery observed within the demo window "
				+ "(at-most-once semantics — was the listener online?)");
	}

}
