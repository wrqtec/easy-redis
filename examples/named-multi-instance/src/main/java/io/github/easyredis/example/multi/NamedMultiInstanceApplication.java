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
package io.github.easyredis.example.multi;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Named multi-instance example: two named instances ({@code cache} and {@code analytics})
 * are declared under {@code easy.redis.instances.*}, the {@code cache} instance is
 * promoted to primary via {@code easy.redis.primary-instance}, and each instance is
 * isolated by its own {@code key-prefix}.
 *
 * @author Easy Redis contributors
 */
@SpringBootApplication
public class NamedMultiInstanceApplication {

	public static void main(String[] args) {
		SpringApplication.run(NamedMultiInstanceApplication.class, args);
	}

}
