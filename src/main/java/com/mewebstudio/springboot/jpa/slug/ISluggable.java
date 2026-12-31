package com.mewebstudio.springboot.jpa.slug;

/**
 * Marks an entity whose slug is managed by this library. It has no members, so it says nothing about the names of the
 * properties: {@link Slug} marks the one that holds the slug, and {@link SlugSource} says what the slug is built from.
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
 * <p>Start-up fails if one of the pieces is missing: the interface, the {@link SlugListener} or the property for the
 * slug. An abstract entity can leave the last two to its subclasses. If the application has registered another listener
 * of its own, which can call {@link SlugListener}, there is only a warning.</p>
 *
 * @see Slug
 * @see SlugSource
 * @see SlugListener
 * @since 0.1.9
 */
public interface ISluggable {
}
