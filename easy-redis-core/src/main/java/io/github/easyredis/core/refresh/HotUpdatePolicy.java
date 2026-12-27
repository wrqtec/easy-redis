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
package io.github.easyredis.core.refresh;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

/** Default-deny comparison of immutable configuration object graphs. */
final class HotUpdatePolicy {

	private static final Set<String> HOT_FIELDS = Collections.unmodifiableSet(new LinkedHashSet<>(
			Arrays.asList("commandTimeout", "pool.maxActive", "pool.maxIdle", "pool.minIdle", "pool.maxWait",
					"slowLog.enabled", "slowLog.threshold", "slowLog.sampleRate", "slowLog.minIntervalPerCommand",
					"ioThreads", "computationThreads", "shutdownQuietPeriod", "shutdownTimeout")));

	private HotUpdatePolicy() {
	}

	static Diff compare(EasyRedisRegistryConfig previous, EasyRedisRegistryConfig candidate) {
		Objects.requireNonNull(candidate, "candidate");
		if (!Objects.equals(previous.getPrimaryName(), candidate.getPrimaryName())
				|| !previous.getInstances().keySet().equals(candidate.getInstances().keySet())) {
			throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
					"Dynamic instance addition, removal and primary-instance changes are not supported");
		}
		Map<String, List<String>> instanceChanges = new LinkedHashMap<>();
		for (String name : previous.getInstanceNames()) {
			List<String> changes = new ArrayList<>();
			compareValue("", previous.getInstance(name), candidate.getInstance(name), changes);
			instanceChanges.put(name, changes);
		}
		List<String> resourceChanges = new ArrayList<>();
		compareValue("", previous.getClientResources(), candidate.getClientResources(), resourceChanges);
		return new Diff(instanceChanges, resourceChanges);
	}

	private static void compareValue(String path, Object previous, Object candidate, List<String> changes) {
		if (previous == candidate) {
			return;
		}
		if (previous == null || candidate == null || isLeaf(previous.getClass())) {
			if (!Objects.equals(previous, candidate)) {
				change(path, changes);
			}
			return;
		}
		if (previous.getClass() != candidate.getClass()) {
			change(path, changes);
			return;
		}
		if (previous instanceof List) {
			compareList(path, (List<?>) previous, (List<?>) candidate, changes);
			return;
		}
		if (previous instanceof Map) {
			compareMap(path, (Map<?, ?>) previous, (Map<?, ?>) candidate, changes);
			return;
		}
		if (previous.getClass().isArray()) {
			compareArray(path, previous, candidate, changes);
			return;
		}
		compareFields(path, previous, candidate, changes);
	}

	private static void compareFields(String path, Object previous, Object candidate, List<String> changes) {
		Class<?> type = previous.getClass();
		while (type != null && type != Object.class) {
			for (Field field : type.getDeclaredFields()) {
				if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
					continue;
				}
				String child = path.isEmpty() ? field.getName() : path + "." + field.getName();
				try {
					field.setAccessible(true);
					compareValue(child, field.get(previous), field.get(candidate), changes);
				}
				catch (EasyRedisConfigurationException ex) {
					throw ex;
				}
				catch (ReflectiveOperationException | RuntimeException ex) {
					throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
							"Cannot compare configuration field '" + child + "' for hot update", ex);
				}
			}
			type = type.getSuperclass();
		}
	}

	private static void compareList(String path, List<?> previous, List<?> candidate, List<String> changes) {
		if (previous.size() != candidate.size()) {
			change(path, changes);
			return;
		}
		for (int i = 0; i < previous.size(); i++) {
			compareValue(path + "[" + i + "]", previous.get(i), candidate.get(i), changes);
		}
	}

	private static void compareMap(String path, Map<?, ?> previous, Map<?, ?> candidate, List<String> changes) {
		if (!previous.keySet().equals(candidate.keySet())) {
			change(path, changes);
			return;
		}
		for (Object key : previous.keySet()) {
			compareValue(path + "." + key, previous.get(key), candidate.get(key), changes);
		}
	}

	private static void compareArray(String path, Object previous, Object candidate, List<String> changes) {
		int length = Array.getLength(previous);
		if (length != Array.getLength(candidate)) {
			change(path, changes);
			return;
		}
		for (int i = 0; i < length; i++) {
			compareValue(path + "[" + i + "]", Array.get(previous, i), Array.get(candidate, i), changes);
		}
	}

	private static boolean isLeaf(Class<?> type) {
		return type.isPrimitive() || type.isEnum() || Number.class.isAssignableFrom(type)
				|| CharSequence.class.isAssignableFrom(type) || type == Boolean.class || type == Character.class
				|| type == Duration.class;
	}

	private static void change(String path, List<String> changes) {
		if (HOT_FIELDS.contains(path)) {
			changes.add(path);
			return;
		}
		throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE,
				"Configuration field '" + path + "' is not hot-updateable; restart is required");
	}

	static final class Diff {

		private final Map<String, List<String>> instanceChanges;

		private final List<String> resourceChanges;

		private Diff(Map<String, List<String>> instanceChanges, List<String> resourceChanges) {
			this.instanceChanges = instanceChanges;
			this.resourceChanges = resourceChanges;
		}

		boolean isChanged() {
			if (!this.resourceChanges.isEmpty()) {
				return true;
			}
			for (List<String> changes : this.instanceChanges.values()) {
				if (!changes.isEmpty()) {
					return true;
				}
			}
			return false;
		}

		boolean isInstanceChanged(String name) {
			return !this.instanceChanges.get(name).isEmpty();
		}

		boolean isResourcesChanged() {
			return !this.resourceChanges.isEmpty();
		}

		Set<String> changedKeys() {
			Set<String> keys = new LinkedHashSet<>();
			for (Map.Entry<String, List<String>> entry : this.instanceChanges.entrySet()) {
				for (String field : entry.getValue()) {
					keys.add(entry.getKey() + "." + field);
				}
			}
			for (String field : this.resourceChanges) {
				keys.add("client-resources." + field);
			}
			return keys;
		}

	}

}
