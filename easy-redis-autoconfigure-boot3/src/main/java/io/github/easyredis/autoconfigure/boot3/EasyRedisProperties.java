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
package io.github.easyredis.autoconfigure.boot3;

import io.github.easyredis.core.config.spec.EasyRedisSpec;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties bound under {@code easy.redis}. The whole property tree binds
 * into the shared {@link EasyRedisSpec} DTO and is then validated and converted by the
 * core {@code SpecConverter}; binding performs no validation itself and never touches
 * Redis.
 *
 * <p>
 * Top-level fields describe the implicit {@code default} instance (created only when at
 * least {@code mode}, {@code nodes} or {@code sentinel} is present at top level); named
 * instances live under {@code easy.redis.instances.<name>} and never inherit top-level
 * values.
 *
 * @author Easy Redis contributors
 */
@ConfigurationProperties("easy.redis")
public class EasyRedisProperties extends EasyRedisSpec {

}
