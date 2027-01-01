package com.mewebstudio.springboot.jpa.slug;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.hibernate.jpa.event.spi.CallbackDefinition;
import org.hibernate.jpa.event.spi.CallbackType;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.resource.beans.container.spi.BeanContainer;
import org.hibernate.resource.beans.spi.BeanInstanceProducer;
import org.hibernate.resource.beans.spi.ManagedBean;
import org.hibernate.resource.beans.spi.ManagedBeanRegistry;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Checks the setup of entities: {@link ISluggable}, a property for the slug, and {@link SlugListener}. Without these
 * checks an entity with a piece missing would simply never get a slug.
 *
 * <p>An entity of the current model is rejected if a piece is missing. One of the former model, see
 * {@link LegacySlugSupport#isFormerModel}, only causes a warning: it started with version 0.1.8, so it has to start
 * now.</p>
 */
final class SlugRequirements {
    /**
     * Reports entities that start, but do not get all the slugs that one could expect.
     */
    private static final Log logger = LogFactory.getLog(SlugRequirements.class);

    /**
     * The callbacks that {@link SlugListener} needs: one for new entities, one for changed ones.
     */
    private static final Set<CallbackType> SLUG_CALLBACKS =
        EnumSet.of(CallbackType.PRE_PERSIST, CallbackType.PRE_UPDATE);

    /**
     * The packages of listeners that the application did not write, and that therefore cannot call
     * {@link SlugListener}. The most common one is {@code AuditingEntityListener} of Spring Data. This is the only
     * place that lists them.
     */
    private static final List<String> FRAMEWORK_PACKAGES =
        List.of("org.springframework.", "org.hibernate.", "jakarta.", "javax.");

    /**
     * Only holds static members.
     */
    private SlugRequirements() {
    }

    /**
     * A listener class that Hibernate calls.
     *
     * @param callback The callback that it is called for.
     * @param type     The class.
     */
    private record Listener(CallbackType callback, Class<?> type) {
    }

    /**
     * Checks an entity type. One that uses nothing of the library passes. Nothing is ever saved as an instance of an
     * abstract entity, so its subclasses can provide what is missing.
     *
     * @param entity           The mapping model of the entity type.
     * @param slugProperty     Its property for the slug, or null if there is none.
     * @param callbacksEnabled Whether Hibernate calls entity listeners at all.
     * @return Whether anything can generate slugs when an entity of this type is saved.
     * @throws SlugOperationException if a piece is missing that the current model needs, or if the entity declares its
     *                                slug sources in contradictory ways.
     */
    static boolean check(PersistentClass entity, Property slugProperty, boolean callbacksEnabled) {
        Class<?> type = entity.getMappedClass();
        if (type == null) return false;
        SlugSources sources = SlugSources.of(type);
        boolean isAbstract = Modifier.isAbstract(type.getModifiers());
        if (!ISluggable.class.isAssignableFrom(type)) {
            if (slugProperty == null && sources.isEmpty()) return false;
            if (slugProperty != null || !sources.isLegacy()) {
                throw new SlugOperationException(type.getName()
                    + " uses @Slug or @SlugSource, but does not implement ISluggable: add the interface to the class");
            }
            if (!isAbstract) {
                logger.warn(type.getName() + " uses the deprecated @SlugField, but implements neither ISluggable nor "
                    + "ISlugSupport. As in 0.1.8, no slug is generated for it. 1.0.0 will reject it: implement "
                    + "ISluggable and mark the property for the slug with @Slug, or remove @SlugField");
            }
            return false;
        }
        if (isAbstract) return false;

        boolean isFormer = LegacySlugSupport.isFormerModel(type, sources);
        if (slugProperty == null && !isFormer) {
            throw new SlugOperationException(type.getName()
                + " implements ISluggable, but has no property for the slug: mark one with @Slug");
        }
        boolean isReadOnly = slugProperty != null && isReadOnly(slugProperty);
        if (isReadOnly && !isFormer) {
            throw new SlugOperationException(neverStored(type, slugProperty) + ". Remove one of the two");
        }
        boolean hasListener = checkListener(entity, isFormer, callbacksEnabled);
        if (isReadOnly && hasListener) {
            logger.warn(neverStored(type, slugProperty) + ". As in 0.1.8, slugs are generated for it, but exist only "
                + "in memory. 1.0.0 will reject it: remove one of the two");
        }
        if (slugProperty == null && hasListener && !sources.isEmpty()) {
            logger.warn(type.getName() + " implements the deprecated ISlugSupport, but its slug is not a persistent "
                + "property with a column of its own. As in 0.1.8, its slugs are generated without checking that they "
                + "are unique. 1.0.0 will reject it: implement ISluggable and mark the persistent property with @Slug");
        }
        return hasListener;
    }

    /**
     * Tells whether Hibernate writes a property neither on insert nor on update.
     *
     * @param property A property of an entity.
     * @return True if it only reads it.
     */
    private static boolean isReadOnly(Property property) {
        return !property.isInsertable() && !property.getValue().hasAnyUpdatableColumns();
    }

    /**
     * Describes a slug that Hibernate only reads.
     *
     * @param type         The entity class.
     * @param slugProperty Its property for the slug.
     * @return The first sentence of the message, without the full stop.
     */
    private static String neverStored(Class<?> type, Property slugProperty) {
        return "The slug of " + type.getName() + " would never be stored: its property '" + slugProperty.getName()
            + "' is mapped with insertable = false and updatable = false";
    }

    /**
     * Checks that something generates the slugs of an entity. Another listener of the application can do so by calling a
     * {@link SlugListener} of its own. Nothing shows whether it does, so it is accepted with a warning. Listeners of
     * frameworks cannot, so they are ignored.
     *
     * @param entity           The mapping model of the entity type.
     * @param isFormer         Whether the entity must not be rejected.
     * @param callbacksEnabled Whether Hibernate calls entity listeners at all.
     * @return True if {@link SlugListener} or another listener of the application is called when an entity of this type
     * is saved.
     * @throws SlugOperationException if there is none.
     */
    private static boolean checkListener(PersistentClass entity, boolean isFormer, boolean callbacksEnabled) {
        String name = entity.getMappedClass().getName();
        List<Listener> listeners = callbacksEnabled ? slugCallbackListeners(entity) : List.of();
        Set<CallbackType> missing = EnumSet.copyOf(SLUG_CALLBACKS);
        listeners.stream()
            .filter(it -> it.type() == SlugListener.class)
            .forEach(it -> missing.remove(it.callback()));
        if (missing.isEmpty()) return true;

        String problem = callbacksEnabled
            ? "SlugListener is not registered for it"
            : "hibernate.jpa_callbacks.enabled is false, so Hibernate does not call SlugListener";
        String remedy = callbacksEnabled
            ? "add @EntityListeners(SlugListener.class) to the class"
            : "remove that setting";
        if (!missing.equals(SLUG_CALLBACKS)) {
            logger.warn("SlugListener is registered for " + name + ", but not for " + missing + ", so nothing "
                + "generates its slug at that point. If an orm.xml declares the listener, remove <pre-persist> and "
                + "<pre-update> from its <entity-listener>: Hibernate 6 ignores the annotations of the listener "
                + "otherwise");
        } else if (!listeners.isEmpty()) {
            logger.warn(name + " has a slug, but " + problem + ", only "
                + listeners.stream().map(it -> it.type().getName()).distinct().toList() + ". It gets a slug only if "
                + "one of them calls SlugListener. To make that explicit, " + remedy);
        } else if (isFormer) {
            logger.warn(name + " implements the deprecated ISlugSupport, but " + problem + ". As in 0.1.8, no slug is "
                + "generated for it, and a slug that the application sets is kept. 1.0.0 will reject it: " + remedy
                + ", or remove the interface if the application sets all slugs");
        } else {
            throw new SlugOperationException(name + " implements ISluggable, but " + problem + ": " + remedy);
        }
        return !listeners.isEmpty();
    }

    /**
     * Finds the listener classes that Hibernate calls for an entity at the time of {@link #SLUG_CALLBACKS}, except for
     * the ones in {@link #FRAMEWORK_PACKAGES}. Hibernate has already resolved them from annotations, XML mappings and
     * default listeners, with inheritance and exclusions applied. That is the list it is going to call, so nothing has
     * to be guessed from annotations. A definition keeps the listener class to itself, but asks for a bean of that class.
     *
     * @param entity The mapping model of the entity type.
     * @return The listener classes, each with a callback that it is called for. Callback methods of the entity itself are
     * not included.
     */
    private static List<Listener> slugCallbackListeners(PersistentClass entity) {
        List<Listener> listeners = new ArrayList<>();
        for (CallbackDefinition definition : entity.getCallbackDefinitions()) {
            BeanClassRecorder beans = new BeanClassRecorder();
            CallbackType callback = definition.createCallback(beans).getCallbackType();
            if (!SLUG_CALLBACKS.contains(callback)) continue;
            beans.requested.stream()
                .filter(type -> FRAMEWORK_PACKAGES.stream().noneMatch(type.getName()::startsWith))
                .forEach(type -> listeners.add(new Listener(callback, type)));
        }
        return listeners;
    }

    /**
     * Remembers which beans it is asked for, and creates none: the real listeners must not be created twice.
     */
    private static final class BeanClassRecorder implements ManagedBeanRegistry {
        /**
         * The classes of the beans.
         */
        private final Set<Class<?>> requested = new LinkedHashSet<>();

        /**
         * Starts with no requests.
         */
        private BeanClassRecorder() {
        }

        /**
         * A bean without an instance.
         *
         * @param <T>  The type of the bean.
         * @param type The class of the bean.
         */
        private record Absent<T>(Class<T> type) implements ManagedBean<T> {
            /**
             * Returns the class.
             *
             * @return The class of the bean.
             */
            @Override
            public Class<T> getBeanClass() {
                return type;
            }

            /**
             * Refuses: there is no instance.
             *
             * @return Nothing.
             * @throws IllegalStateException always.
             */
            @Override
            public T getBeanInstance() {
                throw new IllegalStateException("No instance of " + type.getName() + " is available");
            }
        }

        /**
         * Records a request.
         *
         * @param <T>  The type of the bean.
         * @param type The class of the bean.
         * @return A bean without an instance.
         */
        private <T> ManagedBean<T> record(Class<T> type) {
            requested.add(type);
            return new Absent<>(type);
        }

        /**
         * Records a request for a bean by its class.
         *
         * @param <T>       The type of the bean.
         * @param beanClass The class of the bean.
         * @return A bean without an instance.
         */
        @Override
        public <T> ManagedBean<T> getBean(Class<T> beanClass) {
            return record(beanClass);
        }

        /**
         * Records a request for a named bean.
         *
         * @param <T>          The type of the bean.
         * @param beanName     Not used.
         * @param beanContract The class of the bean.
         * @return A bean without an instance.
         */
        @Override
        public <T> ManagedBean<T> getBean(String beanName, Class<T> beanContract) {
            return record(beanContract);
        }

        /**
         * Records a request for a bean by its class.
         *
         * @param <T>                      The type of the bean.
         * @param beanClass                The class of the bean.
         * @param fallbackInstanceProducer Not used.
         * @return A bean without an instance.
         */
        @Override
        public <T> ManagedBean<T> getBean(Class<T> beanClass, BeanInstanceProducer fallbackInstanceProducer) {
            return record(beanClass);
        }

        /**
         * Records a request for a named bean.
         *
         * @param <T>                      The type of the bean.
         * @param beanName                 Not used.
         * @param beanContract             The class of the bean.
         * @param fallbackInstanceProducer Not used.
         * @return A bean without an instance.
         */
        @Override
        public <T> ManagedBean<T> getBean(
            String beanName, Class<T> beanContract, BeanInstanceProducer fallbackInstanceProducer
        ) {
            return record(beanContract);
        }

        /**
         * Has no container behind it.
         *
         * @return Null.
         */
        @Override
        public BeanContainer getBeanContainer() {
            return null;
        }
    }
}
