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

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.InstanceNames;
import io.github.easyredis.core.config.spec.SpecConverter;

import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.config.ConstructorArgumentValues;
import org.springframework.beans.factory.support.AutowireCandidateQualifier;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.util.Assert;

/**
 * Declares one lazy {@link EasyRedisClientFactoryBean} per configured redis instance.
 * Runs during configuration-class parsing, before singleton creation, and never touches
 * Redis. It obtains the single validated {@link EasyRedisRegistryConfig} bean declared by
 * {@link EasyRedisAutoConfiguration}; binding and conversion still use {@link Binder} and
 * {@link SpecConverter}. Because clients and aliases are ordinary bean definitions,
 * Spring AOT preserves the same registration model without replaying this registrar at
 * runtime.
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
final class EasyRedisClientRegistrar implements ImportBeanDefinitionRegistrar, BeanFactoryAware {

	static final String REGISTRY_CONFIG_BEAN_NAME = "easyRedisRegistryConfig";

	static final String DEFAULT_CLIENT_BEAN_NAME = "easyRedisClient";

	static final String BIND_PREFIX = "easy.redis";

	private BeanFactory beanFactory;

	@Override
	public void setBeanFactory(BeanFactory beanFactory) {
		this.beanFactory = beanFactory;
	}

	@Override
	public void registerBeanDefinitions(AnnotationMetadata importingClassMetadata, BeanDefinitionRegistry registry) {
		Assert.state(this.beanFactory != null, "BeanFactory must be available before redis client registration");
		EasyRedisRegistryConfig registryConfig = this.beanFactory.getBean(REGISTRY_CONFIG_BEAN_NAME,
				EasyRedisRegistryConfig.class);
		String primaryName = registryConfig.getPrimaryName();
		for (String instanceName : registryConfig.getInstanceNames()) {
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

	/**
	 * Bind and validate the single registry configuration snapshot shared by all
	 * infrastructure beans.
	 * @param environment the environment
	 * @return the registry configuration
	 */
	static EasyRedisRegistryConfig bindRegistryConfig(Environment environment) {
		EasyRedisProperties properties = Binder.get(environment)
			.bind(BIND_PREFIX, EasyRedisProperties.class)
			.orElseGet(EasyRedisProperties::new);
		return SpecConverter.toRegistryConfig(properties);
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
