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

/**
 * Per-command outcome of a pipeline batch. The distinction between {@link #NOT_SENT
 * NOT_SENT} and {@link #UNKNOWN UNKNOWN} is the retry contract: {@code NOT_SENT} commands
 * provably never left the client and may be replayed; {@code UNKNOWN} commands were
 * flushed and may or may not have executed — replaying them blindly can duplicate
 * effects.
 *
 * @author Easy Redis contributors
 */
public enum PipelineOutcome {

	/**
	 * The command executed and its value is available.
	 */
	SUCCESS,

	/**
	 * The command was dispatched and Redis returned an error (or decoding failed). The
	 * error is available.
	 */
	FAILED,

	/**
	 * The pipeline was discarded before the flush: this command provably never left the
	 * client and may be replayed safely.
	 */
	NOT_SENT,

	/**
	 * The command was flushed but its completion could not be observed before the
	 * deadline. It may or may not have executed; do not blindly replay it.
	 */
	UNKNOWN

}
