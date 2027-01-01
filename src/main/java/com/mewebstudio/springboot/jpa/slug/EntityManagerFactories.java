package com.mewebstudio.springboot.jpa.slug;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.NoUniqueBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Collection;

/**
 * How the classes that Spring creates get the factory of the application. The library does not define that bean, so it
 * asks for a handle to it and reports in its own words if there is nothing behind it.
 */
final class EntityManagerFactories {
    /**
     * There is nothing to create.
     */
    private EntityManagerFactories() {
    }

    /**
     * Returns the factory whose entities get slugs: the only one of the application, or the primary one.
     *
     * <p>If there are several and none is primary, Spring takes the one that is named like the constructor parameter
     * through which the handle was injected. The library therefore is compiled with parameter names, and its
     * constructors call that parameter {@code entityManagerFactory}.</p>
     *
     * @param provider The handle to the factory.
     * @return The factory. It is created now if that has not happened yet.
     * @throws SlugOperationException if there is no such factory, or no single one to choose. Errors while the factory
     *                                is created are passed on as they are.
     */
    static EntityManagerFactory require(ObjectProvider<EntityManagerFactory> provider) {
        try {
            return provider.getObject();
        } catch (NoSuchBeanDefinitionException e) {
            String problem;
            if (e instanceof NoUniqueBeanDefinitionException several) {
                // Spring does not list the names if several are primary
                Collection<String> found = several.getBeanNamesFound();
                String names = found == null ? "" : " " + found.stream().sorted().toList();
                problem = "cannot choose one of " + several.getNumberOfBeansFound() + names
                    + ". Mark only the one whose entities get slugs with @Primary";
            } else {
                problem = "there is none. Set up JPA, for example with spring-boot-starter-data-jpa and a data source";
            }
            // Not as the cause: Spring Boot would find it there and report that instead of this message
            SlugOperationException failure = new SlugOperationException("spring-boot-jpa-slug needs a bean of type "
                + EntityManagerFactory.class.getName() + ", but " + problem);
            failure.addSuppressed(e);
            throw failure;
        }
    }
}
