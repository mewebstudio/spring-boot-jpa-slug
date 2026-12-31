package com.mewebstudio.springboot.jpa.slug;

/**
 * What a former {@link ISlugProvider} receives for an entity that does not implement {@link ISlugSupport}. The
 * identifier and the slug are the mapped ones of the entity. An {@link ISluggableProvider} receives the entity itself
 * and never sees this class.
 *
 * @since 0.1.9
 * @deprecated Deprecated since 0.1.9, replaced by {@link ISluggableProvider}, which receives the entity itself; will be
 * removed in 1.0.0
 */
@Deprecated(since = "0.1.9", forRemoval = true)
@SuppressWarnings("removal")
public final class SlugEntityView implements ISlugSupport<Object> {
    /**
     * The entity that is seen through this view.
     */
    private final ISluggable entity;

    /**
     * Knows which properties hold its identifier and its slug. Found on first use.
     */
    private SlugMappings mappings;

    /**
     * Creates the view of an entity.
     *
     * @param entity The entity.
     */
    SlugEntityView(ISluggable entity) {
        this.entity = entity;
    }

    /**
     * Returns the entity itself, for providers that need more than its slug.
     *
     * @return The entity.
     * @since 0.1.9
     */
    public Object getEntity() {
        return entity;
    }

    /**
     * Returns the entity with its type.
     *
     * @return The entity.
     */
    ISluggable sluggable() {
        return entity;
    }

    /**
     * Reads the identifier of the {@link #getEntity() entity}.
     *
     * @return The identifier, or null if the entity does not have one yet.
     */
    @Override
    public Object getId() {
        return mappings().idOf(entity);
    }

    /**
     * Reads the property marked with {@link Slug}.
     *
     * @return The slug, or null if the entity has none yet.
     */
    @Override
    public String getSlug() {
        return mappings().slugOf(entity);
    }

    /**
     * Changes the property marked with {@link Slug} in the {@link #getEntity() entity}.
     *
     * @param slug The new slug.
     */
    @Override
    public void setSlug(String slug) {
        mappings().setSlug(entity, slug);
    }

    /**
     * Returns mappings that know the class of the entity. Any factory that has the class can tell which properties
     * these are.
     *
     * @return The mappings.
     */
    private SlugMappings mappings() {
        if (mappings == null) mappings = SlugMappings.anyWith(entity.getClass());
        return mappings;
    }
}
