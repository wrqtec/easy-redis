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
import java.lang.reflect.Type;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.support.Durations;
import io.github.easyredis.idempotency.AlreadyCompletedException;
import io.github.easyredis.idempotency.EasyRedisIdempotencyException;
import io.github.easyredis.idempotency.HmacSha256RequestFingerprint;
import io.github.easyredis.idempotency.IdempotencyCompletion;
import io.github.easyredis.idempotency.IdempotencyErrorCode;
import io.github.easyredis.idempotency.IdempotencyExecution;
import io.github.easyredis.idempotency.IdempotencyExecutor;
import io.github.easyredis.idempotency.IdempotencyFailurePolicy;
import io.github.easyredis.idempotency.IdempotencyFingerprint;
import io.github.easyredis.idempotency.IdempotencyPayloadCanonicalizer;
import io.github.easyredis.idempotency.IdempotencyProcessingException;
import io.github.easyredis.idempotency.IdempotencyRecord;
import io.github.easyredis.idempotency.IdempotencyRequest;
import io.github.easyredis.idempotency.IdempotencyResult;
import io.github.easyredis.idempotency.IdempotencySecretProvider;
import io.github.easyredis.idempotency.IdempotencyState;
import io.github.easyredis.idempotency.IdempotencyStore;
import io.github.easyredis.idempotency.IdempotencyStores;
import io.github.easyredis.idempotency.IdempotencyTransactionOperations;
import io.github.easyredis.idempotency.IdempotencyUnknownException;
import io.github.easyredis.idempotency.IdempotencyUsageException;
import io.github.easyredis.idempotency.Idempotent;

import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.util.ClassUtils;

/**
 * @Idempotent interceptor with transaction-safe completion and typed result replay.
 */
final class IdempotentInterceptor implements MethodInterceptor, BeanFactoryAware, DisposableBean {

	private static final String NULL_SERIALIZER_ID = "easyredis.idempotency.null";

	private static final byte[] NULL_PAYLOAD = { 0 };

	private static final ExpressionParser PARSER = new SpelExpressionParser();

	private static final ParameterNameDiscoverer PARAMETER_NAMES = new DefaultParameterNameDiscoverer();

	private final EasyRedisRegistryConfig registryConfig;

	private final EasyRedisIdempotencyProperties properties;

	private final Function<EasyRedisClient, IdempotencyStore> storeFactory;

	private final Map<String, Runtime> runtimes = new ConcurrentHashMap<>();

	private ListableBeanFactory beanFactory;

	IdempotentInterceptor(EasyRedisRegistryConfig registryConfig, EasyRedisIdempotencyProperties properties) {
		this(registryConfig, properties, IdempotencyStores::create);
	}

	IdempotentInterceptor(EasyRedisRegistryConfig registryConfig, EasyRedisIdempotencyProperties properties,
			Function<EasyRedisClient, IdempotencyStore> storeFactory) {
		this.registryConfig = registryConfig;
		this.properties = properties;
		this.storeFactory = storeFactory;
	}

	@Override
	public void setBeanFactory(BeanFactory beanFactory) throws BeansException {
		this.beanFactory = (ListableBeanFactory) beanFactory;
	}

	@Override
	public Object invoke(MethodInvocation invocation) throws Throwable {
		Method method = ClassUtils.getMostSpecificMethod(invocation.getMethod(), invocation.getThis().getClass());
		Class<?> targetClass = invocation.getThis().getClass();
		Idempotent annotation = findAnnotation(method, targetClass);
		Object[] arguments = invocation.getArguments() == null ? new Object[0] : invocation.getArguments();
		EvaluationContext evaluation = evaluationContext(invocation.getThis(), method, arguments);
		String key = requiredString(annotation.key(), evaluation, "key");
		String instanceName = instanceName(annotation.instance());
		Runtime runtime = this.runtimes.computeIfAbsent(instanceName, this::runtime);
		String tenant = optionalString(annotation.tenant(), evaluation);
		String subject = optionalString(annotation.subject(), evaluation);
		String operation = annotation.operation().trim().isEmpty() ? method.toGenericString() : annotation.operation();
		byte[] canonicalPayload = runtime.canonicalizer.canonicalize(method, arguments);
		IdempotencyFingerprint fingerprint = runtime.fingerprints.fingerprint(operation, key, tenant, subject,
				canonicalPayload);
		IdempotencyRequest request = IdempotencyRequest.newRequest(key, fingerprint,
				Durations.parse(annotation.processingTimeout()), Durations.parse(annotation.recordRetention()));
		return execute(invocation, annotation, runtime, request, method, targetClass);
	}

	private Object execute(MethodInvocation invocation, Idempotent annotation, Runtime runtime,
			IdempotencyRequest request, Method method, Class<?> targetClass) throws Throwable {
		EasyRedisSerializer serializer = annotation.cacheResult()
				? serializer(runtime.instanceName, annotation.serializer()) : null;
		Duration resultTtl = Durations.parse(annotation.resultTtl());
		int maxResultBytes = annotation.maxResultBytes();
		if (annotation.cacheResult() && maxResultBytes <= 0) {
			throw new IdempotencyUsageException("maxResultBytes must be positive");
		}
		PlatformTransactionManager transactionManager = this.beanFactory.getBean(PlatformTransactionManager.class);
		Runnable rollbackAction = annotation.failurePolicy() == IdempotencyFailurePolicy.RELEASE
				? () -> runtime.store.release(request) : () -> {
				};
		IdempotencyTransactionOperations transactions = new SpringIdempotencyTransactionOperations(transactionManager,
				rollbackAction);
		Type returnType = ResolvableType.forMethodReturnType(method, targetClass).getType();
		IdempotencyExecution<Object> execution = runtime.executor.execute(request, transactions, () -> {
			try {
				return invocation.proceed();
			}
			catch (Exception | Error ex) {
				throw ex;
			}
			catch (Throwable ex) {
				throw new EasyRedisIdempotencyException(IdempotencyErrorCode.RESULT_INVALID,
						"unexpected business throwable", ex);
			}
		}, (ignoredRequest, result) -> completion(request, annotation, serializer, result, resultTtl, maxResultBytes,
				returnType));
		if (!execution.isExecuted()) {
			return replay(annotation, runtime, method, targetClass, execution.getRecord());
		}
		return execution.getBusinessResult().orElse(null);
	}

	private static IdempotencyCompletion completion(IdempotencyRequest request, Idempotent annotation,
			EasyRedisSerializer serializer, Object result, Duration resultTtl, int maxResultBytes, Type returnType) {
		if (!annotation.cacheResult() || returnType == Void.TYPE) {
			return IdempotencyCompletion.withoutResult(request);
		}
		if (result == null) {
			return IdempotencyCompletion.withResult(request, NULL_PAYLOAD, NULL_SERIALIZER_ID, resultTtl);
		}
		byte[] payload = serializer.serialize(result);
		if (payload.length > maxResultBytes) {
			throw new IdempotencyUsageException("serialized idempotency result exceeds maxResultBytes");
		}
		return IdempotencyCompletion.withResult(request, payload, serializer.serializerId(), resultTtl);
	}

	private Object replay(Idempotent annotation, Runtime runtime, Method method, Class<?> targetClass,
			IdempotencyRecord record) {
		IdempotencyState state = record.getState();
		if (state == IdempotencyState.PROCESSING) {
			throw new IdempotencyProcessingException("another request is processing this idempotency key");
		}
		if (state == IdempotencyState.EXPIRED_UNKNOWN) {
			throw new IdempotencyUnknownException(record,
					"processing lease expired before completion; reconcile the business outcome");
		}
		if (!annotation.cacheResult() || state == IdempotencyState.SUCCESS_WITHOUT_RESULT) {
			throw new AlreadyCompletedException("idempotency key already completed without a replayable result",
					record);
		}
		Optional<IdempotencyResult> stored = runtime.store.findResult(record.getKey());
		if (!stored.isPresent()) {
			throw new AlreadyCompletedException("stored result expired; the business operation must not be replayed",
					record);
		}
		if (method.getReturnType() == Void.TYPE || NULL_SERIALIZER_ID.equals(stored.get().getSerializerId())) {
			return null;
		}
		EasyRedisSerializer serializer = replaySerializer(runtime.instanceName, annotation.serializer(),
				stored.get().getSerializerId());
		Type returnType = ResolvableType.forMethodReturnType(method, targetClass).getType();
		return serializer.deserialize(stored.get().getPayload(), returnType);
	}

	private EasyRedisSerializer serializer(String instanceName, String requestedId) {
		if (requestedId.trim().isEmpty()) {
			return InstanceSpiResolver.resolve(this.beanFactory, EasyRedisSerializer.class, instanceName,
					EasyRedisJacksonConfiguration.DEFAULT_SERIALIZER_BEAN_NAME, () -> {
						throw new EasyRedisIdempotencyException(IdempotencyErrorCode.RESULT_INVALID,
								"no EasyRedisSerializer bean is available for idempotency results");
					});
		}
		return serializerById(instanceName, requestedId.trim());
	}

	private EasyRedisSerializer replaySerializer(String instanceName, String requestedId, String storedId) {
		if (!requestedId.trim().isEmpty() && !requestedId.trim().equals(storedId)) {
			throw new EasyRedisIdempotencyException(IdempotencyErrorCode.RESULT_INVALID,
					"stored result serializer does not match the annotation serializer");
		}
		return serializerById(instanceName, storedId);
	}

	private EasyRedisSerializer serializerById(String instanceName, String serializerId) {
		List<EasyRedisSerializer> candidates = InstanceSpiResolver.collectAll(this.beanFactory,
				EasyRedisSerializer.class, instanceName);
		EasyRedisSerializer match = null;
		for (EasyRedisSerializer candidate : candidates) {
			if (serializerId.equals(candidate.serializerId())) {
				if (match != null) {
					throw new EasyRedisIdempotencyException(IdempotencyErrorCode.RESULT_INVALID,
							"multiple serializers match the stored serializerId");
				}
				match = candidate;
			}
		}
		if (match == null) {
			throw new EasyRedisIdempotencyException(IdempotencyErrorCode.RESULT_INVALID,
					"no serializer matches the stored serializerId; the business operation was not replayed");
		}
		return match;
	}

	private String instanceName(String annotationInstance) {
		String configured = !annotationInstance.trim().isEmpty() ? annotationInstance.trim()
				: this.properties.getInstance().trim();
		if (!configured.isEmpty()) {
			return configured;
		}
		String primary = this.registryConfig.getPrimaryName();
		if (primary == null) {
			throw new IdempotencyUsageException("@Idempotent requires an instance or configured primary instance");
		}
		return primary;
	}

	private Runtime runtime(String instanceName) {
		EasyRedisClient client = this.beanFactory.getBean(instanceName, EasyRedisClient.class);
		IdempotencySecretProvider secrets = InstanceSpiResolver.resolve(this.beanFactory,
				IdempotencySecretProvider.class, instanceName, () -> {
					throw new IdempotencyUsageException(
							"@Idempotent requires an IdempotencySecretProvider bean; no secret is generated or logged");
				});
		IdempotencyPayloadCanonicalizer canonicalizer = InstanceSpiResolver.resolve(this.beanFactory,
				IdempotencyPayloadCanonicalizer.class, instanceName, () -> (method, arguments) -> new byte[0]);
		IdempotencyStore store = this.storeFactory.apply(client);
		return new Runtime(instanceName, store, new HmacSha256RequestFingerprint(secrets.secret(instanceName)),
				canonicalizer);
	}

	private static EvaluationContext evaluationContext(Object target, Method method, Object[] arguments) {
		StandardEvaluationContext context = new StandardEvaluationContext(target);
		context.setVariable("target", target);
		context.setVariable("method", method);
		context.setVariable("args", arguments);
		for (int index = 0; index < arguments.length; index++) {
			context.setVariable("p" + index, arguments[index]);
			context.setVariable("a" + index, arguments[index]);
		}
		String[] parameterNames = PARAMETER_NAMES.getParameterNames(method);
		if (parameterNames != null) {
			for (int index = 0; index < parameterNames.length && index < arguments.length; index++) {
				context.setVariable(parameterNames[index], arguments[index]);
			}
		}
		return context;
	}

	private static String requiredString(String expression, EvaluationContext context, String name) {
		String value = optionalString(expression, context);
		if (value == null || value.trim().isEmpty()) {
			throw new IdempotencyUsageException("@Idempotent " + name + " must evaluate to a non-blank string");
		}
		return value;
	}

	private static String optionalString(String expression, EvaluationContext context) {
		if (expression == null || expression.trim().isEmpty()) {
			return null;
		}
		return PARSER.parseExpression(expression).getValue(context, String.class);
	}

	private static Idempotent findAnnotation(Method method, Class<?> targetClass) {
		Idempotent annotation = AnnotatedElementUtils.findMergedAnnotation(method, Idempotent.class);
		if (annotation == null && method.getDeclaringClass() != targetClass) {
			Method interfaceMethod = ClassUtils.getInterfaceMethodIfPossible(method, method.getDeclaringClass());
			annotation = AnnotatedElementUtils.findMergedAnnotation(interfaceMethod, Idempotent.class);
		}
		return annotation != null ? annotation
				: AnnotatedElementUtils.findMergedAnnotation(targetClass, Idempotent.class);
	}

	@Override
	public void destroy() {
		for (Runtime runtime : this.runtimes.values()) {
			runtime.store.close();
		}
		this.runtimes.clear();
	}

	private static final class Runtime {

		private final String instanceName;

		private final IdempotencyStore store;

		private final IdempotencyExecutor executor;

		private final HmacSha256RequestFingerprint fingerprints;

		private final IdempotencyPayloadCanonicalizer canonicalizer;

		private Runtime(String instanceName, IdempotencyStore store, HmacSha256RequestFingerprint fingerprints,
				IdempotencyPayloadCanonicalizer canonicalizer) {
			this.instanceName = instanceName;
			this.store = store;
			this.executor = new IdempotencyExecutor(store);
			this.fingerprints = fingerprints;
			this.canonicalizer = canonicalizer;
		}

	}

}
