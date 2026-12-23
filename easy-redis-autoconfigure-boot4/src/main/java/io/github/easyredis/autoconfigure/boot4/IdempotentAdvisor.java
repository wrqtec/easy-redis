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

import java.lang.reflect.Method;

import io.github.easyredis.idempotency.Idempotent;

import org.aopalliance.aop.Advice;
import org.springframework.aop.Pointcut;
import org.springframework.aop.support.AbstractPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.core.annotation.AnnotatedElementUtils;

/** Infrastructure advisor matching @Idempotent on a method or its declaring type. */
final class IdempotentAdvisor extends AbstractPointcutAdvisor {

	private static final long serialVersionUID = 1L;

	private final IdempotentInterceptor interceptor;

	IdempotentAdvisor(IdempotentInterceptor interceptor, int order) {
		this.interceptor = interceptor;
		setOrder(order);
	}

	@Override
	public Pointcut getPointcut() {
		return IdempotentPointcut.INSTANCE;
	}

	@Override
	public Advice getAdvice() {
		return this.interceptor;
	}

	static final class IdempotentPointcut extends StaticMethodMatcherPointcut {

		static final IdempotentPointcut INSTANCE = new IdempotentPointcut();

		@Override
		public boolean matches(Method method, Class<?> targetClass) {
			return AnnotatedElementUtils.hasAnnotation(method, Idempotent.class)
					|| AnnotatedElementUtils.hasAnnotation(targetClass, Idempotent.class);
		}

	}

}
