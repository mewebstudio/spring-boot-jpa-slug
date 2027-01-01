package com.mewebstudio.springboot.jpa.slug;

import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.SingularAttribute;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.service.spi.EventListenerRegistry;
import org.hibernate.event.spi.EventType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Autoconfiguration class for enabling slug generation in JPA entities.
 *
 * <p>Imported by {@link EnableSlug}, and active if JPA is on the classpath.</p>
 *
 * <p>Responsibilities:</p>
 * <ul>
 *   <li>Registers the {@link ISlugGenerator} and the {@link ISluggableProvider} for unique slug generation.</li>
 *   <li>If {@link EnableSlug#cascade()} is set: scans JPA entity metadata to build a cascade dependency map for
 *       dot-notation {@code @SlugSource} paths, and registers {@link SlugCascadeListener} with Hibernate so that
 *       updating an intermediate entity (e.g. {@code Category}) automatically refreshes the slug of dependent entities
 *       (e.g. {@code Article}).</li>
 * </ul>
 *
 * @see EnableSlug
 * @see ISlugGenerator
 * @see ISluggable
 * @see Slug
 * @see SlugRegistry
 */
@Configuration
@ConditionalOnClass(EntityManager.class)
public class SlugAutoConfiguration {
    /**
     * The context in which the bean with {@link EnableSlug} is looked up.
     */
    private final ApplicationContext context;

    /**
     * The factory whose entities get slugs. Hibernate has to be behind it.
     */
    private final EntityManagerFactory entityManagerFactory;

    /**
     * Takes part in the transaction of the caller, so that a check for existing slugs sees what it has written.
     */
    private final EntityManager entityManager;

    /**
     * How the entities of the factory map their slugs. Not needed, and not read, unless slug support is enabled.
     */
    private volatile SlugMappings mappings;

    /**
     * Constructs the slug autoconfiguration with required dependencies.
     *
     * @param context              The context in which the bean with {@link EnableSlug} is looked up.
     * @param entityManagerFactory Provides the factory whose entities get slugs. The application defines it, not the
     *                             library. It is resolved right here.
     * @throws SlugOperationException if there is no such factory, or no single one to choose.
     */
    public SlugAutoConfiguration(
        ApplicationContext context, ObjectProvider<EntityManagerFactory> entityManagerFactory
    ) {
        this.context = context;
        this.entityManagerFactory = EntityManagerFactories.require(entityManagerFactory);
        this.entityManager = SharedEntityManagerCreator.createSharedEntityManager(this.entityManagerFactory);
    }

    /**
     * Puts the generator and the provider in place and registers the Hibernate listeners. Does nothing unless a bean
     * carries {@link EnableSlug}. Spring calls this once, before the application can save anything.
     *
     * @throws Exception              if the slug generator cannot be instantiated.
     * @throws SlugOperationException if Hibernate did not collect the slug mappings while it started.
     */
    @PostConstruct
    @Transactional
    public void configureSlugSupport() throws Exception {
        EnableSlug enableSlug = findEnableSlug();
        if (enableSlug == null) return;

        SlugUtil.setGenerator(enableSlug.generator().getDeclaredConstructor().newInstance());
        SlugRegistry.setSluggableProvider(new UniqueSlugProvider());

        if (enableSlug.cascade()) buildCascadeMap();
        registerListeners(enableSlug.cascade());
    }

    /**
     * Appends a numeric suffix to the base slug until no other entity has it.
     */
    private final class UniqueSlugProvider implements LegacySlugSupport.FormerDefaultProvider, LegacySlugSupport.UnmanagedSlugs {
        /**
         * Creates the provider of this configuration.
         */
        private UniqueSlugProvider() {
        }

        /**
         * Returns the first candidate that is neither stored nor reserved by an entity of the same transaction.
         *
         * @param entity                    The entity.
         * @param slug                      The base slug. It is used without a suffix if it is free.
         * @param compositeConstraintFields Not used: merged fields cannot tell which of them belong to the same
         *                                  constraint. The constraints are read from the entity instead.
         * @return A slug that is unique within every constraint that includes it. If the slug is not mapped to a column,
         * that is the base slug.
         * @throws SlugOperationException if the base slug is blank, all suffixes are taken, or the database cannot be
         *                                asked.
         */
        @Override
        public String generateSlug(ISluggable entity, String slug, Map<String, Object> compositeConstraintFields) {
            List<ConstraintGroup> groups = mappings().groupsOf(entity);
            return firstFree(slug, takenWithin(entity, groups));
        }

        /**
         * Returns the first candidate that is also free among the rows with certain values.
         *
         * @param entity The entity.
         * @param slug   The base slug.
         * @param fields The values. The rows are not checked a second time if a unique constraint covers them already.
         * @return The slug.
         * @throws SlugOperationException in the same cases as {@link #generateSlug}.
         */
        @Override
        public String generateSlugWithin(ISluggable entity, String slug, Map<String, Object> fields) {
            SlugMapping mapping = mappings().find(entity.getClass());
            if (mapping == null) return generateSlug(entity, slug, fields);
            Map<String, Object> given = new LinkedHashMap<>(fields);
            given.values().removeIf(Objects::isNull);
            Map<String, Object> conditions = conditionsOf(mapping, given);
            List<ConstraintGroup> groups = mappings().groupsOf(entity);
            boolean isCovered = groups.stream()
                .anyMatch(group -> conditions.entrySet().containsAll(group.values().entrySet()));
            Predicate<String> isTaken = takenWithin(entity, groups);
            return firstFree(slug, isCovered
                ? isTaken
                : isTaken.or(candidate -> !isFreeWithin(entity, candidate, conditions)));
        }

        /**
         * Builds the check for the unique constraints of an entity.
         *
         * @param entity The entity that is going to have the slug.
         * @param groups The unique constraints to satisfy. Without any, there is nothing to compare a slug with.
         * @return Tells whether a candidate is in use.
         */
        private Predicate<String> takenWithin(ISluggable entity, List<ConstraintGroup> groups) {
            return groups.isEmpty() ? candidate -> false : candidate -> isTaken(entity, candidate, groups);
        }

        /**
         * Returns the first candidate that no stored entity of the type has, for an object that the library does not
         * manage.
         *
         * @param entity                    The object.
         * @param slug                      The base slug.
         * @param compositeConstraintFields The values that have to match as well.
         * @return The slug. It is the base slug if the object has no mapped slug.
         */
        @Override
        public String generateUnmanaged(Object entity, String slug, Map<String, Object> compositeConstraintFields) {
            Class<?> type = entity.getClass();
            return firstFree(slug, mappings().isMapped(type)
                ? candidate -> slugExists(type, candidate, null, compositeConstraintFields)
                : candidate -> false);
        }

        /**
         * Appends suffixes to a slug until a candidate is free.
         *
         * @param slug    The base slug.
         * @param isTaken Tells whether a candidate is in use.
         * @return The first free candidate.
         * @throws SlugOperationException if the base slug is blank, all suffixes are taken, or the check fails.
         */
        private String firstFree(String slug, Predicate<String> isTaken) {
            try {
                if (slug == null || slug.isBlank()) throw new SlugOperationException("Base slug cannot be blank");

                String candidate = slug;
                for (int suffix = 2; isTaken.test(candidate); suffix++) {
                    if (suffix > Constants.MAX_SLUG_ATTEMPTS + 1) {
                        throw new SlugOperationException("Unable to generate unique slug for: " + slug + ", after "
                            + Constants.MAX_SLUG_ATTEMPTS + " attempts");
                    }
                    candidate = slug + "-" + suffix;
                }
                return candidate;
            } catch (Exception e) {
                throw new SlugOperationException("ISluggableProvider failed: " + e.getMessage(), e);
            }
        }

        /**
         * Checks one candidate against the other entities of the transaction and against the database. Both are
         * necessary: new entities are written at the end of the transaction, and queries do not find them until then.
         *
         * @param entity The entity that is going to have the slug. It never competes with itself.
         * @param slug   The candidate.
         * @param groups The unique constraints to satisfy, see {@link SlugMappings#groupsOf}.
         * @return True if another entity has the slug within at least one of the constraints.
         */
        private boolean isTaken(ISluggable entity, String slug, List<ConstraintGroup> groups) {
            SlugTransaction transaction = SlugTransaction.current();
            if (transaction != null && transaction.isReserved(entity, slug, groups, mappings())) return true;
            SlugMapping mapping = mappings().of(entity.getClass());
            Object id = mappings().idOf(entity);
            return groups.stream().map(ConstraintGroup::values)
                .anyMatch(group -> mappings().typesWith(mapping, group.keySet()).stream()
                    .anyMatch(type -> isStored(type, slug, id, group, type.hasSubclassTables())));
        }

        /**
         * Checks one candidate among the rows with certain values, like the default provider of version 0.1.8.
         *
         * @param entity     The entity that is going to have the slug. It never competes with itself.
         * @param slug       The candidate.
         * @param conditions The values by column name.
         * @return True if no other entity with these values has the slug.
         */
        private boolean isFreeWithin(ISluggable entity, String slug, Map<String, Object> conditions) {
            SlugTransaction transaction = SlugTransaction.current();
            if (transaction != null && transaction.isReservedWithin(entity, slug, conditions, mappings())) return false;
            return !isStoredAnywhere(mappings().of(entity.getClass()), slug, mappings().idOf(entity), conditions);
        }
    }

    /**
     * Checks whether a given slug already exists in the database for the specified entity type. Entity types that share
     * the column of the slug, such as the subclasses in a single-table hierarchy, share their slugs as well.
     *
     * @param entityClass               The entity class to check.
     * @param slug                      The slug to check for existence.
     * @param entityId                  The ID of the entity to exclude from the check (useful for updates), or null.
     * @param compositeConstraintFields A map of additional column or property names and values to apply as constraints
     *                                  when checking for slug existence (e.g., for composite uniqueness), or null. All of them have to match; a null
     *                                  value matches entities without a value. Names that are not mapped are ignored.
     * @return True if the slug exists for another entity, false otherwise.
     * @throws RuntimeException if the query fails. The error is never reported as "does not exist", because that would
     *                          let a duplicate slug through.
     */
    protected boolean slugExists(Class<?> entityClass, String slug, Object entityId,
                                 Map<String, Object> compositeConstraintFields) {
        if (slug == null || slug.isBlank()) return false;

        SlugMapping mapping = mappings().of(entityClass);
        return isStoredAnywhere(mapping, slug, entityId,
            compositeConstraintFields == null ? Map.of() : conditionsOf(mapping, compositeConstraintFields));
    }

    /**
     * Checks whether a given slug already exists in the database for the specified entity type, ignoring the entity with
     * the provided ID.
     *
     * @param entityClass The entity class to check.
     * @param slug        The slug to check for existence.
     * @param entityId    The ID of the entity to exclude from the check, or null.
     * @return True if the slug exists for another entity, false otherwise.
     */
    protected boolean slugExists(Class<?> entityClass, String slug, Object entityId) {
        return slugExists(entityClass, slug, entityId, Collections.emptyMap());
    }

    /**
     * Returns the slug mappings of the factory.
     *
     * @return The mappings.
     */
    private SlugMappings mappings() {
        SlugMappings result = mappings;
        if (result == null) {
            result = SlugMappings.of(entityManagerFactory);
            mappings = result;
        }
        return result;
    }

    /**
     * Finds the columns for some names.
     *
     * @param mapping The mapping of the entity type.
     * @param fields  Values by the name of a column or property.
     * @return The values by column name, without the ones whose name is not mapped.
     */
    private static Map<String, Object> conditionsOf(SlugMapping mapping, Map<String, Object> fields) {
        Map<String, Object> conditions = new LinkedHashMap<>();
        fields.forEach((name, value) -> {
            String column = mapping.columnOf(name);
            if (column != null) conditions.put(column, value);
        });
        return conditions;
    }

    /**
     * Queries for another entity with a slug, in the table of an entity type as well as in those of its subclasses.
     *
     * @param mapping    The slug mapping of the entity type.
     * @param slug       The slug to look for.
     * @param entityId   The identifier of the entity to leave out, or null if it does not have one yet.
     * @param conditions The values that have to match, by column name.
     * @return True if there is such an entity.
     */
    private boolean isStoredAnywhere(SlugMapping mapping, String slug, Object entityId,
                                     Map<String, Object> conditions) {
        return mappings().typesWith(mapping, conditions.keySet()).stream()
            .anyMatch(type -> isStored(type, slug, entityId, conditions, false));
    }

    /**
     * Queries for another entity of one type that has a given slug. The case of letters makes no difference. The query
     * does not flush: it runs while Hibernate prepares an entity for its insert or update, and a flush at that point
     * would try to write the incomplete entity.
     *
     * @param mapping     The slug mapping of the type to query.
     * @param slug        The slug to look for.
     * @param entityId    The identifier of the entity to leave out, or null if it does not have one yet.
     * @param conditions  The values that have to match, by column name. A null value matches rows without a value.
     * @param isExactType Whether to leave out subclasses.
     * @return True if there is such an entity.
     */
    private boolean isStored(SlugMapping mapping, String slug, Object entityId, Map<String, Object> conditions,
                             boolean isExactType) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Long> query = cb.createQuery(Long.class);
        Root<?> root = query.from(mapping.type());

        List<jakarta.persistence.criteria.Predicate> predicates = new ArrayList<>();
        predicates.add(cb.equal(cb.lower(root.get(mapping.property())), slug.toLowerCase(Locale.ROOT)));
        if (entityId != null) {
            predicates.add(cb.notEqual(root.get(mapping.idProperty()), entityId));
        }
        if (isExactType) {
            predicates.add(cb.equal(root.type(), cb.literal(mapping.type())));
        }
        conditions.forEach((column, value) -> {
            Path<Object> path = root.get(mapping.propertyOf(column));
            predicates.add(value == null ? cb.isNull(path) : cb.equal(path, value));
        });
        query.select(cb.count(root)).where(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));

        // Disable the auto-flush to prevent "detached entity passed to persist" errors, which occur when the
        // entity has an identifier but is not yet managed
        return entityManager.createQuery(query)
            .setFlushMode(FlushModeType.COMMIT)
            .getSingleResult() > 0;
    }

    /**
     * Scans the JPA metamodel for entities with a slug that have class-level {@code @SlugSource} with dot-notation paths
     * and builds a reverse cascade dependency map in {@link SlugRegistry}.
     *
     * <p>Example: {@code @SlugSource(fields = {"category.title", "title"})} on {@code Article} registers:
     * {@code Category → CascadeDependency("category", "Article")}, with {@code title} as the property that
     * matters.</p>
     */
    private void buildCascadeMap() {
        SlugRegistry.clearCascadeDependents();
        for (EntityType<?> entityType : entityManagerFactory.getMetamodel().getEntities()) {
            Class<?> entityClass = entityType.getJavaType();
            if (entityClass == null || mappings().find(entityClass) == null) continue;

            for (String fieldPath : SlugSources.of(entityClass).paths()) {
                if (!fieldPath.contains(".")) continue;

                String[] segments = fieldPath.split("\\.", -1);
                Attribute<?, ?> attribute = entityType.getAttributes().stream()
                    .filter(it -> it.getName().equals(segments[0]))
                    .findFirst()
                    .orElse(null);
                // Only register cascade for actual JPA entities, not embedded objects
                if (attribute instanceof SingularAttribute<?, ?> singular
                    && singular.getType() instanceof EntityType<?> intermediate) {
                    SlugRegistry.registerCascadeSource(
                        intermediate.getJavaType(),
                        new SlugRegistry.CascadeSource(
                            new SlugRegistry.CascadeDependency(segments[0], entityType.getName()), segments[1])
                    );
                }
            }
        }
    }

    /**
     * Registers the listeners with Hibernate's {@link EventListenerRegistry}, so that they see every entity without
     * requiring {@code @EntityListeners} on each entity class. They are appended: the cascade has to run after
     * Hibernate's own flush listener has written the changes.
     *
     * @param cascade Whether {@link EnableSlug#cascade()} is set.
     * @throws RuntimeException if Hibernate is not the JPA provider. The library cannot work without it, and that must
     *                          not go unnoticed.
     */
    private void registerListeners(boolean cascade) {
        EventListenerRegistry registry = entityManagerFactory.unwrap(SessionFactoryImplementor.class)
            .getServiceRegistry()
            .requireService(EventListenerRegistry.class);
        if (cascade) {
            SlugCascadeListener listener = new SlugCascadeListener(entityManager);
            registry.appendListeners(EventType.POST_INSERT, listener);
            registry.appendListeners(EventType.POST_UPDATE, listener);
            registry.appendListeners(EventType.FLUSH, listener);
            registry.appendListeners(EventType.AUTO_FLUSH, listener);
        }
        SlugSessionListener sessionListener = new SlugSessionListener();
        registry.appendListeners(EventType.PERSIST, sessionListener);
        registry.appendListeners(EventType.MERGE, sessionListener);
        registry.appendListeners(EventType.AUTO_FLUSH, sessionListener);
        // After the cascade listener, which still needs the reservation to tell where a slug comes from
        SlugWriteListener writeListener = new SlugWriteListener(mappings());
        registry.appendListeners(EventType.POST_INSERT, writeListener);
        registry.appendListeners(EventType.POST_UPDATE, writeListener);
    }

    /**
     * Finds the {@link EnableSlug} annotation on any bean in the context.
     *
     * @return The annotation, or null if slug support is not enabled.
     */
    private EnableSlug findEnableSlug() {
        for (String beanName : context.getBeanNamesForAnnotation(EnableSlug.class)) {
            // Looked up through the context: the bean's own class can be a CGLIB subclass without the annotation.
            EnableSlug enableSlug = context.findAnnotationOnBean(beanName, EnableSlug.class);
            if (enableSlug != null) return enableSlug;
        }
        return null;
    }
}
