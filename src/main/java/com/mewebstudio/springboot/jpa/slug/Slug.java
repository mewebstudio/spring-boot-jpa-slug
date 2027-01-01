package com.mewebstudio.springboot.jpa.slug;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks the property that holds the slug of an entity. The property can have any name:
 *
 * <pre>{@code
 * @Entity
 * @EntityListeners(SlugListener.class)
 * public class Article implements ISluggable {
 *     @Id
 *     @GeneratedValue
 *     private Long id;
 *
 *     @SlugSource
 *     private String title;
 *
 *     @Slug
 *     @Column(unique = true)
 *     private String permalink;
 * }
 * }</pre>
 *
 * <p>The entity has to implement {@link ISluggable} and to register {@link SlugListener}. Otherwise, the application
 * does not start.</p>
 *
 * <p>The property has to be a persistent {@link String} of the entity or of one of its superclasses, with a column of
 * its own. An entity, including its superclasses, can have only one. Anything else fails at start-up.</p>
 *
 * <p>{@link SlugSource} is the counterpart: it marks what a slug is built from.</p>
 *
 * @since 0.1.9
 */
@Target({ElementType.FIELD, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Slug {
}
