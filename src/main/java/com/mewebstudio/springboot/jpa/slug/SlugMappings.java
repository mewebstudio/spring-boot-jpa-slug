package com.mewebstudio.springboot.jpa.slug;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.boot.Metadata;
import org.hibernate.engine.spi.SelfDirtinessTracker;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.type.Type;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * The slug mappings of one {@link EntityManagerFactory}, and access to the slugs and identifiers of its entities.
 * Everything that queries or changes slugs takes names, columns and constraints from here.
 */
final class SlugMappings {
    /**
     * The mappings of all running factories. They have to outlive the start of Hibernate, and there is no place in the
     * factory for them. {@link SlugMappingIntegrator} removes them when a factory is closed. The keys are weak: a
     * factory that is never closed can still be garbage-collected.
     */
    private static final Map<SessionFactoryImplementor, Map<Class<?>, SlugMapping>> byFactory =
        Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Hibernate's side of the factory.
     */
    private final SessionFactoryImplementor factory;

    /**
     * The mappings of all entities with a slug, also of those that the library does not manage.
     */
    private final Map<Class<?>, SlugMapping> byType;

    /**
     * Gives access to the mappings of one factory.
     *
     * @param factory Hibernate's side of the factory.
     * @param byType  The mappings of its entities with a slug.
     */
    private SlugMappings(SessionFactoryImplementor factory, Map<Class<?>, SlugMapping> byType) {
        this.factory = factory;
        this.byType = byType;
    }

    /**
     * Returns the mappings that {@link SlugMappingIntegrator} collected while a factory was built.
     *
     * @param entityManagerFactory The factory, or Spring's proxy for it.
     * @return Its slug mappings.
     * @throws SlugOperationException if there are none, because Hibernate did not find the integrator.
     */
    static SlugMappings of(EntityManagerFactory entityManagerFactory) {
        SessionFactoryImplementor factory = entityManagerFactory.unwrap(SessionFactoryImplementor.class);
        Map<Class<?>, SlugMapping> byType = byFactory.get(factory);
        if (byType == null) {
            throw new SlugOperationException("Hibernate did not run " + SlugMappingIntegrator.class.getName()
                + ": the library's META-INF/services entry is missing from the classpath");
        }
        return new SlugMappings(factory, byType);
    }

    /**
     * Collects the mappings of a new factory.
     *
     * @param factory  The factory that is being built.
     * @param metadata The mapping model of its entities.
     * @throws SlugOperationException if an entity is not set up correctly. The application does not start then.
     */
    static void add(SessionFactoryImplementor factory, Metadata metadata) {
        boolean callbacksEnabled = factory.getSessionFactoryOptions().areJPACallbacksEnabled();
        Map<Class<?>, SlugMapping> byType = new LinkedHashMap<>();
        for (PersistentClass entity : metadata.getEntityBindings()) {
            SlugMapping mapping = SlugMapping.of(entity, callbacksEnabled);
            if (mapping != null) byType.put(mapping.type(), mapping);
        }
        byFactory.put(factory, byType);
    }

    /**
     * Returns the mappings of any running factory with an entity class, for code that does not know the factory of an
     * entity. That is enough to read and set its slug: every factory finds the same property in the same class.
     *
     * @param type The entity class.
     * @return The slug mappings of the factory.
     * @throws SlugOperationException if no factory has the class as an entity with a slug.
     */
    static SlugMappings anyWith(Class<?> type) {
        synchronized (byFactory) {
            for (Map.Entry<SessionFactoryImplementor, Map<Class<?>, SlugMapping>> entry : byFactory.entrySet()) {
                if (entry.getValue().containsKey(type)) return new SlugMappings(entry.getKey(), entry.getValue());
            }
        }
        throw new SlugOperationException(type.getName() + " is not an entity with a mapped slug");
    }

    /**
     * Forgets the mappings of a factory that is being closed.
     *
     * @param factory The factory.
     */
    static void remove(SessionFactoryImplementor factory) {
        byFactory.remove(factory);
    }

    /**
     * Finds the mapping of an entity type.
     *
     * @param type The entity class.
     * @return The mapping, or null if the type is not an {@link ISluggable} entity with a slug that is mapped to a column.
     */
    SlugMapping find(Class<?> type) {
        SlugMapping mapping = byType.get(type);
        return mapping != null && mapping.isManaged() ? mapping : null;
    }

    /**
     * Returns the mapping of an entity type that has to have one. The library does not need to manage its slug.
     *
     * @param type The entity class.
     * @return The mapping.
     * @throws SlugOperationException if the type is not an entity with a mapped slug.
     */
    SlugMapping of(Class<?> type) {
        SlugMapping mapping = byType.get(type);
        if (mapping == null) {
            throw new SlugOperationException(type.getName() + " is not an entity with a mapped slug");
        }
        return mapping;
    }

    /**
     * Tells whether an entity type has a mapped slug, managed or not.
     *
     * @param type The class.
     * @return True if {@link #of} finds a mapping.
     */
    boolean isMapped(Class<?> type) {
        return byType.containsKey(type);
    }

    /**
     * Reads the current slug of an entity.
     *
     * @param entity An entity with a slug, not a proxy.
     * @return The slug, or null if it has none yet.
     */
    String slugOf(ISluggable entity) {
        LegacySlugSupport.Accessor former = formerSlugOf(entity);
        if (former != null) return former.getter().get();
        return (String) persisterOf(entity).getPropertyValue(entity, of(entity.getClass()).property());
    }

    /**
     * Gives an entity another slug.
     *
     * @param entity An entity with a slug, not a proxy.
     * @param slug   The new slug.
     */
    void setSlug(ISluggable entity, String slug) {
        LegacySlugSupport.Accessor former = formerSlugOf(entity);
        if (former != null) {
            former.setter().accept(slug);
            return;
        }
        String property = of(entity.getClass()).property();
        persisterOf(entity).findAttributeMapping(property).setValue(entity, slug);
        // An entity with enhanced bytecode reports its changes itself, but only those made through its own code
        if (entity instanceof SelfDirtinessTracker tracker) tracker.$$_hibernate_trackChange(property);
    }

    /**
     * Reads the identifier of an entity.
     *
     * @param entity An entity, not a proxy.
     * @return The identifier, or null if the entity does not have one yet. Primitive identifiers have a value even then,
     * usually 0; Hibernate knows which one stands for "none".
     */
    Object idOf(Object entity) {
        EntityIdentifierMapping mapping = persisterOf(entity).getIdentifierMapping();
        Object id = mapping.getIdentifier(entity);
        return Boolean.TRUE.equals(mapping.getUnsavedStrategy().isUnsaved(id)) ? null : id;
    }

    /**
     * Returns the unique constraints that the slug of an entity has to satisfy. A slug is taken if it is taken within
     * any of them. Without a composite constraint the slug has to be unique in its column.
     *
     * @param entity An entity with a slug, not a proxy.
     * @return One group per constraint. No group at all means that the slug is not mapped to a column, so there is
     * nothing to compare it with.
     */
    List<ConstraintGroup> groupsOf(ISluggable entity) {
        SlugMapping mapping = find(entity.getClass());
        if (mapping == null) return List.of();
        return mapping.constraints().stream().map(columns -> groupOf(entity, columns)).toList();
    }

    /**
     * Reads some columns of an entity.
     *
     * @param entity  An entity with a slug, not a proxy.
     * @param columns The names of columns in the table of the slug.
     * @return The current values. Columns that no plain property of the entity is mapped to are missing.
     */
    ConstraintGroup groupOf(ISluggable entity, Set<String> columns) {
        SlugMapping mapping = of(entity.getClass());
        EntityPersister persister = persisterOf(entity);
        Map<String, Object> values = new LinkedHashMap<>();
        Map<String, Type> types = new LinkedHashMap<>();
        for (String column : columns) {
            String property = mapping.propertyOf(column);
            if (property != null) {
                values.put(column, persister.getPropertyValue(entity, property));
                types.put(column, persister.getPropertyTypes()[
                    Arrays.asList(persister.getPropertyNames()).indexOf(property)]);
            }
        }
        return new ConstraintGroup(values, types);
    }

    /**
     * Returns the values of all columns that share a unique constraint with the slug, for providers that take them from
     * {@link ISluggableProvider#generateSlug}. {@link #groupsOf} keeps separate constraints apart.
     *
     * @param entity An entity with a slug, not a proxy.
     * @return The values by column name, without the ones that are null.
     */
    Map<String, Object> constraintFieldsOf(ISluggable entity) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (ConstraintGroup group : groupsOf(entity)) {
            group.values().forEach((column, value) -> {
                if (value != null) fields.put(column, value);
            });
        }
        return fields;
    }

    /**
     * Returns the entity types to query for slugs, so that a condition on other columns can be applied. These are the
     * topmost types that have all of these columns: the root of an inheritance hierarchy if the root has them,
     * otherwise the subclasses that do.
     *
     * @param mapping The mapping whose slug column is to be searched.
     * @param columns The columns of the condition.
     * @return The mappings of the types to query.
     */
    List<SlugMapping> typesWith(SlugMapping mapping, Set<String> columns) {
        List<SlugMapping> candidates = byType.values().stream()
            .filter(type -> type.isManaged() == mapping.isManaged() && Objects.equals(type.column(), mapping.column())
                && columns.stream().allMatch(column -> type.propertyOf(column) != null))
            .toList();
        return candidates.stream()
            .filter(type -> candidates.stream()
                .noneMatch(other -> other != type && other.type().isAssignableFrom(type.type())))
            .toList();
    }

    /**
     * Finds the accessors of the former interface, if the slug of an entity is the one that they give access to.
     *
     * @param entity An entity with a slug.
     * @return The accessors, or null if its slug is in another property.
     */
    private LegacySlugSupport.Accessor formerSlugOf(ISluggable entity) {
        SlugMapping mapping = find(entity.getClass());
        return LegacySlugSupport.slugOf(entity, mapping == null ? null : mapping.property());
    }

    /**
     * Returns Hibernate's runtime model of an entity.
     *
     * @param entity An entity, not a proxy.
     * @return The persister of its class.
     */
    private EntityPersister persisterOf(Object entity) {
        return factory.getMappingMetamodel().getEntityDescriptor(entity.getClass());
    }
}
