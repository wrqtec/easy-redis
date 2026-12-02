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

import java.lang.reflect.Method;

import io.github.easyredis.ratelimit.RateLimiter;

import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.util.ClassUtils;

/**
 * Infrastructure advisor for {@link RateLimiter}, default order {@code -400}.
 */
final class RateLimiterAdvisor extends DefaultPointcutAdvisor {

	private static final long serialVersionUID = 1L;

	RateLimiterAdvisor(RateLimiterInterceptor interceptor, int order) {
		super(new RateLimiterPointcut(), interceptor);
		setOrder(order);
	}

	static final class RateLimiterPointcut extends StaticMethodMatcherPointcut {

		private static final long serialVersionUID = 1L;

		@Override
		public boolean matches(Method method, Class<?> targetClass) {
			if (AnnotatedElementUtils.findMergedAnnotation(method, RateLimiter.class) != null) {
				return true;
			}
			Method mostSpecific = ClassUtils.getMostSpecificMethod(method, targetClass);
			return mostSpecific != method
					&& AnnotatedElementUtils.findMergedAnnotation(mostSpecific, RateLimiter.class) != null;
		}

	}

}
