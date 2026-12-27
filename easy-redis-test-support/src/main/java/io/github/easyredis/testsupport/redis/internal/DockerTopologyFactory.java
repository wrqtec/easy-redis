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
package io.github.easyredis.testsupport.redis.internal;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import com.github.dockerjava.api.model.ContainerNetwork;
import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisDiagnosticSnapshot;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisFaultController;
import io.github.easyredis.testsupport.redis.RedisNode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisProbeResult;
import io.github.easyredis.testsupport.redis.RedisProbes;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTopology;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.ToxiproxyContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

/** Creates actual Redis processes; no embedded server or Docker substitute. */
public final class DockerTopologyFactory {

	private static final int REDIS_PORT = 6379;

	private static final int SENTINEL_PORT = 26379;

	private static final int TOXIPROXY_CONTROL_PORT = 8474;

	private static final int FIRST_PROXY_PORT = 20000;

	private static final String MASTER_NAME = "easy-redis-master";

	private final RedisTestConfig config;

	private final ResourceStack resources = new ResourceStack();

	private final Map<String, GenericContainer<?>> containers = new LinkedHashMap<>();

	private final Map<String, Proxy> proxies = new LinkedHashMap<>();

	private final String prefix;

	private Network network;

	private ToxiproxyContainer toxiproxy;

	private RedisTopology topology;

	public DockerTopologyFactory(RedisTestConfig config) {
		this.config = config;
		this.prefix = "easy-redis-" + config.getMode().name().toLowerCase(Locale.ROOT).replace('_', '-') + '-'
				+ UUID.randomUUID().toString().substring(0, 8);
	}

	public Started start() {
		try {
			requireDocker();
			this.network = BoundedExecutor.callWithLateResult("create Docker network", this.config.getCommandTimeout(),
					new Callable<Network>() {
						@Override
						public Network call() {
							return Network.newNetwork();
						}
					}, this::closeLateNetwork);
			this.resources.register("docker-network", this.network, null);
			if (this.config.isToxiproxyEnabled()) {
				startToxiproxy();
			}
			createRedisNodes();
			createSentinelsIfNeeded();
			this.topology = RedisTopology.of(this.config.getMode(),
					this.config.getMode() == RedisDeploymentMode.SENTINEL ? MASTER_NAME : null, nodes());
			if (this.config.getMode() == RedisDeploymentMode.CLUSTER) {
				initializeCluster();
			}
			awaitReady(this.topology);
			if (this.config.isToxiproxyEnabled()) {
				createProxies();
				awaitReady(this.topology);
			}
			RedisFaultController faults = new RedisFaultController(this.config, this.topology,
					Collections.unmodifiableMap(this.proxies), Collections.unmodifiableMap(this.containers));
			return new Started(this.topology, this.resources, faults);
		}
		catch (RuntimeException | Error ex) {
			RedisTopology failureTopology = this.topology;
			Map<String, String> logs = this.resources.captureLogs(this.config.getShutdownTimeout());
			writeFailureSnapshot(ex, failureTopology, logs);
			for (Throwable closeFailure : this.resources.closeReverse(this.config.getShutdownTimeout())) {
				ex.addSuppressed(closeFailure);
			}
			throw ex;
		}
	}

	private void closeLateNetwork(Network lateNetwork) {
		BoundedExecutor.run("close late Docker network", this.config.getShutdownTimeout(), lateNetwork::close);
	}

	private void requireDocker() {
		Boolean available = BoundedExecutor.call("Docker availability check", this.config.getCommandTimeout(),
				new Callable<Boolean>() {
					@Override
					public Boolean call() {
						return DockerClientFactory.instance().isDockerAvailable();
					}
				});
		if (!available) {
			throw new IllegalStateException("Docker is required for real Redis integration tests "
					+ "(easy.redis.tests.docker-required=" + this.config.isDockerRequired()
					+ "). No assumption, mock or embedded substitute is permitted.");
		}
	}

	private void startToxiproxy() {
		this.toxiproxy = new ToxiproxyContainer(
				DockerImageName.parse(this.config.getToxiproxyImage()).asCompatibleSubstituteFor("shopify/toxiproxy"))
			.withNetwork(this.network)
			.withNetworkAliases(this.prefix + "-toxiproxy")
			.withStartupTimeout(this.config.getStartupTimeout());
		for (int index = 0; index < this.config.getMode().getNodeCount(); index++) {
			this.toxiproxy.addExposedPort(FIRST_PROXY_PORT + index);
		}
		registerAndStart("toxiproxy", this.toxiproxy);
	}

	private void createRedisNodes() {
		RedisDeploymentMode mode = this.config.getMode();
		createRedis("master-0", RedisNodeRole.MASTER, null, mode == RedisDeploymentMode.CLUSTER);
		if (mode == RedisDeploymentMode.STANDALONE) {
			return;
		}
		if (mode == RedisDeploymentMode.CLUSTER) {
			for (int index = 1; index < mode.getMasterCount(); index++) {
				createRedis("master-" + index, RedisNodeRole.MASTER, null, true);
			}
			for (int index = 0; index < mode.getReplicaCount(); index++) {
				createRedis("replica-" + index, RedisNodeRole.REPLICA, null, true);
			}
			return;
		}
		for (int index = 0; index < mode.getReplicaCount(); index++) {
			createRedis("replica-" + index, RedisNodeRole.REPLICA, alias("master-0"), false);
		}
	}

	private void createRedis(String id, RedisNodeRole role, String masterAlias, boolean cluster) {
		List<String> command = new ArrayList<>();
		Collections.addAll(command, "redis-server", "--bind", "0.0.0.0", "--protected-mode", "no", "--port",
				String.valueOf(REDIS_PORT), "--save", "", "--appendonly", "no");
		if (masterAlias != null) {
			Collections.addAll(command, "--replicaof", masterAlias, String.valueOf(REDIS_PORT));
		}
		if (this.config.getMode() != RedisDeploymentMode.SENTINEL) {
			Collections.addAll(command, "--replica-announce-ip", alias(id), "--replica-announce-port",
					String.valueOf(REDIS_PORT));
		}
		if (cluster) {
			Collections.addAll(command, "--cluster-enabled", "yes", "--cluster-config-file", "nodes.conf",
					"--cluster-node-timeout", "5000", "--cluster-announce-port", String.valueOf(REDIS_PORT),
					"--cluster-announce-bus-port", "16379");
			if (supportsClusterHostnames()) {
				Collections.addAll(command, "--cluster-announce-hostname", alias(id),
						"--cluster-preferred-endpoint-type", "hostname");
			}
		}
		GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(this.config.getRedisImage()))
			.withNetwork(this.network)
			.withNetworkAliases(alias(id))
			.withExposedPorts(REDIS_PORT)
			.withCommand(command.toArray(new String[0]))
			.waitingFor(Wait.forListeningPort().withStartupTimeout(this.config.getStartupTimeout()))
			.withStartupTimeout(this.config.getStartupTimeout());
		this.containers.put(id, container);
		registerAndStart(id, container);
	}

	private void createSentinelsIfNeeded() {
		if (this.config.getMode() != RedisDeploymentMode.SENTINEL) {
			return;
		}
		RedisEndpoint monitoredMaster = containerIp(this.containers.get("master-0"), REDIS_PORT);
		for (int index = 0; index < this.config.getMode().getSentinelCount(); index++) {
			String id = "sentinel-" + index;
			List<String> lines = new ArrayList<>();
			Collections.addAll(lines, "port " + SENTINEL_PORT, "bind 0.0.0.0", "protected-mode no");
			Collections.addAll(lines,
					"sentinel monitor " + MASTER_NAME + ' ' + monitoredMaster.getHost() + ' '
							+ monitoredMaster.getPort() + " 2",
					"sentinel down-after-milliseconds " + MASTER_NAME + " 3000",
					"sentinel failover-timeout " + MASTER_NAME + " 15000",
					"sentinel parallel-syncs " + MASTER_NAME + " 1");
			String script = "printf '%s\\n' '" + String.join("' '", lines)
					+ "' > /tmp/sentinel.conf && exec redis-server /tmp/sentinel.conf --sentinel";
			GenericContainer<?> container = new GenericContainer<>(DockerImageName.parse(this.config.getRedisImage()))
				.withNetwork(this.network)
				.withNetworkAliases(alias(id))
				.withExposedPorts(SENTINEL_PORT)
				.withCommand("sh", "-c", script)
				.waitingFor(Wait.forListeningPort().withStartupTimeout(this.config.getStartupTimeout()))
				.withStartupTimeout(this.config.getStartupTimeout());
			this.containers.put(id, container);
			registerAndStart(id, container);
		}
	}

	private void registerAndStart(String id, GenericContainer<?> container) {
		this.resources.register(id, container, new Callable<String>() {
			@Override
			public String call() {
				return container.getLogs();
			}
		});
		BoundedExecutor.run("start container " + id, this.config.getStartupTimeout(), new Runnable() {
			@Override
			public void run() {
				container.start();
			}
		});
	}

	private boolean supportsClusterHostnames() {
		return redisMajorVersion(this.config.getRedisImage()) >= 7;
	}

	static int redisMajorVersion(String image) {
		int digest = image.indexOf('@');
		if (digest >= 0) {
			image = image.substring(0, digest);
		}
		int colon = image.lastIndexOf(':');
		String version = colon > image.lastIndexOf('/') ? image.substring(colon + 1) : "";
		int end = 0;
		while (end < version.length() && Character.isDigit(version.charAt(end))) {
			end++;
		}
		if (end == 0) {
			return Integer.MAX_VALUE;
		}
		return Integer.parseInt(version.substring(0, end));
	}

	private List<RedisNode> nodes() {
		List<RedisNode> result = new ArrayList<>();
		for (Map.Entry<String, GenericContainer<?>> entry : this.containers.entrySet()) {
			String id = entry.getKey();
			RedisNodeRole role = id.startsWith("sentinel-") ? RedisNodeRole.SENTINEL
					: id.startsWith("replica-") ? RedisNodeRole.REPLICA : RedisNodeRole.MASTER;
			int internalPort = role == RedisNodeRole.SENTINEL ? SENTINEL_PORT : REDIS_PORT;
			GenericContainer<?> container = entry.getValue();
			RedisEndpoint direct = new RedisEndpoint(container.getHost(), container.getMappedPort(internalPort));
			RedisEndpoint containerIp = containerIp(container, internalPort);
			RedisEndpoint internal = usesNumericDiscovery(role) ? containerIp : aliasEndpoint(id, internalPort);
			result.add(new RedisNode(id, role, internal, direct, direct, Collections.singletonList(containerIp)));
		}
		return result;
	}

	private boolean usesNumericDiscovery(RedisNodeRole role) {
		if (this.config.getMode() == RedisDeploymentMode.CLUSTER) {
			return !supportsClusterHostnames();
		}
		// A stopped master's Docker DNS name disappears. Sentinel must retain stable
		// container IPs so it can fail over instead of repeatedly entering tilt.
		return this.config.getMode() == RedisDeploymentMode.SENTINEL;
	}

	private RedisEndpoint aliasEndpoint(String id, int port) {
		return new RedisEndpoint(alias(id), port);
	}

	private RedisEndpoint containerIp(GenericContainer<?> container, int port) {
		for (ContainerNetwork network : container.getContainerInfo().getNetworkSettings().getNetworks().values()) {
			String ipAddress = network.getIpAddress();
			if (ipAddress != null && !ipAddress.trim().isEmpty()) {
				return new RedisEndpoint(ipAddress, port);
			}
		}
		throw new IllegalStateException(
				"Started container has no verified Docker network address: " + container.getDockerImageName());
	}

	private void createProxies() {
		ToxiproxyClient client = new ToxiproxyClient(this.toxiproxy.getHost(),
				this.toxiproxy.getMappedPort(TOXIPROXY_CONTROL_PORT));
		List<RedisNode> proxied = new ArrayList<>();
		int index = 0;
		for (RedisNode node : this.topology.getNodes()) {
			int listenPort = FIRST_PROXY_PORT + index++;
			Proxy proxy = BoundedExecutor.call("create Toxiproxy for " + node.getId(), this.config.getCommandTimeout(),
					new Callable<Proxy>() {
						@Override
						public Proxy call() throws Exception {
							return client.createProxy(thisPrefix() + '-' + node.getId(), "0.0.0.0:" + listenPort,
									node.getInternalEndpoint().toString());
						}

						private String thisPrefix() {
							return DockerTopologyFactory.this.prefix;
						}
					});
			this.proxies.put(node.getId(), proxy);
			RedisEndpoint clientEndpoint = new RedisEndpoint(this.toxiproxy.getHost(),
					this.toxiproxy.getMappedPort(listenPort));
			proxied.add(new RedisNode(node.getId(), node.getRole(), node.getInternalEndpoint(),
					node.getDirectEndpoint(), clientEndpoint, node.getAnnouncedEndpoints()));
		}
		this.topology = RedisTopology.of(this.topology.getMode(), this.topology.getMasterName(), proxied);
	}

	private void initializeCluster() {
		List<String> command = new ArrayList<>();
		Collections.addAll(command, "redis-cli", "--cluster", "create");
		for (String id : this.containers.keySet()) {
			String address = supportsClusterHostnames() ? alias(id) + ':' + REDIS_PORT
					: containerIp(this.containers.get(id), REDIS_PORT).toString();
			command.add(address);
		}
		Collections.addAll(command, "--cluster-replicas", "1", "--cluster-yes");
		GenericContainer<?> master = this.containers.get("master-0");
		Container.ExecResult result = BoundedExecutor.call("initialize Redis Cluster", this.config.getCommandTimeout(),
				new Callable<Container.ExecResult>() {
					@Override
					public Container.ExecResult call() throws Exception {
						return master.execInContainer(command.toArray(new String[0]));
					}
				});
		if (result.getExitCode() != 0) {
			throw new IllegalStateException("redis-cli --cluster create failed with exit " + result.getExitCode()
					+ ": stdout=" + result.getStdout() + ", stderr=" + result.getStderr());
		}
	}

	private void awaitReady(RedisTopology candidate) {
		for (RedisNode node : candidate.getNodes()) {
			BoundedExecutor.await("PING " + node.getId(), this.config.getStartupTimeout(), Duration.ofMillis(250),
					new Callable<Boolean>() {
						@Override
						public Boolean call() {
							return RedisProbes.ping(node.getClientEndpoint(), configProbeTimeout()).isSuccessful();
						}
					});
		}
		if (candidate.getMode() == RedisDeploymentMode.MASTER_REPLICA
				|| candidate.getMode() == RedisDeploymentMode.SENTINEL) {
			awaitReplication(candidate);
		}
		if (candidate.getMode() == RedisDeploymentMode.SENTINEL) {
			awaitSentinel(candidate);
		}
		if (candidate.getMode() == RedisDeploymentMode.CLUSTER) {
			awaitCluster(candidate);
		}
	}

	private Duration configProbeTimeout() {
		return this.config.getProbeTimeout();
	}

	private void awaitReplication(RedisTopology candidate) {
		for (RedisNode replica : candidate.getNodes(RedisNodeRole.REPLICA)) {
			BoundedExecutor.await("replication link " + replica.getId(), this.config.getStartupTimeout(),
					Duration.ofMillis(250), new Callable<Boolean>() {
						@Override
						public Boolean call() {
							RedisProbeResult result = RedisProbes.probe(replica, null,
									DockerTopologyFactory.this.config.getProbeTimeout());
							return result.isSuccessful()
									&& "up".equals(result.getAttributes().get("replication.master_link_status"));
						}
					});
		}
	}

	private void awaitSentinel(RedisTopology candidate) {
		for (RedisNode sentinel : candidate.getNodes(RedisNodeRole.SENTINEL)) {
			BoundedExecutor.await("Sentinel discovery " + sentinel.getId(), this.config.getStartupTimeout(),
					Duration.ofMillis(250), new Callable<Boolean>() {
						@Override
						public Boolean call() {
							InetSocketAddress master = RedisProbes.sentinelMaster(sentinel.getClientEndpoint(),
									MASTER_NAME, DockerTopologyFactory.this.config.getProbeTimeout());
							List<RedisEndpoint> replicas = RedisProbes.sentinelReplicas(sentinel.getClientEndpoint(),
									MASTER_NAME, DockerTopologyFactory.this.config.getProbeTimeout());
							return master != null && replicas.size() == 2;
						}
					});
		}
	}

	private void awaitCluster(RedisTopology candidate) {
		BoundedExecutor.await("Cluster state and announced peers", this.config.getStartupTimeout(),
				Duration.ofMillis(500), new Callable<Boolean>() {
					@Override
					public Boolean call() {
						for (RedisNode node : candidate.getNodes()) {
							String info = RedisProbes.clusterInfo(node.getClientEndpoint(),
									DockerTopologyFactory.this.config.getProbeTimeout());
							List<RedisEndpoint> discovered = RedisProbes.clusterNodes(node.getClientEndpoint(),
									DockerTopologyFactory.this.config.getProbeTimeout());
							if (!info.contains("cluster_state:ok") || !info.contains("cluster_slots_assigned:16384")
									|| discovered.size() != 6) {
								return false;
							}
						}
						return true;
					}
				});
	}

	private void writeFailureSnapshot(Throwable original, RedisTopology failedTopology, Map<String, String> logs) {
		List<RedisProbeResult> probes = new ArrayList<>();
		if (failedTopology != null) {
			for (RedisNode node : failedTopology.getNodes()) {
				probes.add(RedisProbes.probe(node, failedTopology.getMasterName(), this.config.getProbeTimeout()));
			}
		}
		List<String> errors = new ArrayList<>();
		errors.add(original.toString());
		RedisDiagnosticSnapshot snapshot = RedisDiagnosticSnapshot.of(Instant.now(), this.config.getMode(), false,
				failedTopology == null ? "topology was not created" : failedTopology.toString(), probes, logs, errors);
		try {
			Path report = snapshot.writeTo(this.config.getDiagnosticDirectory()
				.resolve(this.config.getMode().name().toLowerCase(Locale.ROOT) + "-startup-"
						+ System.currentTimeMillis() + ".txt"));
			original.addSuppressed(new IllegalStateException("Redis startup diagnostics: " + report));
		}
		catch (Exception reportFailure) {
			original.addSuppressed(reportFailure);
		}
	}

	private String alias(String id) {
		return this.prefix + '-' + id;
	}

	/** Started fixture ownership transferred to the public environment. */
	public static final class Started {

		private final RedisTopology topology;

		private final ResourceStack resources;

		private final RedisFaultController faults;

		Started(RedisTopology topology, ResourceStack resources, RedisFaultController faults) {
			this.topology = topology;
			this.resources = resources;
			this.faults = faults;
		}

		public RedisTopology getTopology() {
			return this.topology;
		}

		public ResourceStack getResources() {
			return this.resources;
		}

		public RedisFaultController getFaults() {
			return this.faults;
		}

	}

}
