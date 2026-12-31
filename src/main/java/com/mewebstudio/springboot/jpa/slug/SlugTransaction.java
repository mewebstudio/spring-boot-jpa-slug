package com.mewebstudio.springboot.jpa.slug;

import org.hibernate.persister.entity.EntityPersister;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the library remembers during one Spring-managed transaction: the slugs that are about to be written, and the
 * changes that the cascade still has to follow. {@link SlugWriteListener} tells it what has been written. It is
 * registered as a synchronization only for its lifetime: Spring sets it aside when the transaction is suspended and
 * drops it on completion.
 */
final class SlugTransaction implements TransactionSynchronization {
    /**
     * Where the slug that an insert or update has written comes from.
     */
    enum SlugOrigin {
        /**
         * It is the slug from before the update.
         */
        UNCHANGED,

        /**
         * The library generated it for this insert or update.
         */
        GENERATED,

        /**
         * The application chose it for this insert or update, or the slug from before is unknown.
         */
        ASSIGNED
    }

    /**
     * A written change of an entity that other slugs are built from, or that has a slug itself.
     *
     * @param entity        The entity.
     * @param persister     The persister of its type.
     * @param id            Its identifier.
     * @param previousState The property values before the update, or null for a new entity or if Hibernate does not know
     *                      them.
     * @param slugOrigin    Who chose the slug that was written.
     * @param dependents    The dependencies on the entity that the update affects.
     */
    record PendingUpdate(
        Object entity,
        EntityPersister persister,
        Object id,
        Object[] previousState,
        SlugOrigin slugOrigin,
        List<SlugRegistry.CascadeDependency> dependents
    ) {
    }

    /**
     * The column and the slug that a reservation is for.
     *
     * @param column The column of the slug.
     * @param slug   The slug in lower case, like in the check in the database.
     */
    private record Key(SlugColumn column, String slug) {
        /**
         * Builds the key of a slug.
         *
         * @param column The column of the slug.
         * @param slug   The slug in any case of letters.
         * @return The key.
         */
        static Key of(SlugColumn column, String slug) {
            return new Key(column, slug.toLowerCase(Locale.ROOT));
        }
    }

    /**
     * The values of an entity at the time its slug was reserved. The entity can change until they are written.
     *
     * @param holder      The entity. Hibernate keeps it as long as it is still to be written.
     * @param groups      Its constraint groups, see {@link SlugMappings#groupsOf}.
     * @param isGenerated Whether the library generated the slug for this insert or update.
     */
    private record Reservation(WeakReference<ISluggable> holder, List<Map<String, Object>> groups,
                               boolean isGenerated) {
        /**
         * Records a reservation.
         *
         * @param entity      The entity that is going to have the slug.
         * @param groups      Its constraint groups.
         * @param isGenerated Whether the library generated the slug for this insert or update.
         */
        private Reservation(ISluggable entity, List<Map<String, Object>> groups, boolean isGenerated) {
            this(new WeakReference<>(entity), groups, isGenerated);
        }

        /**
         * Tells whether an entity has made this reservation.
         *
         * @param entity The entity.
         * @return True if it is the same instance.
         */
        private boolean isHeldBy(ISluggable entity) {
            return holder.get() == entity;
        }

        /**
         * Tells whether an entity has to do without the reserved slug.
         *
         * @param entity   The entity that wants the slug.
         * @param wanted   Its constraint groups.
         * @param mappings The slug mappings of its factory.
         * @return True if another entity holds the slug and shares a constraint group. The same row can be there as two
         * instances after the persistence context was cleared; it does not compete with itself.
         */
        private boolean blocks(ISluggable entity, List<Map<String, Object>> wanted, SlugMappings mappings) {
            ISluggable current = holder.get();
            if (current == null || current == entity || groups.stream().noneMatch(wanted::contains)) return false;
            Object holderId = mappings.idOf(current);
            return holderId == null || !holderId.equals(mappings.idOf(entity));
        }
    }

    /**
     * The reserved slugs.
     */
    private final Map<Key, List<Reservation>> reservations = new HashMap<>();

    /**
     * The writes since the cascade last ran.
     */
    private final List<PendingUpdate> pendingUpdates = new ArrayList<>();

    /**
     * Only {@link #current} creates the state, so that it is always registered.
     */
    private SlugTransaction() {
    }

    /**
     * Returns the state of the current transaction and starts it if necessary.
     *
     * @return The state, or null outside a Spring-managed transaction: nothing would tell when to forget it.
     */
    static SlugTransaction current() {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return null;
        for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            if (synchronization instanceof SlugTransaction transaction) return transaction;
        }
        SlugTransaction transaction = new SlugTransaction();
        TransactionSynchronizationManager.registerSynchronization(transaction);
        return transaction;
    }

    /**
     * Remembers the slug that an entity is about to be written with. Queries do not find it until then.
     *
     * <p>The reservation holds until {@link #release}, whatever happens to the entity in the meantime. It refers to the
     * entity weakly: Hibernate keeps an entity that is still to be written, any other one never will be.</p>
     *
     * @param entity      The entity. Nothing happens if it has no slug.
     * @param mappings    The slug mappings of its factory.
     * @param isGenerated Whether the library generated the slug for this insert or update.
     */
    void reserve(ISluggable entity, SlugMappings mappings, boolean isGenerated) {
        String slug = mappings.slugOf(entity);
        if (slug == null) return;
        SlugColumn column = mappings.of(entity.getClass()).column();
        release(entity, column, slug);
        reservations.computeIfAbsent(Key.of(column, slug), key -> new ArrayList<>())
            .add(new Reservation(entity, mappings.groupsOf(entity), isGenerated));
    }

    /**
     * Ends the reservation of a slug that has been written: from now on queries find it.
     *
     * @param entity The entity that has made the reservation.
     * @param column The column of the slug.
     * @param slug   The slug as it was written.
     */
    void release(ISluggable entity, SlugColumn column, String slug) {
        Key key = Key.of(column, slug);
        List<Reservation> sameSlug = reservations.get(key);
        if (sameSlug == null) return;
        sameSlug.removeIf(it -> it.isHeldBy(entity));
        if (sameSlug.isEmpty()) reservations.remove(key);
    }

    /**
     * Tells whether the library generated a slug that has not been written yet.
     *
     * @param entity The entity with the slug.
     * @param column The column of the slug.
     * @param slug   The slug.
     * @return True if it did. False for a slug of the application, for no slug, and for one that has been written.
     */
    boolean isGenerated(ISluggable entity, SlugColumn column, String slug) {
        return slug != null && reservations.getOrDefault(Key.of(column, slug), List.of()).stream()
            .anyMatch(it -> it.isHeldBy(entity) && it.isGenerated);
    }

    /**
     * Tells whether another entity of this transaction is about to be written with a slug.
     *
     * @param entity   The entity that wants the slug.
     * @param slug     The slug.
     * @param groups   The constraint groups of the entity. The slug has to be free within each of them.
     * @param mappings The slug mappings of its factory.
     * @return True if the slug is taken.
     */
    boolean isReserved(ISluggable entity, String slug, List<Map<String, Object>> groups, SlugMappings mappings) {
        Key key = Key.of(mappings.of(entity.getClass()).column(), slug);
        return reservations.getOrDefault(key, List.of()).stream()
            .anyMatch(it -> it.blocks(entity, groups, mappings));
    }

    /**
     * Records a change until the flush that has written it is complete.
     *
     * @param update The change.
     */
    void add(PendingUpdate update) {
        pendingUpdates.add(update);
    }

    /**
     * Hands over the recorded changes and forgets them.
     *
     * @return The changes in the order in which they were written.
     */
    List<PendingUpdate> takePendingUpdates() {
        List<PendingUpdate> updates = List.copyOf(pendingUpdates);
        pendingUpdates.clear();
        return updates;
    }
}
