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
 * Binding DTO for admission-control capacities. This is a binding DTO, not the runtime
 * model — {@code null} fields fall back to
 * {@link io.github.easyredis.core.config.CapacitySettings} defaults during conversion.
 * Field names mirror {@code CapacitySettings} one-to-one so the property model cannot
 * drift from the fail-fast contract.
 *
 * @author Easy Redis contributors
 */
public class CapacitySpec {

	/**
	 * Maximum commands concurrently dispatched to the transport.
	 */
	private Integer maxInFlight;

	/**
	 * Maximum callers waiting for an admission permit.
	 */
	private Integer maxWaitingCallers;

	/**
	 * Maximum queued command payload, in bytes.
	 */
	private Long maxQueuedBytes;

	/**
	 * Maximum dedicated connections for blocking commands.
	 */
	private Integer maxBlockingConnections;

	/**
	 * Maximum commands per pipeline batch.
	 */
	private Integer maxPipelineCommands;

	/**
	 * Maximum bytes per pipeline batch.
	 */
	private Long maxPipelineBytes;

	/**
	 * Maximum dedicated pipeline connections.
	 */
	private Integer maxPipelineConnections;

	/**
	 * Deadline for one pipeline batch; bound natively by the Boot {@code Binder}.
	 */
	private Duration pipelineDeadline;

	/**
	 * Maximum queued pub/sub messages per listener.
	 */
	private Integer maxPubSubMessagesPerListener;

	/**
	 * Maximum queued pub/sub payload, in bytes.
	 */
	private Long maxPubSubQueuedBytes;

	/**
	 * Pub/sub dispatcher threads.
	 */
	private Integer pubSubThreads;

	/**
	 * @return max in-flight commands, or {@code null} for the default
	 */
	public Integer getMaxInFlight() {
		return this.maxInFlight;
	}

	/**
	 * @param maxInFlight max in-flight commands
	 */
	public void setMaxInFlight(Integer maxInFlight) {
		this.maxInFlight = maxInFlight;
	}

	/**
	 * @return max waiting callers, or {@code null} for the default
	 */
	public Integer getMaxWaitingCallers() {
		return this.maxWaitingCallers;
	}

	/**
	 * @param maxWaitingCallers max waiting callers
	 */
	public void setMaxWaitingCallers(Integer maxWaitingCallers) {
		this.maxWaitingCallers = maxWaitingCallers;
	}

	/**
	 * @return max queued payload bytes, or {@code null} for the default
	 */
	public Long getMaxQueuedBytes() {
		return this.maxQueuedBytes;
	}

	/**
	 * @param maxQueuedBytes max queued payload bytes
	 */
	public void setMaxQueuedBytes(Long maxQueuedBytes) {
		this.maxQueuedBytes = maxQueuedBytes;
	}

	/**
	 * @return max blocking connections, or {@code null} for the default
	 */
	public Integer getMaxBlockingConnections() {
		return this.maxBlockingConnections;
	}

	/**
	 * @param maxBlockingConnections max blocking connections
	 */
	public void setMaxBlockingConnections(Integer maxBlockingConnections) {
		this.maxBlockingConnections = maxBlockingConnections;
	}

	/**
	 * @return max commands per pipeline, or {@code null} for the default
	 */
	public Integer getMaxPipelineCommands() {
		return this.maxPipelineCommands;
	}

	/**
	 * @param maxPipelineCommands max commands per pipeline
	 */
	public void setMaxPipelineCommands(Integer maxPipelineCommands) {
		this.maxPipelineCommands = maxPipelineCommands;
	}

	/**
	 * @return max bytes per pipeline, or {@code null} for the default
	 */
	public Long getMaxPipelineBytes() {
		return this.maxPipelineBytes;
	}

	/**
	 * @param maxPipelineBytes max bytes per pipeline
	 */
	public void setMaxPipelineBytes(Long maxPipelineBytes) {
		this.maxPipelineBytes = maxPipelineBytes;
	}

	/**
	 * @return max pipeline connections, or {@code null} for the default
	 */
	public Integer getMaxPipelineConnections() {
		return this.maxPipelineConnections;
	}

	/**
	 * @param maxPipelineConnections max pipeline connections
	 */
	public void setMaxPipelineConnections(Integer maxPipelineConnections) {
		this.maxPipelineConnections = maxPipelineConnections;
	}

	/**
	 * @return the pipeline batch deadline, or {@code null} for the default
	 */
	public Duration getPipelineDeadline() {
		return this.pipelineDeadline;
	}

	/**
	 * @param pipelineDeadline the pipeline batch deadline
	 */
	public void setPipelineDeadline(Duration pipelineDeadline) {
		this.pipelineDeadline = pipelineDeadline;
	}

	/**
	 * @return max queued pub/sub messages per listener, or {@code null} for the default
	 */
	public Integer getMaxPubSubMessagesPerListener() {
		return this.maxPubSubMessagesPerListener;
	}

	/**
	 * @param maxPubSubMessagesPerListener max queued pub/sub messages per listener
	 */
	public void setMaxPubSubMessagesPerListener(Integer maxPubSubMessagesPerListener) {
		this.maxPubSubMessagesPerListener = maxPubSubMessagesPerListener;
	}

	/**
	 * @return max queued pub/sub payload bytes, or {@code null} for the default
	 */
	public Long getMaxPubSubQueuedBytes() {
		return this.maxPubSubQueuedBytes;
	}

	/**
	 * @param maxPubSubQueuedBytes max queued pub/sub payload bytes
	 */
	public void setMaxPubSubQueuedBytes(Long maxPubSubQueuedBytes) {
		this.maxPubSubQueuedBytes = maxPubSubQueuedBytes;
	}

	/**
	 * @return pub/sub dispatcher threads, or {@code null} for the default
	 */
	public Integer getPubSubThreads() {
		return this.pubSubThreads;
	}

	/**
	 * @param pubSubThreads pub/sub dispatcher threads
	 */
	public void setPubSubThreads(Integer pubSubThreads) {
		this.pubSubThreads = pubSubThreads;
	}

}
