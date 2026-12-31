package com.mewebstudio.springboot.jpa.slug;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry for managing the global {@link ISluggableProvider} and cascade slug dependencies.
 */
public class SlugRegistry {
    /**
     * Describes a dependent entity whose slug must be refreshed when an intermediate entity updates.
     *
     * <p>For example, if {@code Article} has {@code @SlugSource(fields = {"category.name", "title"})},
     * a {@code CascadeDependency("category", "Article")} is registered under {@code Category.class}.</p>
     *
     * @param fieldName      The field on the dependent entity referencing the intermediate entity.
     * @param entityName     The JPQL entity name for the dependent entity.
     * @param sourceProperty The property of the intermediate entity that the slug is built from. If {@code null},
     *                       any update of the intermediate entity refreshes the slug.
     */
    public record CascadeDependency(String fieldName, String entityName, String sourceProperty) {
        /**
         * Validates that {@code fieldName} and {@code entityName} are valid JPA identifiers.
         *
         * @throws IllegalArgumentException if {@code fieldName} or {@code entityName} are not valid JPA identifiers.
         */
        public CascadeDependency {
            if (!Constants.SAFE_IDENTIFIER.matcher(fieldName).matches()) {
                throw new IllegalArgumentException("Invalid field name for slug cascade: " + fieldName);
            }
            if (!Constants.SAFE_IDENTIFIER.matcher(entityName).matches()) {
                throw new IllegalArgumentException("Invalid entity name for slug cascade: " + entityName);
            }
        }

        /**
         * Creates a dependency that is refreshed on any update of the intermediate entity.
         *
         * @param fieldName  The field on the dependent entity referencing the intermediate entity.
         * @param entityName The JPQL entity name for the dependent entity.
         */
        public CascadeDependency(String fieldName, String entityName) {
            this(fieldName, entityName, null);
        }
    }

    /**
     * Generates the slugs of all entities in this JVM. Null until {@link EnableSlug} or the application has set it.
     */
    private static ISluggableProvider slugProvider;

    /**
     * Key: intermediate entity class (e.g. {@code Category.class})
     * Value: dependent entities whose slugs reference that intermediate entity
     */
    private static final Map<Class<?>, List<CascadeDependency>> cascadeDependents = new ConcurrentHashMap<>();

    /**
     * Private constructor to prevent instantiation of this utility class.
     */
    private SlugRegistry() {
    }

    /**
     * Sets the global provider to be used for slug generation.
     *
     * @param provider The provider, or null to unset it.
     * @since 0.1.9
     */
    public static void setSluggableProvider(ISluggableProvider provider) {
        slugProvider = provider;
    }

    /**
     * Returns the global provider.
     *
     * @return The provider currently set. One that was set with {@code setSlugProvider} is returned in the new form.
     * @throws SlugOperationException if no provider has been set.
     * @since 0.1.9
     */
    public static ISluggableProvider getSluggableProvider() {
        if (slugProvider == null) {
            throw new SlugOperationException("ISluggableProvider not set");
        }
        return slugProvider;
    }

    /**
     * Sets a former provider as the global provider.
     *
     * @param provider The provider, or null to unset it.
     * @deprecated Deprecated since 0.1.9, replaced by {@link #setSluggableProvider}; will be removed in 1.0.0
     */
    @Deprecated(since = "0.1.9", forRemoval = true)
    @SuppressWarnings("removal")
    public static void setSlugProvider(ISlugProvider provider) {
        slugProvider = LegacySlugSupport.toSluggableProvider(provider);
    }

    /**
     * Returns the global provider in its former form.
     *
     * @return The object that was set with {@link #setSlugProvider}, or one that passes on to the provider currently set.
     * @throws SlugOperationException if no provider has been set.
     * @deprecated Deprecated since 0.1.9, replaced by {@link #getSluggableProvider}; will be removed in 1.0.0
     */
    @Deprecated(since = "0.1.9", forRemoval = true)
    @SuppressWarnings("removal")
    public static ISlugProvider getSlugProvider() {
        if (slugProvider == null) {
            throw new SlugOperationException("ISlugProvider not set");
        }
        return LegacySlugSupport.toSlugProvider(slugProvider);
    }

    /**
     * Registers a cascade dependency: when {@code intermediateClass} is updated,
     * the slugs of all dependent entities described by {@code dependency} will be refreshed.
     *
     * @param intermediateClass The intermediate entity class whose updates trigger slug refreshes.
     * @param dependency        The {@link CascadeDependency} describing the dependent entity and its slug
     *                          relationship to the intermediate entity.
     */
    public static void registerCascadeDependent(Class<?> intermediateClass, CascadeDependency dependency) {
        cascadeDependents.computeIfAbsent(intermediateClass, k -> new ArrayList<>()).add(dependency);
    }

    /**
     * Returns the list of cascade dependencies for the given intermediate entity class.
     *
     * @param type The intermediate entity class.
     * @return A list of {@link CascadeDependency} instances representing dependent entities whose slugs
     * should be refreshed when the intermediate entity updates. That includes the ones that refer to a superclass of
     * it. Returns an empty list if none are registered.
     */
    public static List<CascadeDependency> getCascadeDependents(Class<?> type) {
        List<CascadeDependency> dependents = new ArrayList<>();
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            dependents.addAll(cascadeDependents.getOrDefault(current, Collections.emptyList()));
        }
        return dependents;
    }

    /**
     * Clears all registered cascade dependents. Primarily for testing and re-initialization.
     */
    public static void clearCascadeDependents() {
        cascadeDependents.clear();
    }
}
