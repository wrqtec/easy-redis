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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RedisTopologyParserTests {

	@Test
	void clusterParserKeepsOnlyAllowlistedFieldsAndBoundedResponses() {
		ClusterStatus status = RedisClusterParser
			.info("cluster_state:ok\ncluster_known_nodes:3\nsecret:value\n" + "cluster_slots_assigned:bad\n");
		assertThat(status.getState()).isEqualTo("ok");
		assertThat(status.getNumbers()).hasSize(1).containsEntry("cluster_known_nodes", 3L);
		assertThatThrownBy(() -> RedisClusterParser.info(new String(new char[1_048_577])))
			.isInstanceOf(IllegalArgumentException.class);

		List<ClusterNode> nodes = RedisClusterParser
			.nodes("abc123 127.0.0.1:7001@17001 myself,master - 0 1 1 connected 0-100 102-200\n", "fallback");
		assertThat(nodes).singleElement().satisfies(node -> {
			assertThat(node.getHost()).isEqualTo("127.0.0.1");
			assertThat(node.getPort()).isEqualTo(7001);
			assertThat(node.getSlots()).containsExactly("0-100", "102-200");
		});
	}

	@Test
	void sentinelParserDoesNotExposeRawMapsOrUnexpectedStrings() {
		Map<String, String> master = new LinkedHashMap<>();
		master.put("name", "mymaster");
		master.put("ip", "127.0.0.1");
		master.put("port", "6379");
		master.put("num-other-sentinels", "2");
		master.put("auth-pass", "must-not-leak");
		SentinelSnapshot snapshot = RedisSentinelParser.snapshot(Collections.singletonList(master),
				Collections.emptyMap(), Collections.emptyMap());
		assertThat(snapshot.getMasters()).singleElement().satisfies(node -> {
			assertThat(node.getName()).isEqualTo("mymaster");
			assertThat(node.getNumbers()).hasSize(1).containsEntry("num-other-sentinels", 2L);
		});
		assertThat(snapshot.toString()).doesNotContain("must-not-leak", "auth-pass");
	}

}
