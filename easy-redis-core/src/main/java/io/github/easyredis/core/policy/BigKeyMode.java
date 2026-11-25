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
package io.github.easyredis.core.policy;

/**
 * How the BigKey guard reacts when a threshold is exceeded.
 *
 * @author Easy Redis contributors
 */
public enum BigKeyMode {

	/**
	 * No checks are performed.
	 */
	OFF,

	/**
	 * The write is accepted and the violation is reported through
	 * {@link BigKeyWarningListener}.
	 */
	WARN,

	/**
	 * The write is rejected with
	 * {@link io.github.easyredis.core.exception.BigKeyRejectedException}.
	 */
	REJECT

}
