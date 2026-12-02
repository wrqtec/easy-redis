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

import org.springframework.aop.config.AopConfigUtils;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.PriorityOrdered;

/**
 * Guarantees that an auto-proxy creator exists so the {@code @EasyLock} advisor is
 * applied even in applications without {@code @EnableTransactionManagement} or other AOP
 * infrastructure (design section 11.1: {@code @EasyLock} must never silently stop
 * working). Mirrors {@code AutoProxyRegistrar}: when an auto-proxy creator is already
 * registered the call is a no-op, and later registrars may still escalate its class.
 *
 * @author Easy Redis contributors
 */
final class EasyLockAutoProxyRegistrar implements BeanDefinitionRegistryPostProcessor, PriorityOrdered {

	@Override
	public void postProcessBeanDefinitionRegistry(BeanDefinitionRegistry registry) throws BeansException {
		// Mirrors @EnableTransactionManagement: the Infrastructure auto-proxy creator
		// applies advisors whose bean definition carries ROLE_INFRASTRUCTURE (the
		// EasyLockAdvisor @Bean is annotated accordingly). This avoids any AspectJ
		// weaver runtime dependency that AspectJAware/AnnotationAware creators require.
		AopConfigUtils.registerAutoProxyCreatorIfNecessary(registry);
	}

	@Override
	public void postProcessBeanFactory(ConfigurableListableBeanFactory beanFactory) throws BeansException {
		// nothing to do: the auto-proxy creator declaration happened in the registry
		// phase
	}

	@Override
	public int getOrder() {
		return Ordered.HIGHEST_PRECEDENCE;
	}

}
