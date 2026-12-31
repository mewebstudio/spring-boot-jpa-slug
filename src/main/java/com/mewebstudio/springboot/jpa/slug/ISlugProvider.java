package com.mewebstudio.springboot.jpa.slug;

import java.util.Collections;
import java.util.Map;

/**
 * The former interface of custom slug providers. Providers that implement it keep working.
 *
 * @deprecated Deprecated since 0.1.9, replaced by {@link ISluggableProvider}; will be removed in 1.0.0
 */
@Deprecated(since = "0.1.9", forRemoval = true)
public interface ISlugProvider {
    /**
     * Generates a slug for the given entity using the provided base slug.
     * <p>Implementations may apply additional rules such as uniqueness checks, suffixes, or normalization.</p>
     *
     * @param entity                    The entity for which the slug is being generated, or the
     *                                  {@code SlugEntityView} of one that does not implement {@code ISlugSupport}.
     * @param slug                      The base slug, already normalized by the {@link ISlugGenerator}.
     *                                  Implementations use it as it is.
     * @param compositeConstraintFields Map of column names to values that are part of composite unique constraints with
     *                                  slug. For example, if there's a unique constraint on (locale, slug), this map
     *                                  will contain {"locale": "en-US"}. This allows the slug generator to check
     *                                  uniqueness within the scope of these constraint fields. The fields of all
     *                                  constraints are merged; the default implementation reads the constraints from
     *                                  the entity instead.
     * @return A valid and unique slug string to be assigned to the entity.
     */
    String generateSlug(Object entity, String slug, Map<String, Object> compositeConstraintFields);

    /**
     * Default implementation for backward compatibility.
     * Calls the new method with an empty map.
     *
     * @param entity The entity for which the slug is being generated.
     * @param slug   The base slug string derived from the entity's annotated {@link SlugSource}.
     * @return A valid and unique slug string to be assigned to the entity.
     */
    default String generateSlug(Object entity, String slug) {
        return generateSlug(entity, slug, Collections.emptyMap());
    }
}
