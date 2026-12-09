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

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.InstanceNames;
import io.github.easyredis.core.config.spec.SpecConverter;

import org.springframework.beans.BeansException;
import org.springframework.beans.factory.support.AutowireCandidateQualifier;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.ConstructorArgumentValues;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.Ordered;
import org.springframework.core.PriorityOrdered;
import org.springframework.core.env.Environment;

/**
 * Declares one lazy {@link EasyRedisClientFactoryBean} per configured redis instance.
 * Runs before any singleton is created and never touches Redis: connections are
 * established on first use of the client. The {@code easy.redis} tree is bound directly
 * from the {@link Environment} because this registrar runs before
 * configuration-properties bean post-processing is available; validation and conversion
 * go through the core {@link SpecConverter}, the single conversion path.
 *
 * <p>
 * Bean naming follows the core contract: the {@code default} instance is exposed as
 * {@code easyRedisClient}, a named instance as {@code <name>RedisClient}. The resolved
 * primary instance's bean definition is marked primary; the {@code easyRedisClient} alias
 * is only registered when that name is not already taken by a bean or alias — a conflict
 * fails startup instead of silently overriding a user bean.
 *
 * @author Easy Redis contributors
 */
final class EasyRedisClientRegistrar implements BeanDefinitionRegistryPostProcessor, PriorityOrdered {

	static final String REGISTRY_CONFIG_BEAN_NAME = "easyRedisRegistryConfig";

	static final String DEFAULT_CLIENT_BEAN_NAME = "easyRedisClient";

	static final String BIND_PREFIX = "easy.redis";

	private final EasyRedisRegistryConfig registryConfig;

	EasyRedisClientRegistrar(Environment environment) {
		EasyRedisProperties properties = Binder.get(environment)
			.bind(BIND_PREFIX, EasyRedisProperties.class)
			.orElseGet(EasyRedisProperties::new);
		this.registryConfig = SpecConverter.toRegistryConfig(properties);
	}

	@Override
	public int getOrder() {
		return Ordered.LOWEST_PRECEDENCE;
	}

	@Override
	public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) throws BeansException {
		RootBeanDefinition configDefinition = new RootBeanDefinition(EasyRedisRegistryConfig.class,
				() -> this.registryConfig);
		configDefinition.setRole(BeanDefinition.ROLE_INFRASTRUCTURE);
		registry.registerBeanDefinition(REGISTRY_CONFIG_BEAN_NAME, configDefinition);

		String primaryName = this.registryConfig.getPrimaryName();
		for (String instanceName : this.registryConfig.getInstanceNames()) {
			String beanName = clientBeanName(instanceName);
			if (registry.isBeanNameInUse(beanName)) {
				throw new IllegalStateException("Bean name '" + beanName + "' required by redis instance '"
						+ instanceName + "' is already in use — rename the instance or the conflicting bean");
			}
			ConstructorArgumentValues args = new ConstructorArgumentValues();
			args.addIndexedArgumentValue(0, instanceName);
			RootBeanDefinition definition = new RootBeanDefinition(EasyRedisClientFactoryBean.class, args, null);
			definition.addQualifier(new AutowireCandidateQualifier(EasyRedisInstance.class, instanceName));
			definition.setLazyInit(true);
			if (instanceName.equals(primaryName)) {
				definition.setPrimary(true);
			}
			registry.registerBeanDefinition(beanName, definition);
		}

		if (primaryName != null && !InstanceNames.DEFAULT.equals(primaryName)) {
			String alias = DEFAULT_CLIENT_BEAN_NAME;
			String target = clientBeanName(primaryName);
			if (registry.isBeanNameInUse(alias)) {
				throw new IllegalStateException("Cannot register primary alias '" + alias + "' -> '" + target
						+ "': the name is already taken by another bean or alias");
			}
			registry.registerAlias(target, alias);
		}
	}

	@Override
	public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
		// nothing to do: all declarations happened in the registry phase
	}

	/**
	 * The validated registry configuration captured at registration time.
	 * @return the registry configuration
	 */
	EasyRedisRegistryConfig registryConfig() {
		return this.registryConfig;
	}

	/**
	 * The bean name a client of the given instance is registered under.
	 * @param instanceName the instance name
	 * @return the bean name
	 */
	static String clientBeanName(String instanceName) {
		return InstanceNames.DEFAULT.equals(instanceName) ? DEFAULT_CLIENT_BEAN_NAME : instanceName + "RedisClient";
	}

}
