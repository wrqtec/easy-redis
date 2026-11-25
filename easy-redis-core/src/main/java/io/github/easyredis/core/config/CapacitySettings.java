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
package io.github.easyredis.core.config;

import java.time.Duration;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/**
 * Immutable admission-control capacities. These bounds are the fail-fast contract: the
 * queue is finite, overflow is rejected with an error code, and there is no "unlimited".
 * Defaults: 1024 commands in flight, 1024 waiting callers, 64 MiB of queued command
 * payload per instance.
 *
 * @author Easy Redis contributors
 */
public final class CapacitySettings {

	/**
	 * Default maximum commands concurrently dispatched to the transport.
	 */
	public static final int DEFAULT_MAX_IN_FLIGHT = 1024;

	/**
	 * Default maximum callers waiting for an admission permit.
	 */
	public static final int DEFAULT_MAX_WAITING_CALLERS = 1024;

	/**
	 * Default maximum queued command payload, in bytes (64 MiB).
	 */
	public static final long DEFAULT_MAX_QUEUED_BYTES = 64L * 1024 * 1024;

	/**
	 * Default maximum dedicated connections for blocking commands.
	 */
	public static final int DEFAULT_MAX_BLOCKING_CONNECTIONS = 4;

	/**
	 * Default maximum commands per pipeline batch.
	 */
	public static final int DEFAULT_MAX_PIPELINE_COMMANDS = 1000;

	/**
	 * Default maximum queued payload per pipeline batch, in bytes (8 MiB).
	 */
	public static final long DEFAULT_MAX_PIPELINE_BYTES = 8L * 1024 * 1024;

	/**
	 * Default maximum dedicated connections for pipelines.
	 */
	public static final int DEFAULT_MAX_PIPELINE_CONNECTIONS = 8;

	/**
	 * Default total deadline for one pipeline flush (10 seconds).
	 */
	public static final Duration DEFAULT_PIPELINE_DEADLINE = Duration.ofSeconds(10);

	/**
	 * Default maximum buffered messages per Pub/Sub listener.
	 */
	public static final int DEFAULT_MAX_PUBSUB_MESSAGES_PER_LISTENER = 1024;

	/**
	 * Default maximum buffered Pub/Sub payload bytes per instance (8 MiB).
	 */
	public static final long DEFAULT_MAX_PUBSUB_QUEUED_BYTES = 8L * 1024 * 1024;

	/**
	 * Default number of Pub/Sub dispatch threads per instance.
	 */
	public static final int DEFAULT_PUBSUB_THREADS = 4;

	private static final CapacitySettings DEFAULT = builder().build();

	private final int maxInFlight;

	private final int maxWaitingCallers;

	private final long maxQueuedBytes;

	private final int maxBlockingConnections;

	private final int maxPipelineCommands;

	private final long maxPipelineBytes;

	private final int maxPipelineConnections;

	private final Duration pipelineDeadline;

	private final int maxPubSubMessagesPerListener;

	private final long maxPubSubQueuedBytes;

	private final int pubSubThreads;

	private CapacitySettings(Builder builder) {
		this.maxInFlight = builder.maxInFlight;
		this.maxWaitingCallers = builder.maxWaitingCallers;
		this.maxQueuedBytes = builder.maxQueuedBytes;
		this.maxBlockingConnections = builder.maxBlockingConnections;
		this.maxPipelineCommands = builder.maxPipelineCommands;
		this.maxPipelineBytes = builder.maxPipelineBytes;
		this.maxPipelineConnections = builder.maxPipelineConnections;
		this.pipelineDeadline = builder.pipelineDeadline;
		this.maxPubSubMessagesPerListener = builder.maxPubSubMessagesPerListener;
		this.maxPubSubQueuedBytes = builder.maxPubSubQueuedBytes;
		this.pubSubThreads = builder.pubSubThreads;
	}

	/**
	 * Return the default capacities.
	 * @return the defaults
	 */
	public static CapacitySettings defaults() {
		return DEFAULT;
	}

	/**
	 * Start a builder pre-initialized with defaults.
	 * @return a new builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Return the maximum commands concurrently dispatched to the transport.
	 * @return max in flight
	 */
	public int getMaxInFlight() {
		return this.maxInFlight;
	}

	/**
	 * Return the maximum callers waiting for an admission permit.
	 * @return max waiting callers
	 */
	public int getMaxWaitingCallers() {
		return this.maxWaitingCallers;
	}

	/**
	 * Return the maximum queued command payload in bytes.
	 * @return max queued bytes
	 */
	public long getMaxQueuedBytes() {
		return this.maxQueuedBytes;
	}

	/**
	 * Return the maximum dedicated connections for blocking commands.
	 * @return max blocking connections
	 */
	public int getMaxBlockingConnections() {
		return this.maxBlockingConnections;
	}

	/**
	 * Return the maximum commands per pipeline batch.
	 * @return max pipeline commands
	 */
	public int getMaxPipelineCommands() {
		return this.maxPipelineCommands;
	}

	/**
	 * Return the maximum queued payload per pipeline batch in bytes.
	 * @return max pipeline bytes
	 */
	public long getMaxPipelineBytes() {
		return this.maxPipelineBytes;
	}

	/**
	 * Return the maximum dedicated connections for pipelines.
	 * @return max pipeline connections
	 */
	public int getMaxPipelineConnections() {
		return this.maxPipelineConnections;
	}

	/**
	 * Return the default total deadline for one pipeline flush.
	 * @return the pipeline deadline
	 */
	public Duration getPipelineDeadline() {
		return this.pipelineDeadline;
	}

	/**
	 * Return the maximum buffered messages per Pub/Sub listener.
	 * @return max messages per listener
	 */
	public int getMaxPubSubMessagesPerListener() {
		return this.maxPubSubMessagesPerListener;
	}

	/**
	 * Return the maximum buffered Pub/Sub payload bytes per instance.
	 * @return max Pub/Sub queued bytes
	 */
	public long getMaxPubSubQueuedBytes() {
		return this.maxPubSubQueuedBytes;
	}

	/**
	 * Return the number of Pub/Sub dispatch threads per instance.
	 * @return Pub/Sub dispatch threads
	 */
	public int getPubSubThreads() {
		return this.pubSubThreads;
	}

	/**
	 * Builder for {@link CapacitySettings}.
	 */
	public static final class Builder {

		private int maxInFlight = DEFAULT_MAX_IN_FLIGHT;

		private int maxWaitingCallers = DEFAULT_MAX_WAITING_CALLERS;

		private long maxQueuedBytes = DEFAULT_MAX_QUEUED_BYTES;

		private int maxBlockingConnections = DEFAULT_MAX_BLOCKING_CONNECTIONS;

		private int maxPipelineCommands = DEFAULT_MAX_PIPELINE_COMMANDS;

		private long maxPipelineBytes = DEFAULT_MAX_PIPELINE_BYTES;

		private int maxPipelineConnections = DEFAULT_MAX_PIPELINE_CONNECTIONS;

		private Duration pipelineDeadline = DEFAULT_PIPELINE_DEADLINE;

		private int maxPubSubMessagesPerListener = DEFAULT_MAX_PUBSUB_MESSAGES_PER_LISTENER;

		private long maxPubSubQueuedBytes = DEFAULT_MAX_PUBSUB_QUEUED_BYTES;

		private int pubSubThreads = DEFAULT_PUBSUB_THREADS;

		/**
		 * Set max buffered messages per Pub/Sub listener.
		 * @param maxPubSubMessagesPerListener must be positive
		 * @return this builder
		 */
		public Builder maxPubSubMessagesPerListener(int maxPubSubMessagesPerListener) {
			this.maxPubSubMessagesPerListener = maxPubSubMessagesPerListener;
			return this;
		}

		/**
		 * Set max buffered Pub/Sub payload bytes per instance.
		 * @param maxPubSubQueuedBytes must be positive
		 * @return this builder
		 */
		public Builder maxPubSubQueuedBytes(long maxPubSubQueuedBytes) {
			this.maxPubSubQueuedBytes = maxPubSubQueuedBytes;
			return this;
		}

		/**
		 * Set the number of Pub/Sub dispatch threads per instance.
		 * @param pubSubThreads must be positive
		 * @return this builder
		 */
		public Builder pubSubThreads(int pubSubThreads) {
			this.pubSubThreads = pubSubThreads;
			return this;
		}

		private Builder() {
		}

		/**
		 * Set max in-flight commands.
		 * @param maxInFlight must be positive
		 * @return this builder
		 */
		public Builder maxInFlight(int maxInFlight) {
			this.maxInFlight = maxInFlight;
			return this;
		}

		/**
		 * Set max waiting callers.
		 * @param maxWaitingCallers must be positive
		 * @return this builder
		 */
		public Builder maxWaitingCallers(int maxWaitingCallers) {
			this.maxWaitingCallers = maxWaitingCallers;
			return this;
		}

		/**
		 * Set max queued bytes.
		 * @param maxQueuedBytes must be positive
		 * @return this builder
		 */
		public Builder maxQueuedBytes(long maxQueuedBytes) {
			this.maxQueuedBytes = maxQueuedBytes;
			return this;
		}

		/**
		 * Set max dedicated blocking connections.
		 * @param maxBlockingConnections must be positive
		 * @return this builder
		 */
		public Builder maxBlockingConnections(int maxBlockingConnections) {
			this.maxBlockingConnections = maxBlockingConnections;
			return this;
		}

		/**
		 * Set max commands per pipeline batch.
		 * @param maxPipelineCommands must be positive
		 * @return this builder
		 */
		public Builder maxPipelineCommands(int maxPipelineCommands) {
			this.maxPipelineCommands = maxPipelineCommands;
			return this;
		}

		/**
		 * Set max queued payload per pipeline batch in bytes.
		 * @param maxPipelineBytes must be positive
		 * @return this builder
		 */
		public Builder maxPipelineBytes(long maxPipelineBytes) {
			this.maxPipelineBytes = maxPipelineBytes;
			return this;
		}

		/**
		 * Set max dedicated pipeline connections.
		 * @param maxPipelineConnections must be positive
		 * @return this builder
		 */
		public Builder maxPipelineConnections(int maxPipelineConnections) {
			this.maxPipelineConnections = maxPipelineConnections;
			return this;
		}

		/**
		 * Set the default total deadline for one pipeline flush.
		 * @param pipelineDeadline must be positive
		 * @return this builder
		 */
		public Builder pipelineDeadline(Duration pipelineDeadline) {
			this.pipelineDeadline = pipelineDeadline;
			return this;
		}

		/**
		 * Build and validate.
		 * @return validated settings
		 */
		public CapacitySettings build() {
			if (this.maxInFlight < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.max-in-flight must be >= 1, got " + this.maxInFlight);
			}
			if (this.maxWaitingCallers < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.max-waiting-callers must be >= 1, got " + this.maxWaitingCallers);
			}
			if (this.maxQueuedBytes < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.max-queued-bytes must be >= 1, got " + this.maxQueuedBytes);
			}
			if (this.maxBlockingConnections < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.max-blocking-connections must be >= 1, got " + this.maxBlockingConnections);
			}
			if (this.maxPipelineCommands < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.max-pipeline-commands must be >= 1, got " + this.maxPipelineCommands);
			}
			if (this.maxPipelineBytes < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.max-pipeline-bytes must be >= 1, got " + this.maxPipelineBytes);
			}
			if (this.maxPipelineConnections < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.max-pipeline-connections must be >= 1, got " + this.maxPipelineConnections);
			}
			if (this.pipelineDeadline == null || this.pipelineDeadline.isZero() || this.pipelineDeadline.isNegative()) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.pipeline-deadline must be a positive duration");
			}
			if (this.maxPubSubMessagesPerListener < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.max-pubsub-messages-per-listener must be >= 1, got "
								+ this.maxPubSubMessagesPerListener);
			}
			if (this.maxPubSubQueuedBytes < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.max-pubsub-queued-bytes must be >= 1, got " + this.maxPubSubQueuedBytes);
			}
			if (this.pubSubThreads < 1) {
				throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_CAPACITY,
						"capacity.pubsub-threads must be >= 1, got " + this.pubSubThreads);
			}
			return new CapacitySettings(this);
		}

	}

}
