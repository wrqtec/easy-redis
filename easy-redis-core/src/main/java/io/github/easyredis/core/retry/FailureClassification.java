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
package io.github.easyredis.core.retry;

/**
 * How a failure relates to command dispatch. Retrying is only ever considered for
 * {@link #FAILED_BEFORE_SEND FAILED_BEFORE_SEND} — a command that provably never reached
 * the server. A dispatched command whose outcome is unknown is never replayed (ADR-11).
 *
 * @author Easy Redis contributors
 */
public enum FailureClassification {

	/**
	 * The failure happened before the command was written to the transport: connection
	 * acquisition failed, the backpressure guard rejected the call, or the client was
	 * already closed. Re-issuing the command cannot duplicate a server-side effect.
	 */
	FAILED_BEFORE_SEND,

	/**
	 * The command was dispatched, or dispatch state cannot be proven otherwise. The
	 * server may or may not have applied it; replay is forbidden.
	 */
	RESULT_UNKNOWN

}
