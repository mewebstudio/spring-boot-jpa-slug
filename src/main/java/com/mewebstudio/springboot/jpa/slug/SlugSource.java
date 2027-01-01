package com.mewebstudio.springboot.jpa.slug;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a property of an entity, or names several of them on its class, as the source for slug generation.
 *
 * <p><strong>Property-level:</strong></p>
 * <pre>{@code
 * @SlugSource
 * private String title;
 * }</pre>
 * The value of the property is used as the slug source.
 *
 * <p><strong>Class-level (multi-field):</strong></p>
 * <pre>{@code
 * @SlugSource(fields = {"title", "description"})
 * public class Article implements ISluggable { ... }
 * }</pre>
 * The listed field values are joined with {@link #separator()} before slug generation.
 *
 * <p><strong>Dot-notation (related entity field):</strong></p>
 * <pre>{@code
 * @SlugSource(fields = {"category.name", "title"})
 * public class Article implements ISluggable { ... }
 * }</pre>
 * The path is followed through getters or fields. A null value on the way skips the path.
 *
 * <p>When both a class-level and a property-level {@code @SlugSource} are present, class-level takes priority.</p>
 *
 * <p>The slug itself is the property marked with {@link Slug}. The entity has to implement {@link ISluggable} and to
 * register {@link SlugListener}.</p>
 *
 * @since 0.1.9
 */
@Target({ElementType.FIELD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface SlugSource {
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
