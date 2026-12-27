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
package io.github.easyredis.autoconfigure.boot4;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

/**
 * Built-in {@link RedisListenerErrorHandler} that logs every listener failure at ERROR
 * level with instance, channel and listener method — never the payload.
 *
 * @author Easy Redis contributors
 */
final class LoggingRedisListenerErrorHandler implements RedisListenerErrorHandler {

	private static final Log logger = LogFactory.getLog(LoggingRedisListenerErrorHandler.class);

	@Override
	public void onError(String instanceName, String channel, String listenerMethod, Throwable error) {
		logger.error("Redis listener '" + listenerMethod + "' failed on channel '" + channel + "' (instance '"
				+ instanceName + "'); message is dropped, subscription continues", error);
	}

}
