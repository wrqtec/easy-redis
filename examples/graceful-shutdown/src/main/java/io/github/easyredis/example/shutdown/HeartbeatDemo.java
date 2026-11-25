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
package io.github.easyredis.example.shutdown;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.scope.EasyRedisWorkScope;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Writes a heartbeat through a client {@link EasyRedisWorkScope} every 100&nbsp;ms. Work
 * captured in a scope is exactly what the graceful shutdown drains: when the container
 * stops, the client first stops accepting new work, waits for captured work to complete
 * (bounded by {@code easy.redis.shutdown.drain-timeout}) and only then closes its
 * connections. Once the client is closed the heartbeat loop observes the failure and
 * exits.
 *
 * @author Easy Redis contributors
 */
@Component
@ConditionalOnProperty(name = "example.shutdown.demo.enabled", matchIfMissing = true)
public class HeartbeatDemo implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(HeartbeatDemo.class);

	private final EasyRedisClient client;

	private final AtomicBoolean running = new AtomicBoolean(true);

	private Thread heartbeat;

	public HeartbeatDemo(EasyRedisClient client) {
		this.client = client;
	}

	@Override
	public void run(ApplicationArguments args) {
		this.client.string().set("status", "ready");
		this.heartbeat = new Thread(this::heartbeatLoop, "example-shutdown-heartbeat");
		this.heartbeat.setDaemon(true);
		this.heartbeat.start();
		log.info("graceful shutdown demo: heartbeat started; send SIGTERM to observe the drain");
	}

	private void heartbeatLoop() {
		while (this.running.get()) {
			try (EasyRedisWorkScope scope = this.client.openScope()) {
				this.client.string().set("heartbeat", Instant.now().toString());
				Thread.sleep(100);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return;
			}
			catch (RuntimeException ex) {
				// Client stopped accepting work or is closed — shutdown is in progress.
				log.info("graceful shutdown demo: heartbeat stops ({})", ex.getMessage());
				return;
			}
		}
	}

	/**
	 * Whether the heartbeat loop is still alive.
	 * @return true while heartbeats are being written
	 */
	public boolean isHeartbeatAlive() {
		Thread thread = this.heartbeat;
		return thread != null && thread.isAlive();
	}

}
