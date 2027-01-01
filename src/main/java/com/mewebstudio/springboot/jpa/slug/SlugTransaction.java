package com.mewebstudio.springboot.jpa.slug;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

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
     */
    private static final class Reservation {
        /**
         * The entity. Hibernate keeps it as long as it is still to be written.
         */
        private final WeakReference<ISluggable> holder;

        /**
         * The slug as the entity has it. For the check of uniqueness, the case of letters makes no difference; it does
         * for the question of who chose the slug.
         */
        private final String slug;

        /**
         * The constraint groups of the entity, see {@link SlugMappings#groupsOf}.
         */
        private final List<ConstraintGroup> groups;

        /**
         * Whether the library generated the slug for this insert or update.
         */
        private final boolean isGenerated;

        /**
         * The session that is going to write the entity, or null as long as that is unknown.
         */
        private SharedSessionContractImplementor session;

        /**
         * Records a reservation.
         *
         * @param entity      The entity that is going to have the slug.
         * @param slug        The slug.
         * @param groups      Its constraint groups.
         * @param isGenerated Whether the library generated the slug for this insert or update.
         */
        private Reservation(ISluggable entity, String slug, List<ConstraintGroup> groups, boolean isGenerated) {
            this.holder = new WeakReference<>(entity);
            this.slug = slug;
            this.groups = groups;
            this.isGenerated = isGenerated;
        }

        /**
         * Tells whether the slug can no longer be written, because the application has cleared the persistence context,
         * or detached the entity from it.
         *
         * @return True if it cannot. False if it can, or if the session is unknown.
         */
        private boolean isAbandoned() {
            ISluggable entity = holder.get();
            if (entity == null) return true;
            return session != null
                && !(session.isOpenOrWaitingForAutoClose() && session.getPersistenceContext().isEntryFor(entity));
        }

        /**
         * Notes the session that is going to write the entity.
         *
         * @param candidate A session.
         * @return False if it does not manage the entity.
         */
        private boolean assignTo(SharedSessionContractImplementor candidate) {
            ISluggable entity = holder.get();
            if (entity == null) return true;
            if (!candidate.getPersistenceContext().isEntryFor(entity)) return false;
            session = candidate;
            return true;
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
         * Returns the entity that holds the slug, if it is a rival of another one.
         *
         * @param entity   The entity that wants the slug.
         * @param mappings The slug mappings of its factory.
         * @return The holder, or null if nothing is going to be written, or if it is the same entity. The same row can
         * be there as two instances after the persistence context was cleared; it does not compete with itself.
         */
        private ISluggable rivalOf(ISluggable entity, SlugMappings mappings) {
            ISluggable current = holder.get();
            if (current == null || current == entity || isAbandoned()) return null;
            Object holderId = mappings.idOf(current);
            return holderId == null || !holderId.equals(mappings.idOf(entity)) ? current : null;
        }
    }

    /**
     * The reserved slugs.
     */
    private final Map<Key, List<Reservation>> reservations = new HashMap<>();

    /**
     * The reservations whose session is not known yet, see {@link #assignTo}.
     */
    private final List<Reservation> unassigned = new ArrayList<>();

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
     * <p>The reservation holds until {@link #release}, even if the entity gets another slug in the meantime, or until
     * its session no longer manages the entity. It refers to the entity weakly: Hibernate keeps an entity that is still
     * to be written, any other one never will be.</p>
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
        Reservation reservation = new Reservation(entity, slug, mappings.groupsOf(entity), isGenerated);
        reservations.computeIfAbsent(Key.of(column, slug), key -> new ArrayList<>()).add(reservation);
        unassigned.add(reservation);
    }

    /**
     * Notes which session is going to write the slugs that have been reserved lately. An entity listener does not learn
     * that: it is called before a new entity belongs to a session.
     *
     * @param session The session that has just accepted new entities, or checked the managed ones for changes.
     */
    void assignTo(SharedSessionContractImplementor session) {
        unassigned.removeIf(it -> it.assignTo(session));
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
     * @return True if it did. False for a slug of the application, even if only the case of its letters differs, for no
     * slug, and for one that has been written.
     */
    boolean isGenerated(ISluggable entity, SlugColumn column, String slug) {
        return generatedReservationOf(entity, column, slug) != null;
    }

    /**
     * Tells whether the library generated a slug for an insert or update that the application has discarded since then.
     * Another entity can have the slug by now.
     *
     * @param entity The entity with the slug.
     * @param column The column of the slug.
     * @param slug   The slug.
     * @return True if the slug is no longer of use. False whenever {@link #isGenerated} is.
     */
    boolean isDiscarded(ISluggable entity, SlugColumn column, String slug) {
        Reservation reservation = generatedReservationOf(entity, column, slug);
        return reservation != null && reservation.isAbandoned();
    }

    /**
     * Finds the reservation of a slug that the library generated.
     *
     * @param entity The entity with the slug.
     * @param column The column of the slug.
     * @param slug   The slug.
     * @return The reservation, or null if there is none.
     */
    private Reservation generatedReservationOf(ISluggable entity, SlugColumn column, String slug) {
        if (slug == null) return null;
        return reservations.getOrDefault(Key.of(column, slug), List.of()).stream()
            .filter(it -> it.isHeldBy(entity) && it.isGenerated && it.slug.equals(slug))
            .findFirst()
            .orElse(null);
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
    boolean isReserved(ISluggable entity, String slug, List<ConstraintGroup> groups, SlugMappings mappings) {
        return reservationsOf(entity, slug, mappings).stream()
            .anyMatch(reservation -> reservation.groups.stream()
                .anyMatch(held -> groups.stream().anyMatch(held::matches))
                && reservation.rivalOf(entity, mappings) != null);
    }

    /**
     * Tells whether another entity of this transaction is about to be written with a slug and with certain values.
     *
     * @param entity     The entity that wants the slug.
     * @param slug       The slug.
     * @param conditions The values by column name. Without any, every other entity with the slug counts.
     * @param mappings   The slug mappings of its factory.
     * @return True if the slug is taken.
     */
    boolean isReservedWithin(ISluggable entity, String slug, Map<String, Object> conditions, SlugMappings mappings) {
        return reservationsOf(entity, slug, mappings).stream()
            .map(it -> it.rivalOf(entity, mappings))
            .filter(Objects::nonNull)
            .anyMatch(rival -> mappings.groupOf(rival, conditions.keySet()).contains(conditions));
    }

    /**
     * Finds the reservations of a slug in the column of an entity.
     *
     * @param entity   The entity.
     * @param slug     The slug.
     * @param mappings The slug mappings of its factory.
     * @return All reservations, including the one of the entity itself.
     */
    private List<Reservation> reservationsOf(ISluggable entity, String slug, SlugMappings mappings) {
        return reservations.getOrDefault(Key.of(mappings.of(entity.getClass()).column(), slug), List.of());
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
