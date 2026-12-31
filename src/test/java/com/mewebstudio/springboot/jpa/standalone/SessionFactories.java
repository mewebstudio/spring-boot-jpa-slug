package com.mewebstudio.springboot.jpa.standalone;

import com.mewebstudio.springboot.jpa.slug.SlugListener;
import com.mewebstudio.springboot.jpa.slug.SlugOperationException;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.BootstrapServiceRegistry;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.resource.beans.container.spi.BeanContainer;
import org.hibernate.resource.beans.container.spi.ContainedBean;
import org.hibernate.resource.beans.spi.BeanInstanceProducer;
import org.hibernate.resource.beans.spi.ManagedBean;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Starts Hibernate for some entities, without Spring and without a database.
 */
public final class SessionFactories {
    /**
     * Keeps Hibernate from calling any entity listener.
     */
    public static final Map<String, Object> CALLBACKS_DISABLED = Map.of("hibernate.jpa_callbacks.enabled", false);

    /**
     * Only holds static members.
     */
    private SessionFactories() {
    }

    /**
     * Starts Hibernate, does something with it and stops it again.
     *
     * @param <T>    The type of the result.
     * @param entity The entity class. Its class loader finds the other classes.
     * @param block  Receives the session factory.
     * @return The result of the block.
     */
    public static <T> T withSessionFactory(Class<?> entity, Function<SessionFactory, T> block) {
        return withSessionFactory(List.of(entity), null, Map.of(), block);
    }

    /**
     * Starts Hibernate, does something with it and stops it again.
     *
     * @param <T>      The type of the result.
     * @param entities The entity classes. The class loader of the first one finds the other classes.
     * @param mapping  The content of an {@code orm.xml} mapping file, or null for none.
     * @param settings More settings of Hibernate.
     * @param block    Receives the session factory.
     * @return The result of the block.
     */
    public static <T> T withSessionFactory(
        List<Class<?>> entities, String mapping, Map<String, Object> settings, Function<SessionFactory, T> block
    ) {
        BootstrapServiceRegistry classLoaders =
            new BootstrapServiceRegistryBuilder().applyClassLoader(entities.get(0).getClassLoader()).build();
        StandardServiceRegistryBuilder builder = new StandardServiceRegistryBuilder(classLoaders)
            .applySetting("hibernate.boot.allow_jdbc_metadata_access", false)
            .applySetting("hibernate.dialect", "org.hibernate.dialect.PostgreSQLDialect")
            .applySetting("hibernate.resource.beans.container", new ListenerContainer());
        settings.forEach(builder::applySetting);
        try (StandardServiceRegistry registry = builder.build()) {
            MetadataSources sources = new MetadataSources(registry);
            entities.forEach(sources::addAnnotatedClass);
            if (mapping != null) {
                String file = "<entity-mappings xmlns=\"https://jakarta.ee/xml/ns/persistence/orm\" version=\"3.1\">"
                    + mapping + "</entity-mappings>";
                sources.addInputStream(new ByteArrayInputStream(file.getBytes(StandardCharsets.UTF_8)));
            }
            try (SessionFactory factory = sources.buildMetadata().buildSessionFactory()) {
                return block.apply(factory);
            }
        }
    }

    /**
     * Checks that Hibernate does not start.
     *
     * @param message  The expected message. The name of the first class replaces {@code {}}.
     * @param settings More settings of Hibernate.
     * @param entities The entity classes, the wrong one first.
     */
    public static void assertStartFails(String message, Map<String, Object> settings, Class<?>... entities) {
        assertThatThrownBy(() -> withSessionFactory(List.of(entities), null, settings, factory -> null))
            .satisfies(error -> {
                Throwable root = error;
                while (root.getCause() != null) {
                    root = root.getCause();
                }
                assertThat(root)
                    .isInstanceOf(SlugOperationException.class)
                    .hasMessage(message.replace("{}", entities[0].getName()));
            });
    }

    /**
     * Finds the warnings about the setup of an entity in what has been logged.
     *
     * @param output The logged text.
     * @param entity The entity class.
     * @return The messages. {@code {}} replaces the name of the class.
     */
    public static List<String> setupWarningsFor(CharSequence output, Class<?> entity) {
        Pattern name = Pattern.compile(Pattern.quote(entity.getName()) + "(?![\\w$])");
        return output.toString().lines()
            .filter(line -> line.contains("WARN") && name.matcher(line).find())
            .map(line -> line.replaceFirst("^.*SlugRequirements +(--|-|:) ", "").replace(entity.getName(), "{}"))
            .toList();
    }

    /**
     * Creates the entity listeners. That is the task of Spring in an application.
     */
    private static final class ListenerContainer implements BeanContainer {
        /**
         * Creates a container.
         */
        private ListenerContainer() {
        }

        /**
         * Creates a bean.
         *
         * @param <B>  The type of the bean.
         * @param type The class of the bean.
         * @return The bean. A listener for slugs works as long as nothing is saved.
         */
        private static <B> ContainedBean<B> create(Class<B> type) {
            Object instance;
            if (type == SlugListener.class) {
                instance = new SlugListener(
                    new StaticListableBeanFactory().getBeanProvider(EntityManagerFactory.class));
            } else {
                try {
                    var constructor = type.getDeclaredConstructor();
                    constructor.setAccessible(true);
                    instance = constructor.newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
            return new Bean<>(type, type.cast(instance));
        }

        /**
         * Returns a bean.
         *
         * @param <B>              The type of the bean.
         * @param beanType         The class of the bean.
         * @param lifecycleOptions Not used.
         * @param fallbackProducer Not used.
         * @return The bean.
         */
        @Override
        public <B> ContainedBean<B> getBean(
            Class<B> beanType, LifecycleOptions lifecycleOptions, BeanInstanceProducer fallbackProducer
        ) {
            return create(beanType);
        }

        /**
         * Returns a named bean.
         *
         * @param <B>              The type of the bean.
         * @param name             Not used.
         * @param beanType         The class of the bean.
         * @param lifecycleOptions Not used.
         * @param fallbackProducer Not used.
         * @return The bean.
         */
        @Override
        public <B> ContainedBean<B> getBean(
            String name, Class<B> beanType, LifecycleOptions lifecycleOptions, BeanInstanceProducer fallbackProducer
        ) {
            return create(beanType);
        }

        /**
         * There is nothing to stop.
         */
        @Override
        public void stop() {
        }
    }

    /**
     * A created bean. Only Hibernate 7 declares {@code getBeanClass} in {@link ContainedBean}; {@link ManagedBean} has it in both
     * versions.
     *
     * @param <B>      The type of the bean.
     * @param type     The class of the bean.
     * @param instance The bean.
     */
    private record Bean<B>(Class<B> type, B instance) implements ContainedBean<B>, ManagedBean<B> {
        /**
         * Returns the class of the bean.
         *
         * @return The class.
         */
        @Override
        public Class<B> getBeanClass() {
            return type;
        }

        /**
         * Returns the bean.
         *
         * @return The bean.
         */
        @Override
        public B getBeanInstance() {
            return instance;
        }
    }
}
