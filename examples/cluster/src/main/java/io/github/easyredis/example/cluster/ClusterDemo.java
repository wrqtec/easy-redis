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
package io.github.easyredis.example.cluster;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.ops.EasyRedisClient;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Cluster mode read/write demo. Single-key commands are slot-agnostic; multi-key commands
 * must either share one slot (hash tags like {@code {order}.a}) or opt into the explicit
 * cross-slot API {@code multiSetAcrossSlots}. An implicit multi-key command that spans
 * slots is rejected atomically with {@link CrossSlotException} (error code
 * {@code ER-CMD-003}) — nothing is written.
 *
 * @author Easy Redis contributors
 */
@Component
@ConditionalOnProperty(name = "example.cluster.demo.enabled", matchIfMissing = true)
public class ClusterDemo implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(ClusterDemo.class);

	private final EasyRedisClient client;

	public ClusterDemo(EasyRedisClient client) {
		this.client = client;
	}

	@Override
	public void run(ApplicationArguments args) {
		// Slot-agnostic single-key read/write.
		this.client.string().set("{demo}.greeting", "hello cluster");
		log.info("cluster demo: read back '{}'", this.client.string().get("{demo}.greeting", String.class));

		// Hash tags keep a multi-key batch on one slot — atomic.
		Map<String, Object> sameSlot = new LinkedHashMap<>();
		sameSlot.put("{demo}.a", "va");
		sameSlot.put("{demo}.b", "vb");
		this.client.string().multiSet(sameSlot);
		log.info("cluster demo: hash-tag multiSet wrote 2 keys on one slot");

		// Implicit multi-key across slots is rejected atomically.
		Map<String, Object> crossSlot = new LinkedHashMap<>();
		crossSlot.put("plain-a", "va");
		crossSlot.put("plain-b", "vb");
		try {
			this.client.string().multiSet(crossSlot);
		}
		catch (CrossSlotException ex) {
			log.info("cluster demo: implicit cross-slot multiSet rejected as expected: {}", ex.getMessage());
		}

		// The explicit opt-in for cross-slot batches.
		this.client.string().multiSetAcrossSlots(crossSlot);
		log.info("cluster demo: multiSetAcrossSlots wrote plain-a='{}' and plain-b='{}'",
				this.client.string().get("plain-a", String.class), this.client.string().get("plain-b", String.class));
	}

}
