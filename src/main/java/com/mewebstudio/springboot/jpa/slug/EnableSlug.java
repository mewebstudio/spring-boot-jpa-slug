package com.mewebstudio.springboot.jpa.slug;

import org.springframework.context.annotation.Import;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * {@code @EnableSlug} is a configuration annotation that enables automatic slug generation
 * in a Spring Boot application.
 *
 * <p>This annotation imports {@link SlugAutoConfiguration} into the Spring application context
 * and optionally allows specifying a custom {@link ISlugGenerator} implementation.</p>
 *
 * <p>An entity gets a slug if it implements {@link ISluggable}, marks a property with {@link Slug} and registers
 * {@link SlugListener}.</p>
 *
 * <p>By default, {@link DefaultSlugGenerator} is used. To provide custom slug generation logic, supply your own
 * implementation of the {@code ISlugGenerator} interface.</p>
 *
 * <p><strong>Example usage:</strong></p>
 * <pre>{@code
 * @EnableSlug(generator = CustomSlugGenerator.class)
 * @SpringBootApplication
 * public class MyApplication {
 *     public static void main(String[] args) {
 *         SpringApplication.run(MyApplication.class, args);
 *     }
 * }
 * }</pre>
 *
 * @see ISlugGenerator
 * @see DefaultSlugGenerator
 * @see SlugAutoConfiguration
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Import(SlugAutoConfiguration.class)
public @interface EnableSlug {
    /**
     * Specifies the slug generator class to use.
     *
     * @return the class implementing {@link ISlugGenerator}
     */
    Class<? extends ISlugGenerator> generator() default DefaultSlugGenerator.class;

    /**
     * Refreshes the slugs of dependent entities when a related entity changes, see {@link SlugCascadeListener}.
     * Off by default.
     *
     * @return true to enable cascade updates
     */
    boolean cascade() default false;
}
