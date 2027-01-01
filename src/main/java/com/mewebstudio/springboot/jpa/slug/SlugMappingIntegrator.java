package com.mewebstudio.springboot.jpa.slug;

import jakarta.annotation.Nonnull;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.service.spi.SessionFactoryServiceRegistry;

/**
 * Collects the slug mappings while Hibernate builds its session factory; the mapping model is not available later.
 *
 * <p>Hibernate finds this class through {@code META-INF/services} and creates it itself. Applications do not use
 * it.</p>
 *
 * @since 0.1.9
 */
public class SlugMappingIntegrator implements Integrator {
    /**
     * Hibernate creates the integrator.
     */
    public SlugMappingIntegrator() {
    }

    /**
     * Collects the slug mappings of a factory that is being built.
     *
     * @param metadata         The mapping model of its entities.
     * @param bootstrapContext Not used.
     * @param sessionFactory   The factory.
     * @throws SlugOperationException if an entity is not set up correctly. The application does not start then.
     */
    @Override
    public void integrate(
        @Nonnull Metadata metadata,
        @Nonnull BootstrapContext bootstrapContext,
        @Nonnull SessionFactoryImplementor sessionFactory
    ) {
        SlugMappings.add(sessionFactory, metadata);
    }

    /**
     * Forgets the slug mappings of a factory that is being closed.
     *
     * @param sessionFactory  The factory.
     * @param serviceRegistry Not used.
     */
    @Override
    public void disintegrate(
        @Nonnull SessionFactoryImplementor sessionFactory, @Nonnull SessionFactoryServiceRegistry serviceRegistry
    ) {
        SlugMappings.remove(sessionFactory);
    }
}
