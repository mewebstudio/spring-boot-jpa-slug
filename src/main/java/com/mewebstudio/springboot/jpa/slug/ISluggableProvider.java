package com.mewebstudio.springboot.jpa.slug;

import java.util.Collections;
import java.util.Map;

/**
 * Interface to be implemented by custom slug providers.
 *
 * <p>A provider turns the base slug of an entity into its final slug. {@link EnableSlug} sets up one that appends a
 * numeric suffix until the slug is unique. Set another one with {@link SlugRegistry#setSluggableProvider}.</p>
 *
 * @see SlugRegistry
 * @since 0.1.9
 */
public interface ISluggableProvider {
    /**
     * Generates a slug for the given entity using the provided base slug.
     *
     * <p>Implementations may apply additional rules such as uniqueness checks or suffixes.</p>
     *
     * @param entity                    The entity for which the slug is being generated, never a proxy or a wrapper.
     * @param slug                      The base slug, already normalized by the {@link ISlugGenerator}. Implementations
     *                                  use it as it is.
     * @param compositeConstraintFields The values of the columns that form a unique constraint together with the slug,
     *                                  by column name. With a constraint on {@code (locale, slug)}, that is for example
     *                                  {@code {"locale": "en"}}. The columns of all constraints are merged, and empty
     *                                  values are left out.
     * @return The slug to assign to the entity. It must not be blank.
     * @since 0.1.9
     */
    String generateSlug(ISluggable entity, String slug, Map<String, Object> compositeConstraintFields);

    /**
     * Generates a slug without values of constraint columns.
     *
     * @param entity The entity for which the slug is being generated.
     * @param slug   The base slug.
     * @return The slug to assign to the entity.
     * @since 0.1.9
     */
    default String generateSlug(ISluggable entity, String slug) {
        return generateSlug(entity, slug, Collections.emptyMap());
    }
}
