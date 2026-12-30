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
package io.github.easyredis.core.ops;

import java.util.List;
import java.util.Map;

/**
 * Resolved outcome of a pipeline batch: one entry per enqueued command, in enqueue order.
 * Entries resolve independently — a failed command never fails the whole batch.
 *
 * @author Easy Redis contributors
 */
public interface PipelineResult {

	/**
	 * Return the number of commands in the batch.
	 * @return the batch size
	 */
	int size();

	/**
	 * Return the outcome of one command.
	 * @param handle the enqueue handle
	 * @return the outcome, never {@code null} once the result exists
	 */
	PipelineOutcome outcome(PipelineHandle handle);

	/**
	 * Return the value of a successful command.
	 * @param handle the enqueue handle
	 * @param type the expected value type
	 * @param <T> value type
	 * @return the value
	 * @throws IllegalStateException when the outcome is not
	 * {@link PipelineOutcome#SUCCESS SUCCESS}
	 */
	<T> T value(PipelineHandle handle, Class<T> type);

	/**
	 * Return the error of a failed or unknown command, or {@code null}.
	 * @param handle the enqueue handle
	 * @return the error, if any
	 */
	Throwable error(PipelineHandle handle);

	/**
	 * Return the routing label of the node this command was sent to (design §8.6): the
	 * cluster node id owning the command's hash slot in cluster mode, the remote address
	 * of the borrowed connection in standalone/sentinel mode, or {@code "unknown"} when
	 * neither could be determined.
	 * @param handle the enqueue handle
	 * @return the routing label, never {@code null}
	 */
	String node(PipelineHandle handle);

	/**
	 * Group the handles of this batch by their routing node, in first-seen node order.
	 * Lets callers locate the per-node portion of a partially failed batch. Outside
	 * cluster mode every entry shares the single connection's node label.
	 * @return an immutable map of routing label to immutable handle lists
	 */
	Map<String, List<PipelineHandle>> groupByNode();

	/**
	 * Return the number of successful commands.
	 * @return success count
	 */
	int successCount();

	/**
	 * Whether every command resolved to {@link PipelineOutcome#SUCCESS SUCCESS} or
	 * {@link PipelineOutcome#FAILED FAILED} — i.e. nothing is
	 * {@link PipelineOutcome#NOT_SENT NOT_SENT} or {@link PipelineOutcome#UNKNOWN
	 * UNKNOWN}. When {@code false}, some commands have an ambiguous execution state and
	 * must not be blindly replayed.
	 * @return {@code true} when fully resolved
	 */
	boolean isFullyResolved();

}
