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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RedisInfoParserTests {

	@Test
	void keepsOnlyAllowListedTypedValues() {
		String info = "# Server\r\nredis_version:7.4.2\r\nredis_mode:standalone\r\n"
				+ "executable:/private/redis\r\nconfig_file:/private/redis.conf\r\nrequirepass:secret\r\n"
				+ "# Clients\nconnected_clients:12\nblocked_clients:not-a-number\n"
				+ "# Memory\nused_memory:1024\nmem_fragmentation_ratio:1.25\nmaxmemory_policy:noeviction\n"
				+ "# Replication\nrole:master\nmaster_link_status:up\n"
				+ "# Keyspace\ndb0:keys=10,expires=4,avg_ttl=1000\n";
		ServerInfo parsed = new RedisInfoParser().parse(info);
		assertThat(parsed.getRedisVersion()).isEqualTo("7.4.2");
		assertThat(parsed.getRedisMode()).isEqualTo("standalone");
		assertThat(parsed.getRole()).isEqualTo("master");
		assertThat(parsed.getMasterLinkStatus()).isEqualTo("up");
		assertThat(parsed.getNumbers()).containsEntry("connected_clients", 12L)
			.containsEntry("used_memory", 1024L)
			.doesNotContainKey("blocked_clients")
			.doesNotContainKey("maxmemory_policy");
		assertThat(parsed.getRatios()).containsEntry("mem_fragmentation_ratio", 1.25);
		assertThat(parsed.getKeyspace().get(0).getKeys()).isEqualTo(10);
		assertThat(parsed.getKeyspace().get(0).getExpires()).isEqualTo(4);
		assertThat(parsed.toString()).doesNotContain("secret", "/private");
	}

	@Test
	void untrustedEnumValuesBecomeUnknownAndNumericOverflowIsIgnored() {
		ServerInfo parsed = new RedisInfoParser().parse("redis_mode:unknown-mode\nrole:role with spaces\n"
				+ "redis_version:<script>\nused_memory:999999999999999999999\nmem_fragmentation_ratio:NaN\n");
		assertThat(parsed.getRedisMode()).isEqualTo("unknown");
		assertThat(parsed.getRole()).isEqualTo("unknown");
		assertThat(parsed.getRedisVersion()).isEqualTo("unknown");
		assertThat(parsed.getNumbers()).isEmpty();
		assertThat(parsed.getRatios()).isEmpty();
	}

}
