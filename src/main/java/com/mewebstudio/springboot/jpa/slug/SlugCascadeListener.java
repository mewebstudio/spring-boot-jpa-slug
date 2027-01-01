package com.mewebstudio.springboot.jpa.slug;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.Query;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.metamodel.EntityType;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.hibernate.Hibernate;
import org.hibernate.UnresolvableObjectException;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.event.spi.AutoFlushEvent;
import org.hibernate.event.spi.AutoFlushEventListener;
import org.hibernate.event.spi.FlushEvent;
import org.hibernate.event.spi.FlushEventListener;
import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaUpdate;
import org.hibernate.type.descriptor.java.JavaType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Hibernate listener that cascades slug regeneration to dependent entities. Enabled by {@link EnableSlug#cascade()}.
 *
 * <p>When a property that slugs are built from is updated (e.g. the {@code title} of a {@code Category}), this listener
 * finds all entities with a slug that reference it via a dot-notation {@code @SlugSource} path (e.g.
 * {@code @SlugSource(fields = {"category.title", "title"})}) and refreshes their slugs via a bulk {@code UPDATE}.
 * A slug is refreshed only if it is the one generated from the previous value. The row is locked and read again before
 * that is decided, so a slug that another transaction has changed is kept.</p>
 *
 * <p>{@code onPostUpdate} fires while Hibernate is executing the flush action queue; issuing DML there would mutate that
 * queue mid-iteration. It therefore only records the update. The refresh runs as soon as that flush has finished: this
 * listener is appended to the flush listeners, so Hibernate calls it after its own. That is still inside the transaction
 * of the update, on the same connection. Both commit together, or neither does.</p>
 *
 * <p>The listener avoids {@code PostUpdateEvent.getSession()}, whose return type differs between Hibernate 6 and 7.</p>
 *
 * <p>Registered programmatically by {@link SlugAutoConfiguration} — no {@code @EntityListeners} needed on the
 * entity.</p>
 */
public class SlugCascadeListener
    implements PostInsertEventListener, PostUpdateEventListener, FlushEventListener, AutoFlushEventListener {
    /**
     * Reports slugs that are kept, and updates that are not followed.
     */
    private static final Log logger = LogFactory.getLog(SlugCascadeListener.class);

    /**
     * Takes part in the current transaction, so that the refresh uses its session and connection.
     */
    private final EntityManager entityManager;

    /**
     * How the entities map their slugs. Read on first use, when the factory is complete.
     */
    private volatile SlugMappings mappings;

    /**
     * Creates the listener of one factory.
     *
     * @param entityManager A shared entity manager, which takes part in the current transaction.
     */
    public SlugCascadeListener(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * Records a written update if slugs depend on it, or if the entity has a slug itself. An update outside a
     * Spring-managed transaction is not recorded, because nothing would tell when to forget it. It is logged if slugs
     * depend on it.
     *
     * @param event The update that Hibernate has just executed.
     */
    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        Object updatedEntity = event.getEntity();
        SlugMapping slugMapping = mappings().find(updatedEntity.getClass());
        List<SlugRegistry.CascadeDependency> dependents =
            SlugRegistry.getCascadeSources(updatedEntity.getClass()).stream()
                .filter(it -> isSourceUpdated(event, it))
                .map(SlugRegistry.CascadeSource::dependency)
                .distinct()
                .toList();
        if (dependents.isEmpty() && slugMapping == null) return;

        SlugTransaction transaction = SlugTransaction.current();
        if (transaction == null || !entityManager.contains(updatedEntity)) {
            if (!dependents.isEmpty()) {
                logger.warn("Slugs that depend on " + updatedEntity.getClass().getName() + " with id " + event.getId()
                    + " are not refreshed: it was updated outside of a Spring-managed transaction");
            }
            return;
        }
        SlugTransaction.SlugOrigin slugOrigin = originOfUpdate(event, slugMapping, transaction);
        transaction.add(new SlugTransaction.PendingUpdate(
            updatedEntity, event.getPersister(), event.getId(), event.getOldState(), slugOrigin, dependents));
    }

    /**
     * Records who chose the slug of a new entity. It can refer to an entity that is updated in the same flush, and is
     * then found as a dependent. Only the reservation tells an assigned slug from a generated one, and it ends here.
     *
     * @param event The insert that Hibernate has just executed.
     */
    @Override
    public void onPostInsert(PostInsertEvent event) {
        if (!(event.getEntity() instanceof ISluggable entity)) return;
        SlugMapping slugMapping = mappings().find(entity.getClass());
        SlugTransaction transaction = slugMapping == null ? null : SlugTransaction.current();
        if (transaction == null) return;
        SlugTransaction.SlugOrigin slugOrigin =
            isGenerated(transaction, entity, slugMapping, event.getPersister(), event.getState())
                ? SlugTransaction.SlugOrigin.GENERATED
                : SlugTransaction.SlugOrigin.ASSIGNED;
        transaction.add(new SlugTransaction.PendingUpdate(
            entity, event.getPersister(), event.getId(), null, slugOrigin, List.of()));
    }

    /**
     * Refreshes the dependents once Hibernate has written everything of an explicit flush or a commit.
     *
     * @param event The flush that has finished.
     */
    @Override
    public void onFlush(FlushEvent event) {
        refreshDependents(event);
    }

    /**
     * Refreshes the dependents after a flush that a query has caused, so that the query finds the new slugs. Hibernate
     * raises this event before every query, whether it has flushed for it or not. Without a flush nothing has been
     * written, and the recorded updates have to wait for the one that comes.
     *
     * @param event The flush, or the decision against it.
     */
    @Override
    public void onAutoFlush(AutoFlushEvent event) {
        if (event.isFlushRequired()) refreshDependents(event);
    }

    /**
     * Declines calls after the commit: the refresh belongs to the transaction of the update. Hibernate 6 declares this
     * method abstract, Hibernate 7 has a default implementation.
     *
     * @param persister The persister of the written entity type.
     * @return Always false.
     */
    @Override
    public boolean requiresPostCommitHandling(EntityPersister persister) {
        return false;
    }

    /**
     * Returns the slug mappings of the factory.
     *
     * @return The mappings.
     */
    private SlugMappings mappings() {
        SlugMappings result = mappings;
        if (result == null) {
            result = SlugMappings.of(entityManager.getEntityManagerFactory());
            mappings = result;
        }
        return result;
    }

    /**
     * Tells who chose the slug that an update has written.
     *
     * @param event       The update.
     * @param mapping     The slug mapping of the updated type, or null if it has no slug.
     * @param transaction The state of the transaction.
     * @return The origin of the slug.
     */
    private static SlugTransaction.SlugOrigin originOfUpdate(
        PostUpdateEvent event, SlugMapping mapping, SlugTransaction transaction
    ) {
        if (mapping == null || !(event.getEntity() instanceof ISluggable entity)) {
            return SlugTransaction.SlugOrigin.UNCHANGED;
        }
        EntityPersister persister = event.getPersister();
        if (isGenerated(transaction, entity, mapping, persister, event.getState())) {
            return SlugTransaction.SlugOrigin.GENERATED;
        }
        String previous = event.getOldState() == null ? null : mapping.slugIn(persister, event.getOldState());
        return Objects.equals(previous, mapping.slugIn(persister, event.getState()))
            ? SlugTransaction.SlugOrigin.UNCHANGED
            : SlugTransaction.SlugOrigin.ASSIGNED;
    }

    /**
     * Tells whether the library generated the slug that has just been written.
     *
     * @param transaction  The state of the transaction.
     * @param entity       The entity that was written.
     * @param mapping      The slug mapping of its type.
     * @param persister    The persister of its type.
     * @param writtenState The written values. The entity itself can have others by now.
     * @return False if the application chose the slug, or if there is none.
     */
    private static boolean isGenerated(
        SlugTransaction transaction, ISluggable entity, SlugMapping mapping, EntityPersister persister,
        Object[] writtenState
    ) {
        return transaction.isGenerated(entity, mapping.column(), mapping.slugIn(persister, writtenState));
    }

    /**
     * Tells whether an update touched the property that the dependent slugs are built from. This saves the queries for
     * updates that cannot matter.
     *
     * @param event  The update.
     * @param source The dependency on the updated entity.
     * @return True if the property has changed, or if that is unknown: it is a computed property, or Hibernate did not
     * record the changes.
     */
    private static boolean isSourceUpdated(PostUpdateEvent event, SlugRegistry.CascadeSource source) {
        int[] dirtyProperties = event.getDirtyProperties();
        if (dirtyProperties == null) return true;
        int index = Arrays.asList(event.getPersister().getPropertyNames()).indexOf(source.sourceProperty());
        return index < 0 || Arrays.stream(dirtyProperties).anyMatch(it -> it == index);
    }

    /**
     * Refreshes the slugs that depend on the updates recorded so far, and forgets these.
     *
     * @param event The flush that has written the updates. Flushes of other sessions are ignored: the dependents have to
     *              be loaded into the session that the transaction commits.
     */
    private void refreshDependents(FlushEvent event) {
        SlugTransaction transaction = SlugTransaction.current();
        if (transaction == null) return;
        SessionImplementor session = entityManager.unwrap(SessionImplementor.class);
        if (event.getSession() != session) return;

        List<SlugTransaction.PendingUpdate> updates = transaction.takePendingUpdates();
        if (updates.stream().anyMatch(it -> !it.dependents().isEmpty())) new SlugRefresh(updates, session).run();
    }

    /**
     * What was known about a dependent before its row was locked. Another transaction can have changed the row in the
     * meantime.
     *
     * @param dependent The managed entity. It is read again under the lock.
     * @param slug      Its slug at that time.
     * @param source    What the slug was built from, or null if that is unknown.
     */
    private record Observation(ISluggable dependent, String slug, String source) {
    }

    /**
     * The value of a column that belongs to an identifier.
     *
     * @param <T>   The class of the value.
     * @param type  Hibernate's description of the class.
     * @param value The value.
     */
    private record ColumnValue<T>(JavaType<T> type, T value) {
        /**
         * Describes a value.
         *
         * @param <T>   The class of the value.
         * @param type  Hibernate's description of the class.
         * @param value The value, of that class.
         * @return The column value.
         */
        private static <T> ColumnValue<T> of(JavaType<T> type, Object value) {
            return new ColumnValue<>(type, type.getJavaTypeClass().cast(value));
        }

        /**
         * Compares the values.
         *
         * @param other The value of another row in the same column.
         * @return A negative number, zero for the same value, or a positive number. Values without an order, such as
         * addresses, are compared by the text that Hibernate has for them.
         */
        private int compareWith(ColumnValue<?> other) {
            T otherValue = type.getJavaTypeClass().cast(other.value);
            Comparator<T> comparator = type.getComparator();
            return comparator != null
                ? comparator.compare(value, otherValue)
                : type.toString(value).compareTo(type.toString(otherValue));
        }
    }

    /**
     * Where a row comes in the order in which rows are locked: by type, then by the columns of the identifier. It is
     * the same in every transaction, and two rows are never equal.
     *
     * @param dependent The managed entity of the row.
     * @param type      The name of the type at the root of the hierarchy, because all its subclasses share the
     *                  identifiers.
     * @param columns   What the row has in the columns of its identifier.
     */
    private record RowKey(ISluggable dependent, String type, List<ColumnValue<?>> columns) {
        /**
         * Compares the types first, then column by column.
         *
         * @param first  A row.
         * @param second Another row.
         * @return A negative number, zero for the same row, or a positive number.
         */
        static int order(RowKey first, RowKey second) {
            int result = first.type.compareTo(second.type);
            for (int i = 0; result == 0 && i < first.columns.size(); i++) {
                result = first.columns.get(i).compareWith(second.columns.get(i));
            }
            return result;
        }
    }

    /**
     * Refreshes the slugs that depend on the updates of one flush.
     */
    private final class SlugRefresh {
        /**
         * All recorded updates and inserts of the flush.
         */
        private final List<SlugTransaction.PendingUpdate> updates;

        /**
         * The session that has flushed.
         */
        private final SessionImplementor session;

        /**
         * Who chose the slugs that this flush has written, by entity instance.
         */
        private final Map<Object, SlugTransaction.SlugOrigin> slugOrigins = new IdentityHashMap<>();

        /**
         * The state before the update, by entity instance. It covers the whole flush: a slug can depend on several of
         * its updates.
         */
        private final Map<Object, Object> previousStates = new IdentityHashMap<>();

        /**
         * The other entities that slugs are built from, as far as they have been read again.
         */
        private final Set<Object> reloaded = Collections.newSetFromMap(new IdentityHashMap<>());

        /**
         * Prepares the refresh.
         *
         * @param updates All recorded updates and inserts of the flush.
         * @param session The session that has flushed.
         */
        private SlugRefresh(List<SlugTransaction.PendingUpdate> updates, SessionImplementor session) {
            this.updates = updates;
            this.session = session;
            for (SlugTransaction.PendingUpdate update : updates) {
                slugOrigins.put(update.entity(), update.slugOrigin());
                Object previous =
                    EntityStates.instanceOf(session, update.persister(), update.id(), update.previousState());
                if (previous != null) previousStates.put(update.entity(), previous);
            }
        }

        /**
         * Refreshes all dependents and logs the ones whose slug is kept.
         *
         * <p>It locks all rows before it decides about any of them, and in an order that is the same in every
         * transaction. Transactions that need the same rows wait for each other instead of running into a deadlock.</p>
         *
         * @throws OptimisticLockException if another transaction deleted a dependent. The transaction can be repeated.
         */
        private void run() {
            List<ISluggable> assigned = new ArrayList<>();
            List<ISluggable> candidates = new ArrayList<>();
            findDependents().stream()
                .filter(it -> !isUpToDate(it))
                .map(this::rowKeyOf)
                .sorted(RowKey::order)
                .map(RowKey::dependent)
                .forEach(it -> (slugOrigins.get(it) == SlugTransaction.SlugOrigin.ASSIGNED ? assigned : candidates)
                    .add(it));
            List<Observation> observations = candidates.stream()
                .map(it -> new Observation(it, mappings().slugOf(it), previousSourceOf(it)))
                .toList();
            candidates.forEach(this::lock);

            List<ISluggable> changed = new ArrayList<>();
            List<ISluggable> manual = new ArrayList<>(assigned);
            for (Observation observation : observations) {
                if (refreshSlug(observation)) continue;
                ISluggable dependent = observation.dependent();
                boolean isSameSlug = Objects.equals(mappings().slugOf(dependent), observation.slug());
                (isSameSlug ? manual : changed).add(dependent);
            }
            report(changed, it -> logger.warn("Kept slugs that another transaction has changed: " + it));
            report(manual, it -> logger.info("Kept slugs that were not generated from the previous values: " + it));
        }

        /**
         * Finds the entities that refer to an updated one. Several associations can lead to the same entity; it is
         * returned once. The queries do not flush: the flush that has just finished has written everything, and another
         * one would start over.
         *
         * @return The managed entities, without lazy proxies around them.
         */
        private Set<ISluggable> findDependents() {
            Set<ISluggable> dependents = Collections.newSetFromMap(new IdentityHashMap<>());
            for (SlugTransaction.PendingUpdate update : updates) {
                for (SlugRegistry.CascadeDependency dependency : update.dependents()) {
                    findReferrers(dependency, update.entity())
                        // The persistence context can hold a lazy proxy for the entity
                        .forEach(it -> {
                            // An entity that gets no slug when it is saved must not get one here
                            if (Hibernate.unproxy(it) instanceof ISluggable dependent && hasListener(dependent)) {
                                dependents.add(dependent);
                            }
                        });
                }
            }
            return dependents;
        }

        /**
         * Queries for the entities of one dependency that refer to an updated entity. The query does not flush.
         *
         * @param dependency The type of the entities and their association to the updated one.
         * @param updated    The updated entity.
         * @return The entities, possibly as lazy proxies.
         * @throws IllegalArgumentException if the dependency names no entity or no property of it.
         */
        private List<Object> findReferrers(SlugRegistry.CascadeDependency dependency, Object updated) {
            EntityType<?> type = entityManager.getMetamodel().getEntities().stream()
                .filter(it -> it.getName().equals(dependency.entityName()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No entity is named " + dependency.entityName()));
            CriteriaBuilder builder = entityManager.getCriteriaBuilder();
            CriteriaQuery<Object> query = builder.createQuery();
            Root<?> root = query.from(type);
            Path<Object> association = root.get(dependency.fieldName());
            // The class of the value: the path says Object for a property of a generic type
            query.select(root).where(builder.equal(association, builder.parameter(updated.getClass(), "updated")));
            return entityManager.createQuery(query)
                .setParameter("updated", updated)
                .setFlushMode(FlushModeType.COMMIT)
                .getResultList();
        }

        /**
         * Tells whether anything generates slugs when an entity is saved.
         *
         * @param dependent The entity.
         * @return True if it has a slug that the library manages and a listener for it.
         */
        private boolean hasListener(ISluggable dependent) {
            SlugMapping mapping = mappings().find(dependent.getClass());
            return mapping != null && mapping.hasListener();
        }

        /**
         * Tells whether there is nothing to do for a dependent.
         *
         * @param dependent The entity to check.
         * @return True if the slug matches the current values, or if there are none to build it from.
         */
        private boolean isUpToDate(ISluggable dependent) {
            String sourceValue = SlugListener.findSlugFieldValue(dependent);
            if (sourceValue == null || sourceValue.isBlank()) return true;
            String slug = mappings().slugOf(dependent);
            return slug != null && !slug.isBlank() && SlugListener.isGeneratedFrom(slug, sourceValue);
        }

        /**
         * Tells whether the application chose the slug of a dependent, so that it has to be kept. A slug is not chosen
         * by the application if the library has generated it in this flush, or generated it from values that this flush
         * has replaced.
         *
         * @param observation What was known about the entity before it was locked. It has been read again since then.
         * @return True if the application chose the slug. A missing slug counts as generated.
         */
        private boolean isAssigned(Observation observation) {
            ISluggable dependent = observation.dependent();
            String slug = mappings().slugOf(dependent);
            if (slug == null || slug.isBlank()
                || slugOrigins.get(dependent) == SlugTransaction.SlugOrigin.GENERATED) {
                return false;
            }
            String source = previousSourceOf(dependent);
            if (!SlugListener.isGeneratedFrom(slug, source)) return true;
            // The library replaces a slug only if its source has changed. Otherwise, another transaction assigned it.
            return observation.slug() != null && !observation.slug().isBlank() && !slug.equals(observation.slug())
                && observation.source() != null
                && Objects.equals(SlugUtil.generate(source), SlugUtil.generate(observation.source()));
        }

        /**
         * Reads what the slug of a dependent was built from before this flush.
         *
         * @param dependent The entity.
         * @return The source, or null if it is empty or cannot be read.
         */
        private String previousSourceOf(ISluggable dependent) {
            return SlugListener.findPreviousSource(previousStates.getOrDefault(dependent, dependent),
                value -> previousStates.getOrDefault(Hibernate.unproxy(value), value));
        }

        /**
         * Gives a locked dependent a new slug, unless its slug was chosen by the application.
         *
         * @param observation What was known about the entity before it was locked. It has been read again since then.
         * @return False if the slug was kept, although it does not match the current values.
         */
        private boolean refreshSlug(Observation observation) {
            ISluggable dependent = observation.dependent();
            if (isUpToDate(dependent)) return true;
            if (isAssigned(observation)) {
                // Another transaction can have refreshed the slug after a change that this session has not seen yet.
                reloadSources(dependent);
                if (isUpToDate(dependent)) return true;
                if (isAssigned(observation)) return false;
            }
            replaceSlug(dependent);
            return true;
        }

        /**
         * Reads the entities again that a slug is built from, except for the ones that this flush has updated. Their
         * current values explain a slug that another transaction has generated in the meantime.
         *
         * @param dependent The entity with the slug.
         */
        private void reloadSources(ISluggable dependent) {
            List<Object> sources = new ArrayList<>();
            SlugListener.findSlugFieldValue(dependent, value -> {
                sources.add(Hibernate.unproxy(value));
                return value;
            });
            sources.stream()
                .filter(it -> !slugOrigins.containsKey(it) && session.getPersistenceContext().isEntryFor(it))
                .filter(reloaded::add)
                .forEach(this::reload);
        }

        /**
         * Locks the row of a dependent until the end of the transaction, and reads the entity again.
         *
         * <p>These are two queries, because a refresh with a lock mode is not always possible: Hibernate 7 cannot lock
         * an entity that has a composite identifier and an eager association.</p>
         *
         * @param dependent The managed entity.
         * @throws OptimisticLockException if the row no longer exists.
         */
        private void lock(ISluggable dependent) {
            lockQuery(dependent.getClass(), session.getPersistenceContext().getEntry(dependent)).getResultList();
            reload(dependent);
        }

        /**
         * Builds the query that locks the row with the slug of one entity. It does not flush.
         *
         * @param <T>   The entity type.
         * @param type  The class of the entity.
         * @param entry How the entity was read.
         * @return The query, ready to be executed.
         */
        private <T> Query lockQuery(Class<T> type, EntityEntry entry) {
            SlugMapping mapping = mappings().of(type);
            CriteriaBuilder builder = entityManager.getCriteriaBuilder();
            CriteriaQuery<String> query = builder.createQuery(String.class);
            Root<T> root = query.from(type);
            query.select(root.get(mapping.property())).where(builder.equal(
                root.get(mapping.idProperty()),
                builder.parameter(entry.getPersister().getIdentifierType().getReturnedClass(), "id")));
            return entityManager.createQuery(query)
                .setParameter("id", entry.getId())
                .setFlushMode(FlushModeType.COMMIT)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE);
        }

        /**
         * Replaces the state of a managed entity by the stored one. Nothing is lost: the flush has written all changes.
         *
         * @param entity The entity to read again.
         * @throws OptimisticLockException if the row no longer exists. Spring turns it into an exception that says
         *                                 "try again".
         */
        private void reload(Object entity) {
            try {
                entityManager.refresh(entity, LockModeType.NONE);
            } catch (RuntimeException e) {
                // Hibernate 6 throws its own exception here, Hibernate 7 the one of JPA
                if (!(e instanceof UnresolvableObjectException) && !(e instanceof EntityNotFoundException)) throw e;
                // Not as the cause: Spring would translate that one instead, and it does not say "try again".
                OptimisticLockException deleted = new OptimisticLockException(
                    entity.getClass().getName() + " was deleted by another transaction", null, entity);
                deleted.addSuppressed(e);
                throw deleted;
            }
        }

        /**
         * Generates a new slug and writes it with an update that applies only to the row as it was read. Versioned
         * entities get a new version. The query does not flush. The entity is then read again. It is managed, so without
         * that a later update of it would write the old slug back.
         *
         * @param dependent The locked entity.
         * @throws OptimisticLockException if the row has changed in spite of the lock, for example through SQL of the
         *                                 same transaction.
         */
        private void replaceSlug(ISluggable dependent) {
            String sourceValue = Objects.requireNonNullElse(SlugListener.findSlugFieldValue(dependent), "");
            String newSlug = SlugListener.generateSlug(dependent, sourceValue, mappings());

            String previousSlug = mappings().slugOf(dependent);
            EntityEntry entry = session.getPersistenceContext().getEntry(dependent);
            Query query = slugUpdate(dependent.getClass(), entry, newSlug, previousSlug);
            if (query.executeUpdate() == 0) {
                throw new OptimisticLockException(
                    "The slug '" + previousSlug + "' was changed during its refresh", null, dependent);
            }

            // The dependent is managed. Without this, a later update of it would write the old slug back.
            reload(dependent);
        }

        /**
         * Builds the update that replaces the slug of one row, provided that the row still is as it was read. A
         * versioned entity gets a new version.
         *
         * @param <T>          The entity type.
         * @param type         The class of the entity.
         * @param entry        How the entity was read.
         * @param newSlug      The slug to write.
         * @param previousSlug The slug that was read, or null if there was none.
         * @return The update, ready to be executed. It does not flush.
         */
        private <T> Query slugUpdate(Class<T> type, EntityEntry entry, String newSlug, String previousSlug) {
            SlugMapping mapping = mappings().of(type);
            EntityPersister persister = entry.getPersister();
            // Hibernate's form of the Criteria API: the one of JPA cannot increment the version
            HibernateCriteriaBuilder builder = session.getCriteriaBuilder();
            JpaCriteriaUpdate<T> update = builder.createCriteriaUpdate(type);
            Root<T> root = update.from(type);
            Path<String> slug = root.get(mapping.property());
            Path<Object> id = root.get(mapping.idProperty());
            update.set(slug, builder.parameter(String.class, "newSlug"));

            List<Predicate> conditions = new ArrayList<>();
            // The path does not know the type of a generic property: it says Object, which Hibernate 7 rejects
            conditions.add(builder.equal(
                id, builder.parameter(persister.getIdentifierType().getReturnedClass(), "id")));
            conditions.add(previousSlug == null
                ? builder.isNull(slug)
                : builder.equal(slug, builder.parameter(String.class, "previousSlug")));
            if (persister.isVersioned()) {
                Path<Object> version = root.get(
                    persister.getVersionMapping().getVersionAttribute().getAttributeName());
                conditions.add(builder.equal(
                    version, builder.parameter(persister.getVersionType().getReturnedClass(), "version")));
                update.versioned();
            }
            update.where(conditions.toArray(Predicate[]::new));

            Query query = entityManager.createQuery(update)
                .setFlushMode(FlushModeType.COMMIT)
                .setParameter("newSlug", newSlug)
                .setParameter("id", entry.getId());
            if (previousSlug != null) query.setParameter("previousSlug", previousSlug);
            if (persister.isVersioned()) query.setParameter("version", entry.getVersion());
            return query;
        }

        /**
         * Logs the entities whose slug was kept, if there are any.
         *
         * @param dependents The entities.
         * @param log        Receives their types and identifiers as text.
         */
        private void report(List<ISluggable> dependents, Consumer<String> log) {
            if (dependents.isEmpty()) return;
            Map<String, List<Object>> ids = new LinkedHashMap<>();
            for (ISluggable dependent : dependents) {
                ids.computeIfAbsent(dependent.getClass().getName(), type -> new ArrayList<>())
                    .add(mappings().idOf(dependent));
            }
            log.accept(ids.entrySet().stream()
                .map(it -> it.getKey() + " with id " + it.getValue())
                .collect(Collectors.joining(", ")));
        }

        /**
         * Reads where the row of a dependent comes in the order of the locks.
         *
         * @param dependent The managed entity.
         * @return The key of the row.
         */
        private RowKey rowKeyOf(ISluggable dependent) {
            EntityEntry entry = session.getPersistenceContext().getEntry(dependent);
            List<ColumnValue<?>> columns = new ArrayList<>();
            entry.getPersister().getIdentifierMapping().forEachJdbcValue(
                entry.getId(),
                (index, value, mapping) -> columns.add(ColumnValue.of(mapping.getJdbcJavaType(), value)),
                session);
            return new RowKey(dependent, entry.getPersister().getRootEntityName(), columns);
        }
    }
}
