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

import org.aopalliance.aop.Advice;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.Pointcut;
import org.springframework.aop.support.AbstractPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.core.annotation.AnnotatedElementUtils;

import io.github.easyredis.cache.EasyCacheable;

final class EasyCacheableAdvisor extends AbstractPointcutAdvisor {

	private static final long serialVersionUID = 1L;

	private final Pointcut pointcut = new PointcutMatcher();

	private final MethodInterceptor interceptor;

	EasyCacheableAdvisor(MethodInterceptor interceptor, int order) {
		this.interceptor = interceptor;
		setOrder(order);
	}

	@Override
	public Pointcut getPointcut() {
		return this.pointcut;
	}

	@Override
	public Advice getAdvice() {
		return this.interceptor;
	}

	private static final class PointcutMatcher extends StaticMethodMatcherPointcut {

		@Override
		public boolean matches(java.lang.reflect.Method method, Class<?> targetClass) {
			return AnnotatedElementUtils.hasAnnotation(method, EasyCacheable.class)
					|| AnnotatedElementUtils.hasAnnotation(targetClass, EasyCacheable.class);
		}

	}

}
