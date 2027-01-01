package com.mewebstudio.springboot.jpa.slug;

/**
 * The former interface of entities with a slug. It prescribes the names of the accessors for the identifier and the
 * slug. Entities that implement it keep working.
 *
 * <p>To migrate an entity, implement {@link ISluggable} instead, mark the {@code slug} field with {@link Slug}, and
 * remove {@code @Override} from the accessors.</p>
 *
 * @param <ID> the type of the entity's identifier (e.g., {@code Long}, {@code UUID})
 * @see ISluggable
 * @see Slug
 * @deprecated Deprecated since 0.1.9, replaced by {@link ISluggable} with {@link Slug}; will be removed in 1.0.0
 */
@Deprecated(since = "0.1.9", forRemoval = true)
public interface ISlugSupport<ID> extends ISluggable {
    /**
     * Returns the unique identifier of the entity.
     *
     * @return the entity ID
     */
    ID getId();

    /**
     * Returns the current slug value of the entity.
     *
     * @return the slug
     */
    String getSlug();

    /**
     * Sets the slug value of the entity.
     *
     * @param slug the slug to set
     */
    void setSlug(String slug);
}
