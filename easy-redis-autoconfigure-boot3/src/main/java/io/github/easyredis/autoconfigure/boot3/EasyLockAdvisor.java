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

import java.lang.reflect.Method;

import io.github.easyredis.lock.EasyLock;

import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;

/**
 * Advisor applying the {@link EasyLockInterceptor} to every method carrying
 * {@link EasyLock}. The default order is {@code -300} (outside idempotency, cache and
 * user-transaction advisors, inside rate limiting; see the unified annotation contract in
 * design section 11) and is configurable through {@code easy.redis.lock.aspect-order}.
 *
 * @author Easy Redis contributors
 */
final class EasyLockAdvisor extends DefaultPointcutAdvisor {

	private static final long serialVersionUID = 1L;

	/**
	 * Create the advisor.
	 * @param interceptor the lock interceptor
	 * @param order the advisor order
	 */
	EasyLockAdvisor(EasyLockInterceptor interceptor, int order) {
		super(new EasyLockPointcut(), interceptor);
		setOrder(order);
	}

	/**
	 * Method matcher honoring {@link EasyLock} on the most specific method as well as on
	 * the interface method seen by JDK proxies.
	 */
	static final class EasyLockPointcut extends StaticMethodMatcherPointcut {

		private static final long serialVersionUID = 1L;

		@Override
		public boolean matches(Method method, Class<?> targetClass) {
			if (AnnotatedElementUtils.findMergedAnnotation(method, EasyLock.class) != null) {
				return true;
			}
			Method mostSpecific = ClassUtils.getMostSpecificMethod(method, targetClass);
			return mostSpecific != method
					&& AnnotatedElementUtils.findMergedAnnotation(mostSpecific, EasyLock.class) != null;
		}

	}

}
