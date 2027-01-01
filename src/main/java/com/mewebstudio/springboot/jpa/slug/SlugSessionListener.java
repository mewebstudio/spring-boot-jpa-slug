package com.mewebstudio.springboot.jpa.slug;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.event.spi.AutoFlushEvent;
import org.hibernate.event.spi.AutoFlushEventListener;
import org.hibernate.event.spi.MergeContext;
import org.hibernate.event.spi.MergeEvent;
import org.hibernate.event.spi.MergeEventListener;
import org.hibernate.event.spi.PersistContext;
import org.hibernate.event.spi.PersistEvent;
import org.hibernate.event.spi.PersistEventListener;

/**
 * Tells the current transaction which session is going to write the slugs that have been reserved. The transaction can
 * then notice if the application clears that session instead.
 */
final class SlugSessionListener implements PersistEventListener, MergeEventListener, AutoFlushEventListener {
    /**
     * Creates the listener of one factory.
     */
    SlugSessionListener() {
    }

    /**
     * Notes the session of a new entity.
     *
     * @param event The event that Hibernate has handled.
     */
    @Override
    public void onPersist(PersistEvent event) {
        assignTo(event.getSession());
    }

    /**
     * Notes the session of a new entity that another one refers to.
     *
     * @param event          The event that Hibernate has handled.
     * @param createdAlready Not used.
     */
    @Override
    public void onPersist(PersistEvent event, PersistContext createdAlready) {
        assignTo(event.getSession());
    }

    /**
     * Notes the session of a new entity that was merged.
     *
     * @param event The event that Hibernate has handled.
     */
    @Override
    public void onMerge(MergeEvent event) {
        assignTo(event.getSession());
    }

    /**
     * Notes the session of a new entity that was merged together with another one.
     *
     * @param event         The event that Hibernate has handled.
     * @param copiedAlready Not used.
     */
    @Override
    public void onMerge(MergeEvent event, MergeContext copiedAlready) {
        assignTo(event.getSession());
    }

    /**
     * Notes the session of changed entities. Hibernate raises this event before every query. It has called
     * {@link SlugListener} for these entities by then, even if it writes nothing.
     *
     * @param event The flush, or the decision against it.
     */
    @Override
    public void onAutoFlush(AutoFlushEvent event) {
        assignTo(event.getSession());
    }

    /**
     * Passes a session on to the current transaction.
     *
     * @param session The session.
     */
    private static void assignTo(SharedSessionContractImplementor session) {
        SlugTransaction transaction = SlugTransaction.current();
        if (transaction != null) transaction.assignTo(session);
    }
}
