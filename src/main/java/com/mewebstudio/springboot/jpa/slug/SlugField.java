package com.mewebstudio.springboot.jpa.slug;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The former name of {@link SlugSource}, with the same attributes and the same meaning. An entity can use only one of
 * them.
 *
 * @deprecated Deprecated since 0.1.9, replaced by {@code @SlugSource}; will be removed in 1.0.0
 */
@Deprecated(since = "0.1.9", forRemoval = true)
@Target({ElementType.FIELD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface SlugField {
    /**
     * The names of the properties, or dot-notation paths into related entities, that a class lists. Without effect on a
     * property.
     *
     * @return The names and paths.
     */
    String[] fields() default {};

    /**
     * What a class puts between the values of its {@link #fields()} before the slug is generated.
     *
     * @return The separator. The default space becomes a hyphen in the slug.
     */
    String separator() default " ";
}
