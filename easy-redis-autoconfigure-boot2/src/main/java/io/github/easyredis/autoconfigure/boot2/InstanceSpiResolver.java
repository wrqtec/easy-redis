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
package io.github.easyredis.autoconfigure.boot2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;

/**
 * Spring-side adapter of the core {@code InstanceSpi} contract. Resolves singleton SPI
 * beans per instance with the layering rule: instance-qualified bean
 * ({@link EasyRedisInstance}) first, then a single global (unqualified) user bean, then
 * the built-in default supplied by the caller. Collection SPI beans are collected from
 * both layers, filtered by instance scope and sorted by {@code @Order}.
 *
 * @author Easy Redis contributors
 */
final class InstanceSpiResolver {

	private InstanceSpiResolver() {
	}

	/**
	 * Resolve a singleton SPI for an instance.
	 * @param beanFactory the bean factory
	 * @param spiType the SPI type
	 * @param instanceName the instance name
	 * @param builtInDefault supplies the built-in default when no user bean exists
	 * @param <T> the SPI type
	 * @return the resolved SPI instance
	 */
	static <T> T resolve(ListableBeanFactory beanFactory, Class<T> spiType, String instanceName,
			Supplier<? extends T> builtInDefault) {
		return resolve(beanFactory, spiType, instanceName, null, builtInDefault);
	}

	/**
	 * Resolve a singleton SPI for an instance, treating the bean named
	 * {@code builtInDefaultBeanName} (if present) as the built-in default rather than a
	 * user candidate. This lets auto-registered defaults coexist with user beans without
	 * being misjudged by {@code @ConditionalOnMissingBean} or by the ambiguity check.
	 * @param beanFactory the bean factory
	 * @param spiType the SPI type
	 * @param instanceName the instance name
	 * @param builtInDefaultBeanName bean name of the auto-registered default, may be
	 * {@code null}
	 * @param absentDefault supplies the default when the default bean is absent
	 * @param <T> the SPI type
	 * @return the resolved SPI instance
	 */
	static <T> T resolve(ListableBeanFactory beanFactory, Class<T> spiType, String instanceName,
			String builtInDefaultBeanName, Supplier<? extends T> absentDefault) {
		List<BeanDescriptor<T>> instanceCandidates = new ArrayList<>();
		List<BeanDescriptor<T>> globalCandidates = new ArrayList<>();
		for (BeanDescriptor<T> candidate : candidates(beanFactory, spiType)) {
			if (candidate.beanName().equals(builtInDefaultBeanName)) {
				continue;
			}
			String scope = candidate.instanceScope();
			if (scope != null && !scope.equals(instanceName)) {
				continue;
			}
			(scope != null ? instanceCandidates : globalCandidates).add(candidate);
		}
		if (instanceCandidates.size() > 1) {
			throw ambiguous(spiType, instanceName, "instance-qualified", instanceCandidates);
		}
		if (instanceCandidates.isEmpty() && globalCandidates.size() > 1) {
			throw ambiguous(spiType, instanceName, "global", globalCandidates);
		}
		if (!instanceCandidates.isEmpty()) {
			return instanceCandidates.get(0).bean();
		}
		if (!globalCandidates.isEmpty()) {
			return globalCandidates.get(0).bean();
		}
		if (builtInDefaultBeanName != null && beanFactory.containsBean(builtInDefaultBeanName)) {
			return beanFactory.getBean(builtInDefaultBeanName, spiType);
		}
		return absentDefault.get();
	}

	/**
	 * Collect a collection SPI for an instance: global plus instance-scoped beans,
	 * ordered by {@code @Order}.
	 * @param beanFactory the bean factory
	 * @param spiType the SPI type
	 * @param instanceName the instance name
	 * @param <T> the SPI type
	 * @return the ordered beans, never {@code null}
	 */
	static <T> List<T> collectAll(ListableBeanFactory beanFactory, Class<T> spiType, String instanceName) {
		List<BeanDescriptor<T>> applicable = new ArrayList<>();
		for (BeanDescriptor<T> candidate : candidates(beanFactory, spiType)) {
			String scope = candidate.instanceScope();
			if (scope == null || scope.equals(instanceName)) {
				applicable.add(candidate);
			}
		}
		List<T> beans = new ArrayList<>(applicable.size());
		for (BeanDescriptor<T> descriptor : applicable) {
			beans.add(descriptor.bean());
		}
		AnnotationAwareOrderComparator.sort(beans);
		return Collections.unmodifiableList(beans);
	}

	private static <T> EasyRedisConfigurationException ambiguous(Class<T> spiType, String instanceName, String layer,
			List<BeanDescriptor<T>> candidates) {
		List<String> names = new ArrayList<>();
		for (BeanDescriptor<T> candidate : candidates) {
			names.add(candidate.beanName());
		}
		return new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_AMBIGUOUS_SPI, instanceName,
				"Ambiguous " + layer + " beans of type " + spiType.getSimpleName() + " for instance '" + instanceName
						+ "': " + names + " — keep exactly one candidate per layer");
	}

	private static <T> List<BeanDescriptor<T>> candidates(ListableBeanFactory beanFactory, Class<T> spiType) {
		List<BeanDescriptor<T>> result = new ArrayList<>();
		String[] names = BeanFactoryUtils.beanNamesForTypeIncludingAncestors(beanFactory, spiType, true, false);
		for (String name : names) {
			EasyRedisInstance qualifier = beanFactory.findAnnotationOnBean(name, EasyRedisInstance.class);
			String scope = (qualifier != null) ? qualifier.value() : null;
			result.add(new BeanDescriptor<>(name, scope, () -> beanFactory.getBean(name, spiType)));
		}
		return result;
	}

	private static final class BeanDescriptor<T> {

		private final String beanName;

		private final String instanceScope;

		private final Supplier<T> beanSupplier;

		BeanDescriptor(String beanName, String instanceScope, Supplier<T> beanSupplier) {
			this.beanName = beanName;
			this.instanceScope = instanceScope;
			this.beanSupplier = beanSupplier;
		}

		String beanName() {
			return this.beanName;
		}

		String instanceScope() {
			return this.instanceScope;
		}

		T bean() {
			return this.beanSupplier.get();
		}

	}

}
