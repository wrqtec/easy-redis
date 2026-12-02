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
package io.github.easyredis.core.config.spec;

import java.time.Duration;

/**
 * Bindable settings for the shared Lettuce client resources. Changing these values
 * prepares a new managed resource set; it never rebuilds Redis connections.
 *
 * @author Easy Redis contributors
 */
public class ClientResourcesSpec {

	private Integer ioThreads;

	private Integer computationThreads;

	private Duration shutdownQuietPeriod;

	private Duration shutdownTimeout;

	public Integer getIoThreads() {
		return this.ioThreads;
	}

	public void setIoThreads(Integer ioThreads) {
		this.ioThreads = ioThreads;
	}

	public Integer getComputationThreads() {
		return this.computationThreads;
	}

	public void setComputationThreads(Integer computationThreads) {
		this.computationThreads = computationThreads;
	}

	public Duration getShutdownQuietPeriod() {
		return this.shutdownQuietPeriod;
	}

	public void setShutdownQuietPeriod(Duration shutdownQuietPeriod) {
		this.shutdownQuietPeriod = shutdownQuietPeriod;
	}

	public Duration getShutdownTimeout() {
		return this.shutdownTimeout;
	}

	public void setShutdownTimeout(Duration shutdownTimeout) {
		this.shutdownTimeout = shutdownTimeout;
	}

}
