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
package io.github.easyredis.core.admin;

/**
 * SPI persisting management-plane audit events. Implementations may keep a local
 * append-only buffer and forward to a SIEM asynchronously, but {@link #record record}
 * must only return once the event is durable enough for the implementation's documented
 * guarantee; throwing means the event was not persisted.
 *
 * <p>
 * Audit availability gates the management plane: when an INTENT cannot be recorded the
 * operation is forbidden, and when an OUTCOME cannot be recorded — not even as UNKNOWN —
 * the caller receives
 * {@link io.github.easyredis.core.exception.AuditUnavailableException}. Business traffic
 * is never audited through this sink; business auditing is a separate, default-off
 * concern.
 *
 * @author Easy Redis contributors
 */
public interface AuditEventSink {

	/**
	 * Persist one event.
	 * @param event the event, never containing raw keys, values or credentials
	 * @throws Exception when the event could not be persisted
	 */
	void record(AuditEvent event) throws Exception;

}
