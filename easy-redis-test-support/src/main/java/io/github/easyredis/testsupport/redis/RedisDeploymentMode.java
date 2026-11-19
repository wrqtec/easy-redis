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
package io.github.easyredis.testsupport.redis;

/**
 * Redis deployment shapes supported by the integration-test contract.
 *
 * @author Easy Redis contributors
 */
public enum RedisDeploymentMode {

	/** A single Redis server. */
	STANDALONE(1, 0, 0),

	/** One master and one replica, without automatic failover. */
	MASTER_REPLICA(1, 1, 0),

	/** One master, two replicas and a three-node Sentinel quorum. */
	SENTINEL(1, 2, 3),

	/** Three masters, each with one replica, covering all hash slots. */
	CLUSTER(3, 3, 0);

	private final int masterCount;

	private final int replicaCount;

	private final int sentinelCount;

	RedisDeploymentMode(int masterCount, int replicaCount, int sentinelCount) {
		this.masterCount = masterCount;
		this.replicaCount = replicaCount;
		this.sentinelCount = sentinelCount;
	}

	/**
	 * Return the number of masters created by the standard fixture.
	 * @return the master count
	 */
	public int getMasterCount() {
		return this.masterCount;
	}

	/**
	 * Return the number of replicas created by the standard fixture.
	 * @return the replica count
	 */
	public int getReplicaCount() {
		return this.replicaCount;
	}

	/**
	 * Return the number of Sentinels created by the standard fixture.
	 * @return the Sentinel count
	 */
	public int getSentinelCount() {
		return this.sentinelCount;
	}

	/**
	 * Return the number of Redis and Sentinel containers in the fixture.
	 * @return the total node count
	 */
	public int getNodeCount() {
		return this.masterCount + this.replicaCount + this.sentinelCount;
	}

}
