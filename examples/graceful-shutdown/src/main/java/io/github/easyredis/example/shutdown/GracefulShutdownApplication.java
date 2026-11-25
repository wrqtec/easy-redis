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

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Graceful shutdown example: a heartbeat keeps writing through a client work scope while
 * the application runs. On {@code SIGTERM}/context close the Easy Redis lifecycle bean
 * stops the clients gracefully — new commands are rejected, in-flight work drains within
 * {@code easy.redis.shutdown.drain-timeout}, and only then are the connections closed.
 * Spring lifecycle phases guarantee web ingress drains first.
 *
 * @author Easy Redis contributors
 */
@SpringBootApplication
public class GracefulShutdownApplication {

	public static void main(String[] args) {
		SpringApplication.run(GracefulShutdownApplication.class, args);
	}

}
