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
package io.github.easyredis.core.config.spec;

import java.util.List;

/**
 * Binding DTO for Sentinel-mode properties. This is a binding DTO, not the runtime model
 * — required when the instance mode is {@code sentinel} and rejected otherwise.
 *
 * @author Easy Redis contributors
 */
public class SentinelSpec {

	/**
	 * The monitored master name, e.g. {@code mymaster}.
	 */
	private String master;

	/**
	 * Sentinel node addresses in {@code host:port} form (usually port 26379).
	 */
	private List<String> nodes;

	/**
	 * @return the monitored master name, or {@code null}
	 */
	public String getMaster() {
		return this.master;
	}

	/**
	 * @param master the monitored master name
	 */
	public void setMaster(String master) {
		this.master = master;
	}

	/**
	 * @return the sentinel node addresses, or {@code null}
	 */
	public List<String> getNodes() {
		return this.nodes;
	}

	/**
	 * @param nodes the sentinel node addresses
	 */
	public void setNodes(List<String> nodes) {
		this.nodes = nodes;
	}

}
