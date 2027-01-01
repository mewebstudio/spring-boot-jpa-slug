package com.mewebstudio.springboot.jpa.slug;

import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Keeps entities and providers of the time before {@link ISluggable} working. What the library still has to know about
 * {@link ISlugSupport}, {@link ISlugProvider} and {@link SlugEntityView} is here, except for the two accessors in
 * {@link SlugRegistry}. All of it will be removed in 1.0.0.
 */
@SuppressWarnings("removal")
final class LegacySlugSupport {
    /**
     * The property that {@link ISlugSupport} makes every entity declare. The library names it nowhere else.
     */
    static final String SLUG_PROPERTY = "slug";

    /**
     * Only holds static members.
     */
    private LegacySlugSupport() {
    }

    /**
     * The slug of an entity, read and written through {@link ISlugSupport}. Its accessors can do more than that.
     *
     * @param getter Reads the slug.
     * @param setter Writes the slug.
     */
    record Accessor(Supplier<String> getter, Consumer<String> setter) {
    }

    /**
     * A provider that a former one can tell among which rows a slug has to be unique. In version 0.1.8 the default
     * provider learned that from the constraint fields. A provider that replaced it could therefore pass on others than
     * it had received, for example none at all for slugs that are unique everywhere.
     */
    interface FormerDefaultProvider extends ISluggableProvider {
        /**
         * Generates a slug that is unique among certain rows, and within every unique constraint in any case.
         *
         * @param entity The entity.
         * @param slug   The base slug.
         * @param fields The values that these rows have, by column name. Null values and unknown names do not count.
         * @return The slug.
         */
        String generateSlugWithin(ISluggable entity, String slug, Map<String, Object> fields);
    }

    /**
     * A provider that can also serve an object that is not {@link ISluggable}, as the one of 0.1.8 could.
     */
    interface UnmanagedSlugs {
        /**
         * Generates a slug for an object that does not implement {@link ISluggable}.
         *
         * @param entity                    The object. Its slug is in the property that {@link #findUnmanagedSlugProperty} describes.
         * @param slug                      The base slug.
         * @param compositeConstraintFields The values of the constraint columns.
         * @return A slug that no stored entity of the type has.
         */
        String generateUnmanaged(Object entity, String slug, Map<String, Object> compositeConstraintFields);
    }

    /**
     * Returns the name of the property that {@link ISlugSupport} makes an entity declare for its slug.
     *
     * @param type The entity class.
     * @return The name, or null if the class does not implement the interface.
     */
    static String slugPropertyOf(Class<?> type) {
        return ISlugSupport.class.isAssignableFrom(type) ? SLUG_PROPERTY : null;
    }

    /**
     * Tells whether an entity type uses nothing but what was there before {@link ISluggable}. Such an entity worked, or
     * was ignored, in version 0.1.8, and must not be rejected before 1.0.0.
     *
     * @param type    The entity class. It implements {@link ISluggable} in some way.
     * @param sources Its slug sources.
     * @return True if it is an {@link ISluggable} only through {@link ISlugSupport}, and has neither {@link Slug} nor
     * {@link SlugSource}.
     */
    static boolean isFormerModel(Class<?> type, SlugSources sources) {
        return isFormerOnly(type) && SlugProperties.slugNamesIn(type).isEmpty()
            && (sources.isEmpty() || sources.isLegacy());
    }

    /**
     * Tells whether nothing but {@link ISlugSupport} can make a type an {@link ISluggable}.
     *
     * @param type A class or an interface.
     * @return True if neither the type itself, nor a superclass, nor another interface declares {@link ISluggable}.
     */
    private static boolean isFormerOnly(Class<?> type) {
        if (type == ISlugSupport.class) return true;
        if (type == ISluggable.class) return false;
        Class<?> superclass = type.getSuperclass();
        return Arrays.stream(type.getInterfaces()).allMatch(LegacySlugSupport::isFormerOnly)
            && (superclass == null || isFormerOnly(superclass));
    }

    /**
     * Finds the property that {@link SlugAutoConfiguration#slugExists} searches if an entity does not implement
     * {@link ISluggable}. In version 0.1.8 that worked for every entity with a property of this name.
     *
     * @param entity The mapping model of the entity type.
     * @return The property, or null if there is no text property of that name with a column of its own.
     */
    static Property findUnmanagedSlugProperty(PersistentClass entity) {
        return entity.getPropertyClosure().stream()
            .filter(it -> it.getName().equals(SLUG_PROPERTY) && SlugProperties.singleColumn(it) != null
                && it.getType().getReturnedClass() == String.class)
            .findFirst()
            .orElse(null);
    }

    /**
     * Gives access to the slug through {@link ISlugSupport}.
     *
     * @param entity   An entity with a slug.
     * @param property The name of the property that holds the slug, or null if none is mapped to a column. The
     *                 accessors of the interface are the only way to the slug then.
     * @return The accessors, or null if the slug of the entity is not the one of the interface.
     */
    static Accessor slugOf(ISluggable entity, String property) {
        if (entity instanceof ISlugSupport<?> former && (property == null || property.equals(SLUG_PROPERTY))) {
            return new Accessor(former::getSlug, former::setSlug);
        }
        return null;
    }

    /**
     * Makes a former provider usable wherever a provider is needed now.
     *
     * @param provider The former provider, or null.
     * @return The new form. A provider that has the new form underneath is unwrapped instead of wrapped again.
     */
    static ISluggableProvider toSluggableProvider(ISlugProvider provider) {
        if (provider == null) return null;
        return provider instanceof FormerProviderView view ? view.provider : new FormerProviderAdapter(provider);
    }

    /**
     * Hands a provider to code that still expects the former type.
     *
     * @param provider The provider.
     * @return The former type. A provider that was set in the former form comes back as the same object.
     */
    static ISlugProvider toSlugProvider(ISluggableProvider provider) {
        return provider instanceof FormerProviderAdapter adapter ? adapter.provider : new FormerProviderView(provider);
    }

    /**
     * A former provider in the new form.
     *
     * @param provider The provider of the application.
     */
    private record FormerProviderAdapter(ISlugProvider provider) implements ISluggableProvider {
        /**
         * Asks the former provider. It can expect {@link ISlugSupport}, so other entities are wrapped for it.
         *
         * @param entity                    The entity.
         * @param slug                      The base slug.
         * @param compositeConstraintFields The values of the constraint columns.
         * @return The slug of the former provider.
         */
        @Override
        public String generateSlug(ISluggable entity, String slug, Map<String, Object> compositeConstraintFields) {
            Object former = entity instanceof ISlugSupport<?> ? entity : new SlugEntityView(entity);
            return provider.generateSlug(former, slug, compositeConstraintFields);
        }
    }

    /**
     * A provider in the former form. Former providers use it to call the one that they have replaced.
     *
     * @param provider The provider that does the work.
     */
    private record FormerProviderView(ISluggableProvider provider) implements ISlugProvider {
        /**
         * Asks the provider for the entity itself: a wrapper is removed.
         *
         * @param entity                    The entity, the {@link SlugEntityView} of one, or an object that the application passes in.
         * @param slug                      The base slug.
         * @param compositeConstraintFields The values of the constraint columns, or the ones that the former provider
         *                                  wants to have considered instead.
         * @return The slug of the provider.
         * @throws SlugOperationException if the object is not {@link ISluggable} and the provider needs that.
         */
        @Override
        public String generateSlug(Object entity, String slug, Map<String, Object> compositeConstraintFields) {
            Object target = entity instanceof SlugEntityView view ? view.sluggable() : entity;
            if (target instanceof ISluggable sluggable) {
                return provider instanceof FormerDefaultProvider former
                    ? former.generateSlugWithin(sluggable, slug, compositeConstraintFields)
                    : provider.generateSlug(sluggable, slug, compositeConstraintFields);
            }
            if (provider instanceof UnmanagedSlugs unmanaged) {
                return unmanaged.generateUnmanaged(target, slug, compositeConstraintFields);
            }
            throw new SlugOperationException("The current ISluggableProvider only serves ISluggable entities");
        }
    }
}
