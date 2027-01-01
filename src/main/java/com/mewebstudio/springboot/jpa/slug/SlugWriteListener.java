package com.mewebstudio.springboot.jpa.slug;

import org.hibernate.event.spi.PostInsertEvent;
import org.hibernate.event.spi.PostInsertEventListener;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.event.spi.PostUpdateEventListener;
import org.hibernate.persister.entity.EntityPersister;

/**
 * Ends the reservations of slugs that Hibernate has written.
 */
final class SlugWriteListener implements PostInsertEventListener, PostUpdateEventListener {
    /**
     * The slug mappings of the factory.
     */
    private final SlugMappings mappings;

    /**
     * Creates the listener of one factory.
     *
     * @param mappings The slug mappings of the factory.
     */
    SlugWriteListener(SlugMappings mappings) {
        this.mappings = mappings;
    }

    /**
     * Releases the slug of a new row.
     *
     * @param event The insert that Hibernate has just executed.
     */
    @Override
    public void onPostInsert(PostInsertEvent event) {
        release(event.getEntity(), event.getPersister(), event.getState());
    }

    /**
     * Releases the slug of a changed row.
     *
     * @param event The update that Hibernate has just executed.
     */
    @Override
    public void onPostUpdate(PostUpdateEvent event) {
        release(event.getEntity(), event.getPersister(), event.getState());
    }

    /**
     * Declines calls after the commit: the reservations are gone by then. Hibernate 6 declares this method abstract,
     * Hibernate 7 has a default implementation.
     *
     * @param persister The persister of the written entity type.
     * @return Always false.
     */
    @Override
    public boolean requiresPostCommitHandling(EntityPersister persister) {
        return false;
    }

    /**
     * Releases the written slug. The entity can have another one by now, whose reservation has to stay.
     *
     * @param entity    The entity that was written.
     * @param persister The persister of its type.
     * @param state     The written values.
     */
    private void release(Object entity, EntityPersister persister, Object[] state) {
        if (!(entity instanceof ISluggable sluggable)) return;
        SlugMapping mapping = mappings.find(entity.getClass());
        if (mapping == null) return;
        String slug = mapping.slugIn(persister, state);
        SlugTransaction transaction = slug == null ? null : SlugTransaction.current();
        if (transaction != null) transaction.release(sluggable, mapping.column(), slug);
    }
}
