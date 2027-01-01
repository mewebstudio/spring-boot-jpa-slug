package com.mewebstudio.springboot.jpa.slug;

import org.hibernate.Hibernate;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.EntityPersister;

/**
 * Builds detached instances from the state Hibernate has loaded.
 */
final class EntityStates {
    /**
     * Only holds static members.
     */
    private EntityStates() {
    }

    /**
     * Returns a separate instance that carries the last written state of an entity. {@code EntityManager.find} is no
     * help here: it returns the managed instance itself.
     *
     * @param session The session.
     * @param entity  The entity or a lazy proxy for it.
     * @return The instance, or null if the session does not manage the entity or does not know its last written state.
     */
    static Object lastWrittenState(SharedSessionContractImplementor session, Object entity) {
        Object target = Hibernate.unproxy(entity);
        PersistenceContext context = session.getPersistenceContext();
        if (!context.isEntryFor(target)) return null;
        EntityEntry entry = context.getEntry(target);
        return instanceOf(session, entry.getPersister(), entry.getId(), entry.getLoadedState());
    }

    /**
     * Creates an instance that the session does not manage.
     *
     * @param session   The session.
     * @param persister The persister of the entity type.
     * @param id        The identifier.
     * @param state     The property values, or null if they are unknown.
     * @return The instance with these values, or null without them.
     */
    static Object instanceOf(
        SharedSessionContractImplementor session, EntityPersister persister, Object id, Object[] state
    ) {
        if (state == null) return null;
        Object instance = persister.instantiate(id, session);
        persister.setValues(instance, state);
        return instance;
    }
}
