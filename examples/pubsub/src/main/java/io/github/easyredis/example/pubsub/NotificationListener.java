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

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.autoconfigure.boot3.RedisListener;

import org.springframework.stereotype.Component;

/**
 * Receives notifications from the logical channel {@code notifications}. The channel name
 * is encoded with the instance {@code channel-prefix} (never the key prefix), so the
 * effective channel is {@code example:pubsub:notifications}. The subscription is
 * established by the Easy Redis listener infrastructure on a dedicated Pub/Sub connection
 * when the application starts.
 *
 * @author Easy Redis contributors
 */
@Component
public class NotificationListener {

	private static final Logger log = LoggerFactory.getLogger(NotificationListener.class);

	private final List<String> received = new CopyOnWriteArrayList<>();

	private final CountDownLatch firstMessage = new CountDownLatch(1);

	/**
	 * Handle one notification message.
	 * @param payload the raw (UTF-8 decoded) payload
	 */
	@RedisListener("notifications")
	public void onNotification(String payload) {
		this.received.add(payload);
		this.firstMessage.countDown();
		log.info("pubsub demo: received '{}'", payload);
	}

	/**
	 * All payloads received so far, in delivery order.
	 * @return received payloads
	 */
	public List<String> received() {
		return this.received;
	}

	/**
	 * Wait for the first message.
	 * @param timeoutMillis maximum wait in milliseconds
	 * @return true when a message arrived in time
	 * @throws InterruptedException when interrupted while waiting
	 */
	public boolean awaitFirst(long timeoutMillis) throws InterruptedException {
		return this.firstMessage.await(timeoutMillis, TimeUnit.MILLISECONDS);
	}

}
