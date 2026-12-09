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
package io.github.easyredis.monitor;

import java.time.Instant;

/** Current collection state with the last known-good server snapshot, if any. */
public final class ServerMonitorSnapshot {

	public enum Status {

		EMPTY, UP, STALE

	}

	private final String instanceName;

	private final Status status;

	private final ServerSnapshot server;

	private final Instant lastSuccess;

	private final Instant lastAttempt;

	private final String errorType;

	ServerMonitorSnapshot(String instanceName, Status status, ServerSnapshot server, Instant lastSuccess,
			Instant lastAttempt, String errorType) {
		this.instanceName = instanceName;
		this.status = status;
		this.server = server;
		this.lastSuccess = lastSuccess;
		this.lastAttempt = lastAttempt;
		this.errorType = errorType;
	}

	static ServerMonitorSnapshot from(String name, CollectionSnapshot<ServerSnapshot> snapshot) {
		return new ServerMonitorSnapshot(name, Status.valueOf(snapshot.getStatus().name()), snapshot.getLastValue(),
				snapshot.getLastSuccess(), snapshot.getLastAttempt(), snapshot.getErrorType());
	}

	public String getInstanceName() {
		return this.instanceName;
	}

	public Status getStatus() {
		return this.status;
	}

	public ServerSnapshot getServer() {
		return this.server;
	}

	public Instant getLastSuccess() {
		return this.lastSuccess;
	}

	public Instant getLastAttempt() {
		return this.lastAttempt;
	}

	public String getErrorType() {
		return this.errorType;
	}

}
